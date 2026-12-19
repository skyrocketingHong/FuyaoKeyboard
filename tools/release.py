"""Prepare a signed GitHub draft locally and publish it from the matching tag."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import shutil
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
REPO = "skyrocketingHong/FuyaoKeyboard"
IDENTITIES = {"fuyao": "ing.fuyaoskyrocket.keyboard", "miui": "com.baidu.input_mi"}
VERSIONS = (ROOT / "build-logic/convention/src/main/kotlin/Versions.kt").read_text()
VERSION = re.search(r'const val baseVersionName = "(\d+\.\d+\.\d+)"', VERSIONS)[1]
DISPLAY = VERSION.rsplit(".", 1)[0] if VERSION.endswith(".0") else VERSION
TAG = f"v{VERSION}"
TITLE = f"FuyaoKeyboard {DISPLAY}"
VARIANTS = {identity + mode: package for identity, package in IDENTITIES.items()
            for mode in ("Lite", "Universal")}
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64", "universal")
BUILDS = ("release", "debug")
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


def filename(key, sequence):
    variant, kind, abi = key
    package = VARIANTS[variant] + (".debug" if kind == "debug" else "")
    return f"FuyaoKeyboard-{package}-{DISPLAY}-1A{sequence}-{abi}-{variant}{kind.title()}.apk"


def check_apk(apk, key, commit, sequence):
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
    debug = kind == "debug"
    package = VARIANTS[variant] + (".debug" if debug else "")
    sdk = dict(re.findall(r"const val (minSdk|targetSdk) = (\d+)", VERSIONS))
    version = f"1A{sequence}" + ("-debug" if debug else "")
    require(info.startswith(f"package: name='{package}' ") and f"versionName='{version}'" in info
            and all(f"{k}Version:'{sdk[k]}'" in info.splitlines() for k in ("minSdk", "targetSdk"))
            and ("application-debuggable" in info) == debug, f"Wrong package, version or build type in {apk.name}")
    code = int(re.search(r"versionCode='(\d+)'", info)[1])
    require(code == int(f"270{sequence:05d}"), "Unexpected version code")
    with zipfile.ZipFile(apk) as contents:
        require(any(commit.encode() in contents.read(name) for name in contents.namelist()
                    if name.endswith(".dex")), f"Missing source commit in {apk.name}")
        abis = set(ABIS[:-1]) if abi == "universal" else {abi}
        require({n.split("/")[1] for n in contents.namelist() if n.startswith("lib/") and n.endswith(".so")}
                == abis, f"Unexpected ABI in {apk.name}")
        for arch in abis:
            for lib in ("fuyao-rime", "fuyao-text", "fuyao-projection", "onnxruntime", "sherpa-onnx-jni", "c++_shared"):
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
    return code


def changelog(name):
    sections = (ROOT / name).read_text().split("\n## ")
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
        "| 版本 / Edition | ABI | Release | Debug |",
        "| --- | --- | --- | --- |",
    ]
    for variant in VARIANTS:
        for abi in ABIS:
            links = []
            for kind in BUILDS:
                apk = apks[variant, kind, abi]
                links.append(f"[{kind.title()}]({base}/{apk.name}) ({apk.stat().st_size / 2**20:.1f} MiB)")
            rows.append(f"| {variant} | {abi} | {' | '.join(links)} |")
    rows.extend(["", f"[SHA256SUMS]({base}/{SUMS}) | [安装指南]({docs}/README_ZH.md#首次使用) | "
                 f"[Setup]({docs}/README.md#first-time-setup)", "", "## 简体中文", "",
                 changelog("CHANGELOG_ZH.md"), "", "## English", "", changelog("CHANGELOG.md")])
    return "\n".join(rows)


def verify(apks, commit, sequence):
    require(sequence > 0 and set(apks) == set(OUTPUTS), "Missing or mixed build outputs")
    pins = {os.environ.get(k.upper() + "_CERT_SHA256", "").replace(":", "").lower() for k in BUILDS}
    require(len(pins) == 2 and all(re.fullmatch("[0-9a-f]{64}", p) for p in pins),
            "Configure separate RELEASE_CERT_SHA256 and DEBUG_CERT_SHA256")
    codes = set()
    for key in OUTPUTS:
        apk = apks[key]
        require(apk.name == filename(key, sequence), "Unexpected attachment name")
        codes.add(check_apk(apk, key, commit, sequence))
    require(len(codes) == 1, "Mixed version codes")
    return "".join(f"{sha256(apks[k])}  {apks[k].name}\n" for k in OUTPUTS)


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
    sequence = None
    for variant in VARIANTS:
        for kind in BUILDS:
            base = ROOT / "app/build/outputs/apk" / variant / kind
            build = json.loads((base / "build-metadata.json").read_text())
            require(build["commitHash"] == commit and build["versionName"] == VERSION, "Stale build metadata")
            for item in json.loads((base / "output-metadata.json").read_text())["elements"]:
                abi = next((f["value"] for f in item["filters"] if f["filterType"] == "ABI"), "universal")
                key = variant, kind, abi
                match = re.fullmatch(r"1A([1-9][0-9]*)" + ("-debug" if kind == "debug" else ""), item["versionName"])
                require(match and key in OUTPUTS and key not in apks, "Unexpected variant or version")
                sequence = sequence or int(match[1])
                require(sequence == int(match[1]) and item["versionCode"] == int(f"270{sequence:05d}"),
                        "Build both signed types and all flavors in a single Gradle invocation")
                source = base / item["outputFile"]
                require(source.parent == base and not source.is_symlink(), "Unexpected Gradle path")
                apks[key] = directory / filename(key, sequence)
                shutil.copyfile(source, apks[key])
    sums = directory / SUMS
    sums.write_text(verify(apks, commit, sequence))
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


def publish(commit):
    require(os.environ.get("GITHUB_REPOSITORY") == REPO, "Wrong release repository")
    release = find_release()
    require(release and release["draft"] and release["target_commitish"] == commit,
            "No matching draft for this tag")
    with tempfile.TemporaryDirectory() as tmp:
        folder = Path(tmp)
        sequences = {int(match[1]) for asset in release["assets"]
                     if (match := re.search(r"-1A([1-9][0-9]*)-", asset["name"]))}
        require(len(sequences) == 1, "Draft must contain one build sequence")
        sequence = sequences.pop()
        apks = {key: folder / filename(key, sequence) for key in OUTPUTS}
        sums = folder / SUMS
        files = [*apks.values(), sums]
        require({a["name"] for a in release["assets"]} == {p.name for p in files},
                "Expected all signed Release and Debug APKs and SHA256SUMS")
        for path in files:
            asset = next(a for a in release["assets"] if a["name"] == path.name)
            with path.open("wb") as dest:
                subprocess.run(["gh", "api", f"repos/{REPO}/releases/assets/{asset['id']}",
                                "-H", "Accept: application/octet-stream"], stdout=dest, check=True)
        require(sums.read_text() == verify(apks, commit, sequence), "Incorrect SHA256SUMS")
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
    args = parser.parse_args()
    head = output("git", "rev-parse", "HEAD")
    if args.command in ("check-tag", "publish"):
        require(os.environ.get("GITHUB_REF") == f"refs/tags/{TAG}", f"Expected tag {TAG}")
        if args.command == "publish":
            publish(head)
    else:
        prepare(head, args.command == "draft")
