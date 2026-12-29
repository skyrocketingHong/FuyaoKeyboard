"""Build arm64 Rime slices from locked upstream binaries and restricted Lua libraries."""

import fcntl
import hashlib
import json
import re
import shutil
import subprocess
import tempfile
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
LOCK = json.loads((HERE / "Dependencies.lock").read_bytes())
BUILD = HERE / "build"
CACHE = BUILD / "downloads"
RESOURCES = HERE.parent / "Sources" / "RimeKit" / "Resources"
SLICES = (
    ("macos-arm64_x86_64", "macosx", "arm64-apple-macos27.0"),
    ("ios-arm64", "iphoneos", "arm64-apple-ios27.0"),
    ("ios-arm64_x86_64-simulator", "iphonesimulator", "arm64-apple-ios27.0-simulator"),
)


def run(*args):
    return subprocess.check_output(args, text=True).strip()


def verify(path, expected):
    if hashlib.sha256(path.read_bytes()).hexdigest() != expected:
        raise SystemExit(f"SHA-256 mismatch: {path.name}")


def fetch():
    repo = LOCK["packaging"]
    base = f"https://github.com/{repo}/releases/download/{LOCK['tag']}"
    ice = LOCK["luaSources"]["iDvel/rime-ice"]
    fuyao = LOCK["luaSources"]["skyrocketingHong/FuyaoRime"]
    raw = f"https://raw.githubusercontent.com/skyrocketingHong/FuyaoRime/{fuyao}"
    sources = {
        "rime-ice.tar.gz": f"https://codeload.github.com/iDvel/rime-ice/tar.gz/{ice}",
        "fuyao_radical.lua": f"{raw}/overlay/lua/fuyao_radical.lua",
        "LICENSE.FuyaoRime": f"{raw}/LICENSE",
        "librime.tar.gz": f"https://codeload.github.com/rime/librime/tar.gz/{LOCK['librime']}",
        "package.tar.gz": f"https://codeload.github.com/{repo}/tar.gz/{LOCK['revision']}",
        "lua-5.4.8.tar.gz": "https://www.lua.org/ftp/lua-5.4.8.tar.gz",
    }
    for name, digest in LOCK["sha256"].items():
        dest = CACHE / name
        if not dest.is_file():
            partial = CACHE / (name + ".part")
            run("curl", "--proto", "=https", "--retry", "3", "--retry-all-errors",
                "--max-time", "240", "-fsSL", sources.get(name, f"{base}/{name}"), "-o", partial)
            verify(partial, digest)
            partial.replace(dest)
        verify(dest, digest)

    meta = json.loads((CACHE / "build-metadata.json").read_bytes())
    if meta["upstream_commit"] != LOCK["librime"] or meta["packaging_version"] != LOCK["tag"]:
        raise SystemExit("Unexpected librime release metadata")
    plugins = {p["module"]: p["commit"] for p in meta["plugins"] if p["license"] == "BSD-3-Clause"}
    if not LOCK["plugins"].items() <= plugins.items():
        raise SystemExit("Unexpected librime plugin revision or license")


def resources(work):
    notices = work / "Resources" / "Notices"
    notices.mkdir(parents=True)
    for name in ("LICENSE.txt", "THIRD_PARTY_NOTICES.md", "third-party-notices.zip", "build-metadata.json"):
        shutil.copyfile(CACHE / name, notices / name)
    with zipfile.ZipFile(notices / "third-party-notices.zip") as archive:
        for name in ("plugins/lua", "plugins/octagram", "plugins/predict", "vcpkg/opencc",
                     "vcpkg/leveldb", "vcpkg/lua", "vcpkg/marisa-trie", "vcpkg/yaml-cpp"):
            if not archive.read(f"third-party-notices/{name}.txt"):
                raise SystemExit("Missing license for " + name)

    # Only ship these reviewed, unmodified GPL-3.0 sources. In particular, the
    # expression evaluator, debugging and filesystem-writing scripts are not shipped.
    run("tar", "xzf", CACHE / "rime-ice.tar.gz", "-C", work)
    ice = work / ("rime-ice-" + LOCK["luaSources"]["iDvel/rime-ice"])
    scripts = notices / "lua"
    scripts.mkdir()
    for stem in ("autocap_filter", "convert_ar_num_to_zh", "corrector", "date_translator", "force_gc",
                 "long_word_filter", "lunar", "number_translator", "pin_cand_filter", "reduce_english_filter",
                 "search", "select_character", "t9_preedit", "unicode", "uuid", "v_filter"):
        shutil.copyfile(ice / "lua" / f"{stem}.lua", scripts / f"{stem}.lua")
    shutil.copyfile(ice / "lua" / "lunar.db", scripts / "lunar.db")
    shutil.copyfile(ice / "LICENSE", notices / "LICENSE.rime-ice")
    shutil.copyfile(CACHE / "fuyao_radical.lua", scripts / "fuyao_radical.lua")
    shutil.copyfile(CACHE / "LICENSE.FuyaoRime", notices / "LICENSE.FuyaoRime")
    (notices / "LuaSources.txt").write_text("GPL-3.0\n" + "".join(
        f"https://github.com/{name}/tree/{revision}\n"
        for name, revision in LOCK["luaSources"].items()))

    run("tar", "xzf", CACHE / "package.tar.gz", "-C", work)
    package = work / ("librime-xcframework-" + LOCK["revision"])
    if LOCK["sha256"]["librime-static.xcframework.zip"] not in (package / "Package.swift").read_text():
        raise SystemExit("Static archive does not match pinned Swift package")
    data = package / "Sources" / "RimeOpenCCData"
    manifest = json.loads((data / "manifest.json").read_bytes())
    opencc = work / "Resources" / "opencc"
    opencc.mkdir()
    for name, digest in manifest["files"].items():
        file = data / "opencc" / name
        verify(file, digest)
        shutil.copyfile(file, opencc / name)


def restrict_resources(work):
    # The native resolver consumes schema/dictionary IDs *after* YAML patching.
    # Validate here as well as at ZIP extraction, before either lookup or write.
    src = work / ("librime-" + LOCK["librime"]) / "src" / "rime"
    common = (src / "common.h").read_text()
    # Keep upstream's exact path type and ABI, omitting unused Boost declarations.
    common = common[:common.index("#include <rime/build_config.h>")] + (
        "#include <filesystem>\nnamespace rime {\nusing std::string;\n" + common[common.index("class path :"):])
    (src / "common.h").write_text(common)
    source = (src / "resource.cc").read_text().replace("#include <boost/algorithm/string.hpp>", "")
    source = re.sub(r"boost::(starts_with|ends_with)\((\w+), ", r"\2.\1(", source)
    guard = """
  const std::filesystem::path relative(resource_id);
  if (relative.is_absolute() || resource_id.find('\\0') != string::npos)
    return {};
  for (const auto& part : relative)
    if (part == "..") return {};
"""
    method = "path ResourceResolver::ResolvePath(const string& resource_id) {"
    fallback = "auto default_path = ResourceResolver::ResolvePath(resource_id);"
    if source.count(method) != 1 or source.count(fallback) != 1:
        raise SystemExit("Unexpected upstream resource resolver")
    source = source.replace(method, method + guard)
    source = source.replace(fallback, fallback + "\n  if (default_path.empty()) return {};")
    (src / "resource.cc").write_text(source)


def build_slice(work, folder, sdk, target):
    source = work / "librime-static.xcframework" / folder / "librime.a"
    stage = work / sdk
    stage.mkdir()
    binary = stage / "libCRime.a"
    if run("xcrun", "lipo", "-archs", source) == "arm64":
        shutil.copyfile(source, binary)
    else:
        run("xcrun", "lipo", "-thin", "arm64", source, "-output", binary)

    # Keep the pinned Lua ABI. Replace the OS, I/O and module loader objects to
    # exclude command execution, dynamic loading and terminating the host.
    flags = ["xcrun", "--sdk", sdk, "clang", "-target", target, "-isysroot",
             run("xcrun", "--sdk", sdk, "--show-sdk-path"), "-fapplication-extension", "-Os"]
    objects = []
    for module in ("loadlib", "liolib", "loslib"):
        obj = stage / (module + ".c.o")
        run(*flags, "-Dl_system(cmd)=(-1)", "-c", work / "lua-5.4.8" / "src" / (module + ".c"), "-o", obj)
        objects.append(obj)
    src = work / ("librime-" + LOCK["librime"]) / "src"
    resolver = stage / "resource.cc.o"
    run(*flags, "-std=c++20", "-I", src, "-c", src / "rime/resource.cc", "-o", resolver)
    run("xcrun", "ar", "-r", binary, *objects, resolver)
    run("xcrun", "ranlib", binary)
    symbols = run("xcrun", "nm", "-gU", binary)
    for symbol in ("_rime_get_api", "_luaL_newstate", "_opencc_open", "leveldb2DB4Open",
                   "rime_require_module_lua", "rime_require_module_octagram", "rime_require_module_predict"):
        if symbol not in symbols:
            raise SystemExit(f"{sdk}: missing {symbol}")
    forbidden = {"_fork", "_popen", "_system", "_dlopen", "_posix_spawn", "_UIApplicationMain",
                 "_NSApplicationMain", "_OBJC_CLASS_$_UIApplication"}
    if forbidden.intersection(run("xcrun", "nm", "-u", binary).splitlines()):
        raise SystemExit(f"{sdk}: unsafe extension symbols")
    headers = stage / "Headers"
    headers.mkdir()
    header = work / ("librime-" + LOCK["librime"]) / "src" / "rime_api.h"
    if header.read_bytes() != (source.parent / "Headers" / "rime_api.h").read_bytes():
        raise SystemExit("Unexpected librime C API")
    shutil.copyfile(header, headers / header.name)
    (headers / "module.modulemap").write_text('module CRime { header "rime_api.h" export * }\n')
    run(*flags, "-I", headers, work / "check.c", binary, "-lc++", "-o", stage / "check")
    return ["-library", binary, "-headers", headers]


def build(work):
    fetch()
    resources(work)
    run("tar", "xzf", CACHE / "librime.tar.gz", "-C", work)
    restrict_resources(work)
    run("tar", "xzf", CACHE / "lua-5.4.8.tar.gz", "-C", work)
    with zipfile.ZipFile(CACHE / "librime-static.xcframework.zip") as archive:
        archive.extractall(work)
    for name in ("loadlib", "liolib", "loslib"):
        file = work / "lua-5.4.8" / "src" / (name + ".c")
        file.write_text(re.sub(r'^\s*\{"(?:execute|exit|popen|loadlib|tmpname)",.+$', '',
                               file.read_text(), flags=re.MULTILINE))
    (work / "check.c").write_text('#include "rime_api.h"\nint main(void) { return !rime_get_api(); }\n')
    args = []
    for platform in SLICES:
        args.extend(build_slice(work, *platform))
    product = work / "CRime.xcframework"
    run("xcodebuild", "-create-xcframework", *args, "-output", product)
    for old, new in [(BUILD / product.name, product), (RESOURCES, work / "Resources")]:
        if old.exists():
            old.rename(work / (old.name + ".previous"))
        new.rename(old)
    print("Verified Rime + Lua, OpenCC and LevelDB for arm64 iOS, simulator and macOS.")


if __name__ == "__main__":
    CACHE.mkdir(parents=True, exist_ok=True)
    with (BUILD / ".lock").open("a") as lock, tempfile.TemporaryDirectory(dir=BUILD) as scratch:
        fcntl.flock(lock, fcntl.LOCK_EX)
        build(Path(scratch))
