#!/bin/sh
# The package builder substitutes the verified IDs, paths and versions.
set -eu
volume=${3:?}
root=${volume%/}
app="$root/@IME_PATH@"
old="$root/@OLD_SETTINGS_PATH@"
new="$root/@SETTINGS_PATH@"
for part in "$root/Library" "$root/Library/Input Methods" "$root/Applications" "$app" "$old" "$new"; do
    [ ! -L "$part" ] || exit 1
done
check_bundle() {
    info="$1/Contents/Info.plist"
    [ -d "$1" ] && [ ! -L "$1/Contents" ] && [ -f "$info" ] && [ ! -L "$info" ] || exit 1
}
read_key() { /usr/bin/plutil -extract "$1" raw -expect string -o - "$info"; }

# Complete the IME preflight before changing either path.
if [ -e "$app" ]; then
    check_bundle "$app"
    case "$(read_key CFBundleIdentifier)" in
        @LEGACY_ID@|@METHOD_ID@) ;;
        *) exit 1 ;;
    esac
    [ "$(read_key CFBundleExecutable)" = FuyaoInputMethod ] || exit 1
    [ "$(read_key FuyaoSettingsID)" = '@SETTINGS_ID@' ] || exit 1
    [ "$(read_key TISInputSourceID)" = '@LEGACY_ID@' ] || exit 1
fi

# Installer decides whether to relocate a bundle before preinstall runs.
# Move only the known old name, leaving a complete signed app if installation stops.
[ -e "$old" ] || exit 0
[ ! -e "$new" ] || exit 1
check_bundle "$old"
[ "$(read_key CFBundleIdentifier)" = '@SETTINGS_ID@' ] || exit 1
name=${new##*/}
executable=$(read_key CFBundleExecutable)
case "$executable" in
    FuyaoKeyboardMac|"${name%.app}") ;;
    *) exit 1 ;;
esac
[ ! -L "$old/Contents/MacOS" ] && [ ! -L "$old/Contents/MacOS/$executable" ] &&
    [ -f "$old/Contents/MacOS/$executable" ] || exit 1
version=$(read_key CFBundleShortVersionString)
build=$(read_key CFBundleVersion)
case "$version" in ''|*[!0-9.]*) exit 1 ;; esac
printf '%s\n' "$version" | /usr/bin/grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$'
case "$build" in ''|*[!0-9]*) exit 1 ;; esac
printf '%s\n' "$version" '@VERSION@' | LC_ALL=C /usr/bin/sort -V -C
[ "$build" -le '@BUILD@' ] || exit 1
identity=$(/usr/bin/stat -f '%d:%i' "$old")
/bin/mv -hn "$old" "$new"
[ ! -e "$old" ] && [ "$(/usr/bin/stat -f '%d:%i' "$new")" = "$identity" ]
