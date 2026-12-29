#!/bin/sh
# Read-only replacement for Installer's single-ID check during the IME rename.
# The package builder substitutes the verified channel and installation path.
set -eu
volume=${3:?}
root=${volume%/}
app="$root/@IME_PATH@"
info="$app/Contents/Info.plist"
for part in "$root/Library" "$root/Library/Input Methods" "$app" "$app/Contents" "$info"; do
    [ ! -L "$part" ] || exit 1
done
[ -e "$app" ] || exit 0
[ -d "$app" ] && [ -f "$info" ] || exit 1
read_key() { /usr/bin/plutil -extract "$1" raw -expect string -o - "$info"; }
case "$(read_key CFBundleIdentifier)" in
    @LEGACY_ID@|@METHOD_ID@) ;;
    *) exit 1 ;;
esac
[ "$(read_key CFBundleExecutable)" = FuyaoInputMethod ] &&
    [ "$(read_key FuyaoSettingsID)" = '@SETTINGS_ID@' ] &&
    [ "$(read_key TISInputSourceID)" = '@LEGACY_ID@' ]
