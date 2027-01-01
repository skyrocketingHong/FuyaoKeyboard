#!/bin/bash
# One product with a single, mandatory payload. Never install, launch or notarize.
set -euo pipefail
mode=distribution
case ${1:-} in
    --unsigned) mode=unsigned; shift ;;
    --local) mode=local; shift ;;
esac
suffix=""
if [[ ${FUYAO_BUILD_PHASE:-} == beta ]]; then suffix=" Beta"; fi
if [[ $# != 3 || "${1##*/}" != "Fuyao Keyboard${suffix}.app" || "${2##*/}" != FuyaoInputMethod.app || "$3" != *.pkg ]]; then
    echo "Usage: package-macos.sh [--unsigned|--local] <settings.app> <path/FuyaoInputMethod.app> <output.pkg>" >&2
    exit 2
fi
if [[ -e "$3" || -L "$3" ]]; then echo "Refusing to replace a package." >&2; exit 1; fi

here=$(cd "$(dirname "$0")" && pwd)
out=$(cd "$(dirname "$3")" && pwd)
work=$(mktemp -d "$out/.package.XXXXXX")
trap 'rm -rf "$work"' EXIT
trap 'exit 1' HUP INT TERM
verify=("$here/verify-artifacts.sh")
if [[ $mode == local ]]; then
    [[ ${FUYAO_SIGN:-0} == local && "$3" == *-local-unsigned.pkg ]] || exit 2
    verify+=(--local)
elif [[ $mode == unsigned ]]; then
    [[ ${FUYAO_SIGN:-0} == 0 && "$3" == *-unsigned.pkg && "$3" != *-local-unsigned.pkg ]] || exit 2
    verify+=(--unsigned)
else
    : "${FUYAO_INSTALLER_IDENTITY:?Developer ID Installer certificate required}"
    : "${DEVELOPMENT_TEAM:?Apple team required}"
    [[ "$FUYAO_INSTALLER_IDENTITY" == "Developer ID Installer: "*" ($DEVELOPMENT_TEAM)" ]] || exit 1
fi
"${verify[@]}" "$1" "$2" > "$work/original.jsonl"
root="$work/root"
settings="Applications/${1##*/}"
legacy_settings="Applications/FuyaoKeyboardMac${suffix}.app"
ime="Library/Input Methods/FuyaoInputMethod${suffix}.app"
mkdir -p "$root/Applications" "$root/Library/Input Methods"
ditto "$1" "$root/$settings"
ditto "$2" "$root/$ime"
pkgbuild --analyze --root "$root" "$work/components.plist"
python3 - "$work" "$settings" "$ime" <<'PY'
import plistlib
import sys
from pathlib import Path

work = Path(sys.argv[1])
path = work / "components.plist"
components = plistlib.loads(path.read_bytes())
if len(components) != 2 or {item["RootRelativeBundlePath"] for item in components} != set(sys.argv[2:]):
    raise SystemExit("Unexpected macOS components")
for item in components:
    item.update(BundleIsRelocatable=False, BundleIsVersionChecked=True,
                BundleHasStrictIdentifier=item["RootRelativeBundlePath"] != sys.argv[3],
                BundleOverwriteAction="upgrade")
    # PackageKit can use this hint to redirect the payload back to the old filename.
    item.pop("BundlePreviousNames", None)
path.write_bytes(plistlib.dumps(components))
for path, target in zip(sys.argv[2:], (Path(sys.argv[2]).stem, "FuyaoInputMethod"), strict=True):
    info = plistlib.loads((work / "root" / path / "Contents/Info.plist").read_bytes())
    if info["CFBundleExecutable"] != target:
        raise SystemExit("Unexpected application at the installation path")
requirements = {"os": [info["LSMinimumSystemVersion"]], "arch": ["arm64"]}
(work / "requirements.plist").write_bytes(plistlib.dumps(requirements))
PY

identifier=$(plutil -extract CFBundleIdentifier raw "$1/Contents/Info.plist")
source_id=$(plutil -extract TISInputSourceID raw "$2/Contents/Info.plist")
method_id=$(plutil -extract CFBundleIdentifier raw "$2/Contents/Info.plist")
mkdir "$work/scripts"
[[ $MARKETING_VERSION =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || exit 1
sed -e "s|@IME_PATH@|$ime|g" -e "s|@SETTINGS_ID@|$identifier|g" \
    -e "s|@SETTINGS_PATH@|$settings|g" -e "s|@OLD_SETTINGS_PATH@|$legacy_settings|g" \
    -e "s|@VERSION@|$MARKETING_VERSION|g" -e "s|@BUILD@|$CURRENT_PROJECT_VERSION|g" \
    -e "s|@LEGACY_ID@|$source_id|g" -e "s|@METHOD_ID@|$method_id|g" \
    "$here/preinstall-macos.sh" > "$work/scripts/preinstall"
chmod 755 "$work/scripts/preinstall"
/bin/sh -n "$work/scripts/preinstall"
product=(productbuild --product "$work/requirements.plist" --package "$work/Payload.pkg")
if [[ $mode == distribution ]]; then product+=(--sign "$FUYAO_INSTALLER_IDENTITY" --timestamp); fi
pkgbuild --root "$root" --component-plist "$work/components.plist" --scripts "$work/scripts" --install-location / \
    --identifier "$identifier.pkg" --version "$CURRENT_PROJECT_VERSION" --ownership recommended "$work/Payload.pkg"
"${product[@]}" "$work/Installer.pkg"
if [[ $mode == distribution ]]; then
    pkgutil --check-signature "$work/Installer.pkg" > "$work/signature.txt"
    grep -Fq "$FUYAO_INSTALLER_IDENTITY" "$work/signature.txt"
fi
pkgutil --expand-full "$work/Installer.pkg" "$work/expanded"
cmp "$work/scripts/preinstall" "$work/expanded/Payload.pkg/Scripts/preinstall"
payload="$work/expanded/Payload.pkg/Payload"
# Compare framework links themselves instead of walking Versions/Current twice.
diff -qr --no-dereference "$root" "$payload"
"${verify[@]}" "$payload/$settings" "$payload/$ime" > "$work/installed.jsonl"
cmp "$work/original.jsonl" "$work/installed.jsonl"
# Test the actual installer script against an upgrade that already has the new
# executable and display name, but was previously installed under the old path.
if grep -Fq '<previous-bundle-name' "$work/expanded/Payload.pkg/PackageInfo"; then exit 1; fi
probe="$work/test-volume"
mkdir -p "$probe/Applications"
ditto "$root/$settings" "$probe/$legacy_settings"
/bin/sh "$work/expanded/Payload.pkg/Scripts/preinstall" "$work/Installer.pkg" / "$probe"
[[ ! -e "$probe/$legacy_settings" && -d "$probe/$settings" ]] || exit 1
diff -qr --no-dereference "$root/$settings" "$probe/$settings"
ln "$work/Installer.pkg" "$3"
shasum -a 256 "$3"
