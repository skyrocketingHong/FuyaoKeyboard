"""Prepare a signed GitHub draft locally and publish it from the matching tag."""
import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REPO = "skyrocketingHong/FuyaoKeyboard"
IDENTITIES = {"fuyao": "ing.fuyaoskyrocket.keyboard", "miui": "com.baidu.input_mi"}
VERSIONS = (ROOT / "build-logic/convention/src/main/kotlin/Versions.kt").read_text()
VERSION = re.search(r'const val baseVersionName = "([^"]+)"', VERSIONS)[1]
DISPLAY = VERSION.removesuffix(".0").removesuffix(".0")
BASELINE = dict(line.split("=", 1) for line in (ROOT / "build-baseline.properties").read_text().splitlines()
                if line.strip() and not line.startswith("#"))
TAG = f"v{VERSION}"
TITLE = f"FuyaoKeyboard {DISPLAY}"
VARIANTS = {identity + mode: package for identity, package in IDENTITIES.items()
            for mode in ("Lite", "Universal")}
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64", "universal")
BUILDS = {"release": "Release", "debug": "Beta"}
OUTPUTS = tuple((v, k, abi) for v in VARIANTS for k in BUILDS for abi in ABIS)
SUMS = "SHA256SUMS"


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def output(*args):
    return subprocess.check_output(args, text=True, cwd=ROOT).strip()


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def core(version):
    require(re.fullmatch(r"(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*)){2}", version),
            "Production releases require a stable Y.M.P version")
    return tuple(map(int, version.split(".")))


def train_letters(minor):
    letters = ""
    index = minor + 1
    while index:
        index, digit = divmod(index - 1, 26)
        letters = chr(65 + digit) + letters
    return letters


def pair(beta):
    """Independently check the two channels from one reservation, including the 9 marker."""
    previous = core(BASELINE["LAST_VERSION"])
    current = core(VERSION)
    require(current >= previous, "Product version precedes the build baseline")
    if current[0] != previous[0]:
        require(current[1:] == (0, 0), "Annual releases reset minor and patch")
    elif current[1] != previous[1]:
        require(current[2] == 0, "Minor releases reset patch")
    match = re.fullmatch(r"([1-9][0-9]*)([A-Z]+)([1-9][0-9]*)", BASELINE["LAST_BUILD"])
    require(match, "Invalid previous release build")
    year, letters, serial = match.groups()
    train = year + letters
    marked = re.fullmatch(train + r"9([1-9][0-9]{0,3})", beta)
    require(marked and int(marked[1]) >= int(serial), "Invalid Beta build number")
    n, r = int(marked[1]), int(serial)
    if current[0] > previous[0]:
        release_train, release_serial = f"{int(year) + 1}A", n - r + 1
    elif current == previous:
        release_train, release_serial = train, n + 1
    else:
        target = train_letters(current[1])
        require((len(target), target) >= (len(letters), letters), "Release train would regress")
        release_train = year + target
        release_serial = n - r + 1 if current[1] > previous[1] else max(r + 1, n)
    last_code = int(BASELINE["LAST_CODE"])
    require(last_code % 100000 == r, "Incorrect baseline version code")
    base = (last_code // 100000 + 1) * 100000
    beta_code = base + int(f"9{n}")
    release_code = base + (100000 if current != previous else 0) + release_serial
    require(last_code > 0 and max(release_code, beta_code) <= 2100000000, "Invalid version code")
    return {"release": (release_train + str(release_serial), release_code),
            "debug": (beta, beta_code)}


def package_name(variant, kind):
    return VARIANTS[variant] + (".beta" if kind == "debug" else "")


def filename(key, builds):
    variant, kind, abi = key
    package = package_name(variant, kind)
    return f"FuyaoKeyboard-{package}-{DISPLAY}-{builds[kind][0]}-{abi}-{variant}{BUILDS[kind]}.apk"


def check_apk(apk, key, commit, builds):
    variant, kind, abi = key
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools" / re.search(
        r'const val defaultBuildTools = "([^"]+)"', VERSIONS)[1]
    signing = output(tools / "apksigner", "verify", "--print-certs", apk)
    expected = os.environ.get(kind.upper() + "_CERT_SHA256", "").lower().replace(":", "")
    require(re.fullmatch("[a-f0-9]{64}", expected) and
            set(re.findall(r"certificate SHA-256 digest: ([a-f0-9]+)", signing)) == {expected},
            f"Unexpected {kind} signing certificate in {apk.name}")
    subprocess.run([tools / "zipalign", "-c", "-P", "16", "4", apk], check=True)
    info = output(tools / "aapt2", "dump", "badging", apk)
    package = package_name(variant, kind)
    beta = kind == "debug"
    label = "Fuyao Keyboard Beta" if beta else "Fuyao Keyboard"
    sdk = dict(re.findall(r"const val (minSdk|targetSdk) = (\d+)", VERSIONS))
    version, code = builds[kind]
    header = info.splitlines()[0]
    require(header.startswith(f"package: name='{package}' ") and f"versionName='{version}'" in header
            and f"versionCode='{code}'" in header and f"application-label:'{label}'" in info.splitlines()
            and all(f"{k}Version:'{sdk[k]}'" in info.splitlines() for k in ("minSdk", "targetSdk"))
            and ("application-debuggable" in info) == beta,
            f"Wrong package, label, version or build type in {apk.name}")
    manifest = output(tools / "aapt2", "dump", "xmltree", apk, "--file", "AndroidManifest.xml")
    for component in ("DebugInitializer", "ReportActivity"):
        require((f"ing.fuyaoskyrocket.ui.diagnostics.{component}" in manifest) == beta,
                f"Unexpected diagnostics configuration in {apk.name}")
    with zipfile.ZipFile(apk) as contents:
        # An IDE sync can regenerate BuildConfig while another invocation packages a manifest.
        identifiers = {commit.encode(), version.encode() + b"\0"}
        for name in contents.namelist():
            if name.endswith(".dex") and identifiers:
                dex = contents.read(name)
                identifiers = {token for token in identifiers if token not in dex}
        require(not identifiers, f"Stale source commit or build number in {apk.name}")
        abis = set(ABIS[:-1]) if abi == "universal" else {abi}
        require({n.split("/")[1] for n in contents.namelist() if n.startswith("lib/") and n.endswith(".so")}
                == abis, f"Unexpected ABI in {apk.name}")
        for arch in abis:
            for lib in ("fuyao-rime", "fuyao-conversion", "fuyao-text", "fuyao-projection", "onnxruntime", "sherpa-onnx-jni", "c++_shared"):
                require(f"lib/{arch}/lib{lib}.so" in contents.namelist(), f"Missing {arch} {lib}")
        for line in (ROOT / "voice-native/qnn.sha256").read_text().splitlines():
            digest, source = line.split()
            name = Path(source).name
            entry = ("lib/arm64-v8a/" if name.endswith(".so") else "assets/voice/") + name
            if (name.endswith(".so") and "arm64-v8a" not in abis) or (
                    variant.endswith("Lite") and name == "libmodel.so"):
                require(entry not in contents.namelist(), f"Unexpected {name} in {apk.name}")
                continue
            with contents.open(entry) as stream:
                require(hashlib.file_digest(stream, "sha256").hexdigest() == digest,
                        f"Incorrect {name} in {apk.name}")


def changelog(name):
    sections = (ROOT.parent / name).read_text().split("\n## ")
    heading = re.compile(re.escape(DISPLAY) + r"(?: \(\d{4}-\d{2}-\d{2}\)|（\d{4}-\d{2}-\d{2}）)?")
    entries = [s.partition("\n")[2].strip() for s in sections if heading.fullmatch(s.partition("\n")[0])]
    require(len(entries) == 1 and entries[0], f"Expected one ## {DISPLAY} entry in {name}")
    return entries[0]


def notes(apks):
    base = f"https://github.com/{REPO}/releases/download/{TAG}"
    docs = f"https://github.com/{REPO}/blob/{TAG}"
    rows = [
        "## 下载 APK / Downloads", "",
        "**Android 17+**  |  推荐精简版 / Recommended **fuyaoLite Release**", "",
        "| 版本 / Edition | ABI | Release | Beta |",
        "| --- | --- | --- | --- |",
    ]
    for variant in VARIANTS:
        for abi in ABIS:
            links = []
            for kind, label in BUILDS.items():
                apk = apks[variant, kind, abi]
                links.append(f"[{label}]({base}/{apk.name}) ({apk.stat().st_size / 2**20:.1f} MiB)")
            rows.append(f"| {variant} | {abi} | {' | '.join(links)} |")
    rows.extend(["", (f"[SHA256SUMS]({base}/{SUMS}) | [安装指南]({docs}/README_ZH.md#首次使用) | "
                      f"[Setup]({docs}/README.md#first-time-setup)"), "", "## 简体中文", "",
                 changelog("CHANGELOG_ZH.md"), "", "## English", "", changelog("CHANGELOG.md")])
    return "\n".join(rows)


def verify(apks, commit, builds):
    require(set(apks) == set(OUTPUTS), "Missing or mixed build outputs")
    pins = {os.environ.get(k.upper() + "_CERT_SHA256", "").replace(":", "").lower() for k in BUILDS}
    require(len(pins) == 2 and all(re.fullmatch("[0-9a-f]{64}", p) for p in pins),
            "Configure separate RELEASE_CERT_SHA256 and DEBUG_CERT_SHA256")
    for key in OUTPUTS:
        apk = apks[key]
        require(apk.name == filename(key, builds), "Unexpected attachment name")
        check_apk(apk, key, commit, builds)
    return "".join(f"{sha256(apks[k])}  {apks[k].name}\n" for k in OUTPUTS)


def check_sums(text, expected, message):
    def parse(value):
        rows = {}
        lines = value.splitlines()
        for line in lines:
            digest, sep, name = line.partition("  ")
            require(bool(sep) and re.fullmatch(r"[0-9a-f]{64}", digest) and name and name not in rows,
                    message)
            rows[name] = digest
        require(len(rows) == len(lines), message)
        return rows

    require(parse(text) == parse(expected), message)


def find_release():
    releases = json.loads(output("gh", "api", f"repos/{REPO}/releases?per_page=100"))
    matches = [r for r in releases if r["tag_name"] == TAG]
    require(len(matches) <= 1, f"Multiple releases for {TAG}")
    return matches[0] if matches else None


def check_draft(release, commit, files):
    require(release and release["draft"] and release["target_commitish"] == commit,
            f"Expected an unpublished {TAG} draft targeting {commit}")
    expected = {p.name: "sha256:" + sha256(p) for p in files}
    actual = {a["name"]: a["digest"] for a in release["assets"] if a["state"] == "uploaded"}
    require(len(release["assets"]) == len(expected) and actual == expected,
            "Draft assets differ from the verified files")


def prepare(commit, upload):
    directory = ROOT / "build" / "release" / TAG
    directory.mkdir(parents=True, exist_ok=True)
    apks = {}
    outputs = ROOT / "app/build/outputs/apk"
    first = outputs / next(iter(VARIANTS)) / "debug" / "output-metadata.json"
    builds = pair(json.loads(first.read_text())["elements"][0]["versionName"])
    timestamps = set()
    for variant in VARIANTS:
        for kind in BUILDS:
            base = outputs / variant / kind
            build = json.loads((base / "build-metadata.json").read_text())
            require(build["commitHash"] == commit and build["versionName"] == VERSION, "Stale build metadata")
            timestamps.add(build["timestamp"])
            metadata = json.loads((base / "output-metadata.json").read_text())
            require(metadata["applicationId"] == package_name(variant, kind), "Unexpected application ID")
            for item in metadata["elements"]:
                abi = next((f["value"] for f in item["filters"] if f["filterType"] == "ABI"), "universal")
                key = variant, kind, abi
                require(key in OUTPUTS and key not in apks, "Unexpected or duplicate output")
                require(len(timestamps) == 1 and (item["versionName"], item["versionCode"]) == builds[kind],
                        "Build both signed types and all flavors in a single Gradle invocation")
                source = base / item["outputFile"]
                require(source.parent == base and not source.is_symlink(), "Unexpected Gradle path")
                apks[key] = directory / filename(key, builds)
                shutil.copyfile(source, apks[key])
    sums = directory / SUMS
    sums.write_text(verify(apks, commit, builds))
    body = directory / "release.md"
    body.write_text(notes(apks) + "\n")
    if not upload:
        return
    require(not output("git", "status", "--porcelain"), "Commit the release changes first")
    require(not find_release(), f"{TAG} already has a release or draft")
    files = [*apks.values(), sums]
    subprocess.run(["gh", "release", "create", TAG, "--repo", REPO, "--draft", "--target", commit,
                    "--title", TITLE, "--notes-file", body, *files], check=True)
    check_draft(find_release(), commit, files)
    print(f"Draft verified. Push {TAG} at {commit} to run the release workflow.")


def stage_signed_packages(folder, commit):
    """Create a draft from the signed tag job, then re-read GitHub's attachment digests."""
    require(not folder.is_symlink() and folder.is_dir(), "Missing signed CI packages")
    folder = folder.resolve()
    betas = {m[1] for path in folder.iterdir()
             if (m := re.search(r"-([1-9][0-9]*[A-Z]+9[1-9][0-9]*)-.*Beta\.apk$", path.name))}
    require(len(betas) == 1, "Expected one Beta build in the signed artifact")
    builds = pair(betas.pop())
    apks = {key: folder / filename(key, builds) for key in OUTPUTS}
    sums = folder / SUMS
    files = [*apks.values(), sums]
    require(set(folder.iterdir()) == set(files) and all(p.is_file() and not p.is_symlink() for p in files),
            "Unexpected signed CI package contents")
    check_sums(sums.read_text(), verify(apks, commit, builds), "Incorrect signed artifact digests")
    require(output("gh", "api", f"repos/{REPO}/commits/{TAG}", "--jq", ".sha") == commit,
            "Tag changed before creating the draft")
    subprocess.run(["gh", "release", "create", TAG, "--repo", REPO, "--verify-tag", "--draft", "--target", commit,
                    "--title", TITLE, "--notes-file", "-", *files], input=notes(apks), text=True, check=True)
    check_draft(find_release(), commit, files)


def publish(commit, signed_packages=None):
    require(os.environ.get("GITHUB_REPOSITORY") == REPO, "Wrong release repository")
    release = find_release()
    if release is None and signed_packages is not None:
        stage_signed_packages(signed_packages, commit)
        release = find_release()
    require(release and release["draft"] and release["target_commitish"] == commit,
            "No matching draft for this tag")
    with tempfile.TemporaryDirectory() as tmp:
        folder = Path(tmp)
        betas = {match[1] for asset in release["assets"]
                 if (match := re.search(r"-([1-9][0-9]*[A-Z]+9[1-9][0-9]*)-.*Beta\.apk$", asset["name"]))}
        require(len(betas) == 1, "Draft must contain one Beta build number")
        builds = pair(betas.pop())
        apks = {key: folder / filename(key, builds) for key in OUTPUTS}
        sums = folder / SUMS
        files = [*apks.values(), sums]
        require({a["name"] for a in release["assets"]} == {p.name for p in files},
                "Expected all signed Release and Beta APKs and SHA256SUMS")
        for path in files:
            asset = next(a for a in release["assets"] if a["name"] == path.name)
            with path.open("wb") as dest:
                subprocess.run(["gh", "api", f"repos/{REPO}/releases/assets/{asset['id']}",
                                "-H", "Accept: application/octet-stream"], stdout=dest, check=True)
        check_sums(sums.read_text(), verify(apks, commit, builds), "Incorrect SHA256SUMS")
        current = find_release()
        check_draft(current, commit, files)
        require(current["id"] == release["id"], "Draft was replaced")
        require(output("gh", "api", f"repos/{REPO}/commits/{TAG}", "--jq", ".sha") == commit,
                "Tag changed during validation")
        payload = {"draft": False, "prerelease": False, "name": TITLE, "body": notes(apks), "make_latest": "true"}
        subprocess.run(["gh", "api", "--method", "PATCH", f"repos/{REPO}/releases/{release['id']}",
                        "--input", "-", "--jq", ".html_url"], input=json.dumps(payload), text=True, check=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("check-tag", "check", "draft", "publish"))
    parser.add_argument("--signed-packages", type=Path, help="Verified artifacts of this tag job")
    args = parser.parse_args()
    core(VERSION)
    head = output("git", "rev-parse", "HEAD")
    if args.command in ("check-tag", "publish"):
        require(os.environ.get("GITHUB_REF") == f"refs/tags/{TAG}", f"Expected tag {TAG}")
        if args.command == "publish":
            publish(head, args.signed_packages)
    else:
        prepare(head, args.command == "draft")
