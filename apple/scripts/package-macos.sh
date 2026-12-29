#!/bin/bash
# Explicit Developer ID packaging only. This script never installs or notarizes.
set -euo pipefail
if [[ $# != 3 || "${1##*/}" != FuyaoKeyboardMac.app || "${2##*/}" != FuyaoInputMethod.app || "$3" != *.pkg ]]; then
  echo "Usage: package-macos.sh <path/FuyaoKeyboardMac.app> <path/FuyaoInputMethod.app> <output.pkg>" >&2
  exit 2
fi
: "${FUYAO_INSTALLER_IDENTITY:?Developer ID Installer certificate required}"
: "${DEVELOPMENT_TEAM:?Apple team required}"
if [[ -e "$3" || -L "$3" || "$FUYAO_INSTALLER_IDENTITY" != "Developer ID Installer: "*" ($DEVELOPMENT_TEAM)" ]]; then
  echo "Refusing to replace a package or use a mismatched installer certificate." >&2
  exit 1
fi
here=$(cd "$(dirname "$0")" && pwd)
"$here/verify-artifacts.sh" "$1" "$2"
out=$(cd "$(dirname "$3")" && pwd)
work=$(mktemp -d "$out/.package.XXXXXX")
trap 'rm -rf "$work"' EXIT
root="$work/root"
mkdir -p "$root/Applications" "$root/Library/Input Methods"
suffix=""
if [[ "$FUYAO_BUILD_PHASE" == beta ]]; then suffix=" Beta"; fi
ditto "$1" "$root/Applications/FuyaoKeyboardMac${suffix}.app"
ditto "$2" "$root/Library/Input Methods/FuyaoInputMethod${suffix}.app"
pkgbuild --analyze --root "$root" "$work/components.plist"
python3 - "$work/components.plist" <<'PY'
import plistlib
import sys
from pathlib import Path
path = Path(sys.argv[1])
components = plistlib.loads(path.read_bytes())
for item in components:
    item.update(BundleIsRelocatable=False, BundleIsVersionChecked=True,
                BundleHasStrictIdentifier=True, BundleOverwriteAction="upgrade")
path.write_bytes(plistlib.dumps(components))
PY
identifier=$(plutil -extract CFBundleIdentifier raw "$1/Contents/Info.plist")
pkgbuild --root "$root" --component-plist "$work/components.plist" --install-location / \
  --identifier "$identifier.pkg" --version "$CURRENT_PROJECT_VERSION" --ownership recommended \
  --sign "$FUYAO_INSTALLER_IDENTITY" --timestamp "$work/Installer.pkg"
pkgutil --check-signature "$work/Installer.pkg" > "$work/signature.txt"
grep -Fq "$FUYAO_INSTALLER_IDENTITY" "$work/signature.txt"
ln "$work/Installer.pkg" "$3"
shasum -a 256 "$3"
