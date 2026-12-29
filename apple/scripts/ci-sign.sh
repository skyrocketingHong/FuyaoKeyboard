#!/bin/bash
# Only the environment-protected signing step receives the P12 and provisioning profiles.
set -euo pipefail
umask 077
cd "$(dirname "$0")/../.."
[[ $GITHUB_ACTIONS == true && $RUNNER_ENVIRONMENT == github-hosted ]] || exit 1
[[ $GITHUB_EVENT_NAME == push || $GITHUB_EVENT_NAME == workflow_dispatch ]] || exit 1
[[ $FUYAO_BUILD_PHASE == beta || $FUYAO_BUILD_PHASE == release ]] || exit 1
[[ $PLATFORM == all || $PLATFORM == ios || $PLATFORM == macos ]] || exit 1
[[ -s $FUYAO_RESERVED_CONFIG && $DEVELOPMENT_TEAM =~ ^[A-Z0-9]{10}$ ]] || exit 1
: "${APPLE_CERTIFICATES_BASE64:?}" "${APPLE_CERTIFICATES_PASSWORD:?}"
scratch=$(mktemp -d "$RUNNER_TEMP/fuyao-sign.XXXXXXXX")
keychain="$scratch/signing.keychain-db"
profiles="$HOME/Library/Developer/Xcode/UserData/Provisioning Profiles"
mkdir -p "$profiles"
security list-keychains -d user > "$scratch/list"
original=()
while IFS= read -r item; do
    [[ -z $item ]] || original+=("$item")
done < <(sed -E 's/^[[:space:]]*"//;s/"[[:space:]]*$//' "$scratch/list")
(( ${#original[@]} > 0 )) || exit 1
touch "$scratch/installed"
cleanup() {
    set +e
    while IFS= read -r item; do rm -f "$item"; done < "$scratch/installed"
    security list-keychains -d user -s "${original[@]}"
    security delete-keychain "$keychain" >/dev/null 2>&1
    rm -rf "$scratch"
}
trap cleanup EXIT
trap 'exit 1' HUP INT TERM
password=$(openssl rand -hex 32)
security create-keychain -p "$password" "$keychain"
security set-keychain-settings -lut 7200 "$keychain"
security unlock-keychain -p "$password" "$keychain"
security list-keychains -d user -s "$keychain" "${original[@]}"
printf '%s' "$APPLE_CERTIFICATES_BASE64" | base64 -D > "$scratch/cert.p12"
security import "$scratch/cert.p12" -k "$keychain" -P "$APPLE_CERTIFICATES_PASSWORD" \
    -T /usr/bin/codesign -T /usr/bin/security -T /usr/bin/productbuild >/dev/null
unset APPLE_CERTIFICATES_BASE64 APPLE_CERTIFICATES_PASSWORD
rm "$scratch/cert.p12"
security set-key-partition-list -S apple-tool:,apple:,codesign: -s -k "$password" "$keychain" >/dev/null
unset password

base=ing.fuyaoskyrocket.keyboard
if [[ $FUYAO_BUILD_PHASE == beta ]]; then base+=.beta; fi

install_profile() {
    set -e
    local variable=$1 expected=$2 extension=$3 uuid target
    printf '%s' "${!variable:?}" | base64 -D > "$scratch/profile"
    security cms -D -i "$scratch/profile" -o "$scratch/$variable.plist"
    uuid=$(python3 - "$scratch/$variable.plist" "$expected" "$DEVELOPMENT_TEAM" <<'PY'
import datetime, plistlib, sys, uuid

with open(sys.argv[1], "rb") as stream:
    profile = plistlib.load(stream)
entitlements = profile["Entitlements"]
bundle, team = sys.argv[2:]
app = entitlements.get("application-identifier") or entitlements.get("com.apple.application-identifier")
if (team not in profile["TeamIdentifier"] or app not in {p + "." + bundle for p in profile["ApplicationIdentifierPrefix"]} or
        profile["ExpirationDate"].replace(tzinfo=datetime.timezone.utc) <= datetime.datetime.now(datetime.timezone.utc)):
    raise SystemExit("Wrong team, bundle identifier or expired provisioning profile")
print(str(uuid.UUID(profile["UUID"])).upper())
PY
)
    target="$profiles/$uuid.$extension"
    [[ ! -e $target && ! -L $target ]] || exit 1
    echo "$target" >> "$scratch/installed"
    cp "$scratch/profile" "$target"
    echo "::add-mask::$uuid" >&2
    printf '%s' "$uuid"
}

if [[ $PLATFORM != macos ]]; then
    : "${FUYAO_IOS_IDENTITY:?}"
    IOS_PROFILE=$(install_profile IOS_PROFILE_BASE64 "$base" mobileprovision)
    EXTENSION_PROFILE=$(install_profile EXTENSION_PROFILE_BASE64 "$base.extension" mobileprovision)
    export IOS_PROFILE EXTENSION_PROFILE
fi
if [[ $PLATFORM != ios ]]; then
    : "${FUYAO_MAC_IDENTITY:?}"
    MAC_PROFILE=$(install_profile MAC_PROFILE_BASE64 "$base.mac" provisionprofile)
    IME_PROFILE=$(install_profile IME_PROFILE_BASE64 "$base.mac.inputmethod.Fuyao" provisionprofile)
    export MAC_PROFILE IME_PROFILE
fi
unset IOS_PROFILE_BASE64 EXTENSION_PROFILE_BASE64 MAC_PROFILE_BASE64 IME_PROFILE_BASE64
FUYAO_SIGN=1 bash apple/scripts/build.sh "$PLATFORM"
