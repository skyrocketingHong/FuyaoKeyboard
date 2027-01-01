"""Inspect Xcode products without launching, resigning or modifying any bundle."""

import argparse
import datetime
import hashlib
import json
import os
import plistlib
import re
import subprocess
from pathlib import Path


def require(condition, description):
    if not condition:
        raise SystemExit(f"Verification failed: {description}")


def env(key):
    value = os.environ.get(key)
    require(value, f"missing {key}")
    return value


def run(*args, combined=False):
    return subprocess.check_output(args, stderr=subprocess.STDOUT if combined else subprocess.DEVNULL)


def sha256(file):
    with file.open("rb") as stream:
        result = hashlib.sha256()
        for chunk in iter(lambda: stream.read(1 << 20), b""):
            result.update(chunk)
        return result.hexdigest()


def directory_digest(root):
    # Hash the sorted file manifest, including relative paths and symlink targets.
    root = root.resolve(strict=True)
    full = hashlib.sha256()
    for path in sorted(root.rglob("*")):
        if path.is_symlink():
            require(root in path.resolve(strict=True).parents, "external symlink")
            item = "link:" + os.readlink(path)
        elif path.is_file():
            item = sha256(path)
        else:
            continue
        full.update((path.relative_to(root).as_posix() + "\0" + item + "\0").encode())
    return full.hexdigest()


def verify_requirement(bundle, requirement):
    # Without '=', codesign interprets requirement text as a filename.
    run("codesign", "--verify", "--strict", "--deep", "-R=" + requirement, bundle)


def verify_signature(bundle, info, mac, nested, base, team, phase):
    verify_requirement(bundle, f'anchor apple generic and certificate leaf[subject.OU] = "{team}"')
    signature = run("codesign", "-d", "--verbose=4", bundle, combined=True).decode()
    require("TeamIdentifier=" + team in signature.splitlines(), "team")
    if mac:
        require(re.search(r"flags=0x[0-9a-f]+\([^)]*runtime", signature), "hardened runtime")
    if mac and os.environ.get("FUYAO_INSTALLER_IDENTITY"):
        require("Authority=Developer ID Application:" in signature, "Developer ID Application")
    entitlements = plistlib.loads(run("codesign", "-d", "--entitlements", "-", "--xml", bundle))
    require(entitlements.get("com.apple.security.application-groups") == ["group." + base], "app group")
    bundle_id = info["CFBundleIdentifier"]
    keychain = info["FuyaoKeychainGroup"]
    require(keychain.endswith("." + base), "keychain group suffix")
    expected_groups = {keychain}
    if not nested:
        transfer = info["FuyaoTransferKeychainGroup"]
        require(transfer == keychain[:-len(base)] + bundle_id + ".transfer", "private transfer group")
        expected_groups.add(transfer)
    require(set(entitlements.get("keychain-access-groups", [])) == expected_groups, "keychain access")
    if phase == "release":
        for key in ("get-task-allow", "com.apple.security.get-task-allow"):
            require(not entitlements.get(key), "debug permission in release")
    if mac and not nested:
        require(entitlements.get("com.apple.security.app-sandbox"), "settings sandbox")
    profile = bundle / ("Contents/embedded.provisionprofile" if mac else "embedded.mobileprovision")
    if not mac or profile.exists():
        receipt = plistlib.loads(run("security", "cms", "-D", "-i", profile))
        require(team in receipt["TeamIdentifier"], "provisioning team")
        expires = receipt["ExpirationDate"].replace(tzinfo=datetime.timezone.utc)
        require(expires > datetime.datetime.now(datetime.timezone.utc), "expired provisioning profile")
        groups = receipt.get("ApplicationIdentifierPrefix", [])
        require(any(keychain == p + "." + base for p in groups), "profile keychain prefix")
        app_key = "com.apple.application-identifier" if mac else "application-identifier"
        identifier = entitlements.get(app_key)
        approved = receipt["Entitlements"]
        require(identifier == approved.get(app_key) and identifier in {p + "." + bundle_id for p in groups},
                "provisioned bundle identifier")
        require("group." + base in approved.get("com.apple.security.application-groups", []), "provisioned group")
    else:
        require(keychain == team + "." + base, "unprovisioned keychain prefix")


def verify_local_signature(bundle, info, ime, phase):
    """Return the companion hash from the signed settings plist or the IME itself."""
    verify_requirement(bundle, f'identifier "{info["CFBundleIdentifier"]}"')
    display = run("codesign", "-d", "--verbose=4", bundle, combined=True).decode()
    require("Signature=adhoc" in display.splitlines() and "TeamIdentifier=not set" in display.splitlines(),
            "local ad-hoc signature")
    require(not (bundle / "Contents/embedded.provisionprofile").exists(), "unexpected local profile")
    raw = run("codesign", "-d", "--entitlements", "-", "--xml", bundle)
    rights = plistlib.loads(raw) if raw else {}
    require(rights == ({"com.apple.security.get-task-allow": True} if phase == "beta" else {}),
            "unexpected local entitlements")
    if phase == "release":
        require(re.search(r"flags=0x[0-9a-f]+\([^)]*runtime", display), "local hardened runtime")
    if ime:
        match = re.search(r"^CDHash=([0-9a-f]{40})$", display, re.MULTILINE)
        require(match, "local input method code directory hash")
        return match[1]
    expected = info.get("FuyaoLocalInputMethodCDHash", "")
    require(re.fullmatch("[0-9a-f]{40}", expected), "missing local input method binding")
    return expected


def verify_localizations(resources, target):
    # Xcode can emit UTF-16 or binary .strings depending on the destination.
    def table(language):
        path = resources / (language + ".lproj") / "Localizable.strings"
        require(path.is_file(), f"{target} missing {language} strings")
        values = json.loads(run("plutil", "-convert", "json", "-o", "-", path))
        require(isinstance(values, dict) and values and
                all(isinstance(v, str) and v.strip() for v in values.values()), f"{target} empty strings")
        return values

    primary, english = table("zh-Hans"), table("en")
    require(primary.keys() == english.keys(), f"{target} inconsistent localization keys")
    for key in primary:
        formats = [sorted(re.findall(r"%(?:lld|ld|d|@|f)", value)) for value in (key, primary[key], english[key])]
        require(formats[0] == formats[1] == formats[2], f"{target} invalid localization format: {key}")


def verify(bundle, mode, phase, team):
    require(bundle.is_dir() and not bundle.is_symlink(), "missing bundle")
    mac = (bundle / "Contents").is_dir()
    require(bundle.suffix in (".app", ".appex"), "bundle extension")
    directory = bundle / "Contents" if mac else bundle
    info = plistlib.loads((directory / "Info.plist").read_bytes())
    base = "ing.fuyaoskyrocket.keyboard" + (".beta" if phase == "beta" else "")
    name = "Fuyao Keyboard" + (" Beta" if phase == "beta" else "")
    extension = bundle.suffix == ".appex"
    ime = mac and info.get("CFBundleExecutable") == "FuyaoInputMethod"
    if mac:
        source_id = base + ".mac.inputmethod"
        suffix, target = (".mac.inputmethod.Fuyao", "FuyaoInputMethod") if ime else (".mac", "FuyaoKeyboardMac")
    else:
        suffix, target = (".extension", "FuyaoKeyboardExtension") if extension else ("", "FuyaoKeyboard")
    platform = info["DTPlatformName"]
    require(platform in (["macosx"] if mac else ["iphoneos", "iphonesimulator"]), "platform")
    require(mode == "unsigned" or platform != "iphonesimulator", "simulator cannot be distributed")
    require(mode != "local" or mac, "local signing is for macOS only")
    require(mode == "local" or not info.get("FuyaoLocalInputMethodCDHash"), "unexpected local input method binding")
    binary_name = target if ime or extension else name
    if not ime and not extension:
        require(bundle.name == name + ".app", "application filename")
    expected = {
        "CFBundleIdentifier": base + suffix, "CFBundleExecutable": binary_name, "CFBundleName": name,
        "CFBundleDisplayName": name, "CFBundlePackageType": "XPC!" if extension else "APPL",
        "CFBundleShortVersionString": env("MARKETING_VERSION"), "CFBundleVersion": env("CURRENT_PROJECT_VERSION"),
        "FuyaoBuildTrain": env("FUYAO_BUILD_TRAIN"), "FuyaoAppGroup": "group." + base,
        "LSMinimumSystemVersion" if mac else "MinimumOSVersion": "27.0",
    }
    for key, value in expected.items():
        require(info.get(key) == value, f"{target} {key}")
    if not mac:
        require(info.get("UIDeviceFamily") == [1, 2], f"{target} must support both iPhone and iPad")
    require("NSMicrophoneUsageDescription" not in info, "unexpected microphone permission")
    if extension:
        point = info["NSExtension"]
        require(point["NSExtensionPointIdentifier"] == "com.apple.keyboard-service" and
                point["NSExtensionPrincipalClass"] == target + ".KeyboardViewController" and
                point["NSExtensionAttributes"]["RequestsOpenAccess"] is True, "keyboard extension declaration")
    elif not mac:
        for key in ("CFBundleIcons", "CFBundleIcons~ipad"):
            icon = info[key]["CFBundlePrimaryIcon"]
            require(icon.get("CFBundleIconName") == "AppIcon" and (directory / "Assets.car").is_file(),
                    f"{target} {key} application icon")
        extensions = list((bundle / "PlugIns").glob("*.appex"))
        require(len(extensions) == 1 and extensions[0].name == "FuyaoKeyboardExtension.appex", "embedded extension")
        verify(extensions[0], mode, phase, team)
    elif ime:
        connection = "FuyaoInputMethod" + ("_beta" if phase == "beta" else "") + "_Connection"
        require(".inputmethod." in info["CFBundleIdentifier"] and info["TISInputSourceID"] == source_id and
                info["InputMethodConnectionName"] == connection and info.get("LSUIElement") is True and
                info["InputMethodServerControllerClass"] == "FuyaoInputController" and
                info["FuyaoSettingsID"] == base + ".mac", "input method registration")
        template = "InputSourceTemplate.tiff"
        require(info.get("TISIconIsTemplate") is True and info.get("tsInputMethodIconFileKey") == template and
                (directory / "Resources" / template).is_file(), "input source template icon")
        modes = info["ComponentInputModeDict"]
        mode_id = source_id + ".Hans"
        hans = modes["tsInputModeListKey"][mode_id]
        require(modes["tsVisibleInputModeOrderedArrayKey"] == [mode_id] and
                hans["TISInputSourceID"] == mode_id and hans["TISIntendedLanguage"] == "zh-Hans" and
                hans["tsInputModeIsVisibleKey"] is True and hans["tsInputModeDefaultStateKey"] is True and
                hans.get("TISIconIsTemplate") is True and
                hans["tsInputModeMenuIconFileKey"] == template and hans["tsInputModePaletteIconFileKey"] == template,
                "visible Chinese input mode")
        for language in ("en", "zh-Hans"):
            path = directory / "Resources" / (language + ".lproj") / "InfoPlist.strings"
            labels = json.loads(run("plutil", "-convert", "json", "-o", "-", path))
            # The system menu reads this table directly, without falling back to Info.plist.
            require(all(labels.get(key) == name for key in ("CFBundleName", "CFBundleDisplayName", source_id)),
                    f"{language} localized input menu name")
            require(labels[mode_id].startswith(name + " "), "localized input mode name")
    elif mac:
        require(info["FuyaoInputSourceID"] == source_id and info["FuyaoInputMethodID"] == source_id + ".Fuyao" and
                info["FuyaoInputModeID"] == source_id + ".Hans",
                "settings app input method identifiers")
    if mac:
        require(info.get("CFBundleIconName") == "AppIcon" and info.get("CFBundleIconFile") == "AppIcon" and
                (directory / "Resources/AppIcon.icns").is_file() and
                (directory / "Resources/Assets.car").is_file(), f"{target} application icon")
    executable = directory / "MacOS" / binary_name if mac else directory / binary_name
    if mode == "local":
        # A deep signature check alone can pass even when dyld will reject a
        # bundled library. Both ad-hoc executables link only system libraries.
        libraries = run("xcrun", "otool", "-arch", "arm64", "-L", executable).decode().splitlines()[1:]
        require(libraries, f"{target} missing dynamic library list")
        for line in libraries:
            path = line.strip().partition(" (compatibility version")[0]
            require(path.startswith(("/System/Library/", "/usr/lib/")),
                    f"{target} cannot load {path} with hardened ad-hoc signing")
    for binary in [executable, *executable.parent.glob("*.dylib")]:
        require(run("xcrun", "lipo", "-archs", binary).split() == [b"arm64"], f"{binary.name} architecture")
        actual = run("xcrun", "vtool", "-show-build", binary).decode()
        expected_platform = {"iphoneos": "IOS", "iphonesimulator": "IOSSIMULATOR", "macosx": "MACOS"}[platform]
        require(re.search(r"platform\s+" + expected_platform + r"\b", actual), f"{binary.name} platform")
    resources = directory / "Resources" if mac else directory
    verify_localizations(resources, target)
    native = resources / "FuyaoKeyboardKit_RimeKit.bundle"
    if mac:
        native = native / "Contents/Resources"
    for file in ("Notices/third-party-notices.zip", "Notices/LICENSE.txt", "Notices/LICENSE.rime-ice",
                 "Notices/LICENSE.FuyaoRime", "Notices/lua/fuyao_radical.lua", "opencc/t2s.json"):
        require((native / file).is_file(), f"{target} missing {file}")
    companion = None
    if mode == "distribution":
        verify_signature(bundle, info, mac, ime or extension, base, team, phase)
    elif mode == "local":
        companion = verify_local_signature(bundle, info, ime, phase)
    print(json.dumps({"target": target, "identifier": base + suffix, "version": info["CFBundleShortVersionString"],
                      "build": info["CFBundleVersion"], "train": info["FuyaoBuildTrain"], "platform": platform,
                      "architecture": "arm64", "signatureVerified": mode == "distribution",
                      **({} if mac else {"deviceFamilies": info["UIDeviceFamily"]}),
                      **({"localAdHocVerified": True, "inputMethodCDHash": companion} if companion else {}),
                      "executableSHA256": sha256(executable), "manifestSHA256": directory_digest(bundle)}))
    return companion


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.set_defaults(mode="distribution")
    signing = parser.add_mutually_exclusive_group()
    signing.add_argument("--unsigned", dest="mode", action="store_const", const="unsigned",
                         help="compile checks only, skip signature validation")
    signing.add_argument("--local", dest="mode", action="store_const", const="local",
                         help="verify the local ad-hoc build, without distribution credentials")
    parser.add_argument("bundles", nargs="+", type=Path)
    args = parser.parse_args()
    phase = env("FUYAO_BUILD_PHASE")
    require(phase in ("beta", "release"), "phase")
    require(re.fullmatch(r"[1-9][0-9]*", env("CURRENT_PROJECT_VERSION")), "numeric build number")
    team = env("DEVELOPMENT_TEAM") if args.mode == "distribution" else ""
    if args.mode == "distribution":
        require(re.fullmatch(r"[A-Z0-9]{10}", team), "developer team")
    companions = set()
    for bundle in args.bundles:
        try:
            companions.add(verify(bundle.absolute(), args.mode, phase, team))
        except (OSError, KeyError, ValueError, plistlib.InvalidFileException, subprocess.CalledProcessError):
            raise SystemExit(f"Verification failed: invalid or incomplete {bundle.name}") from None
    if args.mode == "local":
        require(len(companions) == 1, "mismatched local input method")


if __name__ == "__main__":
    main()
