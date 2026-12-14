"""Prepare a signed GitHub draft locally and publish it from the matching tag."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
REPO = "skyrocketingHong/FuyaoKeyboard"
CERT = "128026509b3d91c3a9b94ab9b81de00970c5190d48f565c4c5e06083be788962"
IDENTITIES = {"fuyao": "ing.fuyaoskyrocket.keyboard", "miui": "com.baidu.input_mi"}
VERSIONS = (ROOT / "build-logic/convention/src/main/kotlin/Versions.kt").read_text()
VERSION = re.search(r'const val baseVersionName = "(\d+\.\d+\.\d+)"', VERSIONS)[1]
DISPLAY = VERSION.rsplit(".", 1)[0] if VERSION.endswith(".0") else VERSION
TAG = f"v{VERSION}"
TITLE = f"FuyaoKeyboard {DISPLAY}"
VARIANTS = {identity + mode: package for identity, package in IDENTITIES.items()
            for mode in ("Lite", "Universal")}
FILES = {v: f"FuyaoKeyboard-{DISPLAY}-{v}-release.apk" for v in VARIANTS}
SUMS = "SHA256SUMS"


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def output(*args):
    return subprocess.check_output(args, text=True, cwd=ROOT).strip()


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def check_apk(apk, variant, commit):
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools" / re.search(
        r'const val defaultBuildTools = "([^"]+)"', VERSIONS)[1]
    signing = output(tools / "apksigner", "verify", "--print-certs", apk)
    require(set(re.findall(r"certificate SHA-256 digest: ([a-f0-9]+)", signing)) == {CERT},
            f"Unexpected signing certificate in {apk.name}")
    subprocess.run([tools / "zipalign", "-c", "-P", "16", "4", apk], check=True)
    info = output(tools / "aapt2", "dump", "badging", apk)
    package = VARIANTS[variant]
    sdk = dict(re.findall(r"const val (minSdk|targetSdk) = (\d+)", VERSIONS))
    require(info.startswith(f"package: name='{package}' ") and f"versionName='{DISPLAY}'" in info
            and all(f"{key}Version:'{sdk[key]}'" in info.splitlines() for key in ("minSdk", "targetSdk"))
            and "native-code: 'arm64-v8a'" in info.splitlines() and "application-debuggable" not in info,
            f"Wrong package, version, ABI or build type in {apk.name}")
    with zipfile.ZipFile(apk) as contents:
        require(any(commit.encode() in contents.read(name) for name in contents.namelist()
                    if name.endswith(".dex")), f"Missing source commit in {apk.name}")
        for line in (ROOT / "voice-native/qnn.sha256").read_text().splitlines():
            digest, source = line.split()
            name = Path(source).name
            entry = ("lib/arm64-v8a/" if name.endswith(".so") else "assets/voice/") + name
            if variant.endswith("Lite") and name in ("libmodel.so", "libQnnHtpPrepare.so"):
                require(entry not in contents.namelist(), f"Unexpected {name} in {apk.name}")
                continue
            with contents.open(entry) as stream:
                require(hashlib.file_digest(stream, "sha256").hexdigest() == digest,
                        f"Incorrect {name} in {apk.name}")
    return int(re.search(r"versionCode='(\d+)'", info)[1])


def changelog(name):
    sections = (ROOT / name).read_text().split("\n## ")
    entries = [s.partition("\n")[2].strip() for s in sections if s.partition("\n")[0] == DISPLAY]
    require(len(entries) == 1 and entries[0], f"Expected one ## {DISPLAY} entry in {name}")
    return entries[0]


def notes(apks):
    base = f"https://github.com/{REPO}/releases/download/{TAG}"
    docs = f"https://github.com/{REPO}/blob/{TAG}"
    rows = [
        "## 下载 APK / Downloads",
        "",
        "**Android 17+ (arm64-v8a)**  |  推荐标准精简版 / Recommended **fuyaoLite**",
        "",
        "| 版本 / Edition | 精简包 / Lite | 通用模型包 / Universal |",
        "| --- | --- | --- |",
    ]
    for identity, label in [("fuyao", "标准版 / Standard"), ("miui", "HyperOS")]:
        links = []
        for mode in ("Lite", "Universal"):
            variant = identity + mode
            apk = apks[variant]
            links.append(f"[{variant}]({base}/{apk.name}) ({apk.stat().st_size / 2**20:.1f} MiB)")
        rows.append(f"| {label} | {' | '.join(links)} |")
    rows.extend(["", f"[SHA256SUMS]({base}/{SUMS}) | [安装指南]({docs}/README_ZH.md#首次使用) | "
                 f"[Setup]({docs}/README.md#first-time-setup)", "", "## 简体中文", "",
                 changelog("CHANGELOG_ZH.md"), "", "## English", "", changelog("CHANGELOG.md")])
    return "\n".join(rows)


def verify(apks, commit, local):
    codes = set()
    for variant, apk in apks.items():
        code = check_apk(apk, variant, commit)
        codes.add(code)
        if local:
            build = json.loads((apk.parent / "build-metadata.json").read_text())
            output_info = json.loads((apk.parent / "output-metadata.json").read_text())
            require(build["commitHash"] == commit and build["versionName"] == VERSION
                    and output_info["elements"][0]["versionCode"] == code,
                    f"Stale Gradle output for {variant}")
        else:
            require(str(code) == os.environ["RELEASE_CODE"], f"Wrong version code for {variant}")
        print(f"Verified {apk.name} ({code})")
    require(len(codes) == 1, "Mixed version codes")
    return "".join(f"{sha256(apk)}  {apk.name}\n" for apk in apks.values())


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
    apks = {v: ROOT / "app/build/outputs/apk" / v / "release" / name for v, name in FILES.items()}
    directory = ROOT / "build" / "release" / TAG
    directory.mkdir(parents=True, exist_ok=True)
    sums = directory / SUMS
    sums.write_text(verify(apks, commit, local=True))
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
        apks = {v: folder / name for v, name in FILES.items()}
        sums = folder / SUMS
        files = [*apks.values(), sums]
        require({a["name"] for a in release["assets"]} == {p.name for p in files},
                "Expected four signed APKs and SHA256SUMS")
        for path in files:
            asset = next(a for a in release["assets"] if a["name"] == path.name)
            with path.open("wb") as dest:
                subprocess.run(["gh", "api", f"repos/{REPO}/releases/assets/{asset['id']}",
                                "-H", "Accept: application/octet-stream"], stdout=dest, check=True)
        require(sums.read_text() == verify(apks, commit, local=False), "Incorrect SHA256SUMS")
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
