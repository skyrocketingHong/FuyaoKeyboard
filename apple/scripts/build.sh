#!/bin/bash
# A standalone local Mac build produces one test installer. Never launch or install.
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/toolchain.sh
platform=${1:-all}
export FUYAO_BUILD_PHASE=${FUYAO_BUILD_PHASE:-beta}
if [[ $platform == macos && -z ${CI:-} && -z ${FUYAO_SIGN+x} ]]; then
    export FUYAO_SIGN=local
fi
sign=${FUYAO_SIGN:-0}
case "$platform" in all|ios|simulator|macos) ;; *) echo "Choose all, ios, simulator or macos" >&2; exit 2 ;; esac
case "$FUYAO_BUILD_PHASE" in
    beta) config=Debug; app_name="Fuyao Keyboard Beta" ;;
    release) config=Release; app_name="Fuyao Keyboard" ;;
    *) echo "Choose beta or release" >&2; exit 2 ;;
esac
case "$sign:$platform" in
    0:*|1:ios|1:macos|1:all|local:macos) ;;
    *) echo "Invalid signing mode. Local signing requires the macos target." >&2; exit 2 ;;
esac

output="$(cd .. && pwd)/build/apple"
mkdir -p "$output"
if [[ ! -d Native/build/CRime.xcframework || ! -d Sources/RimeKit/Resources/opencc ||
      Native/Dependencies.lock -nt Native/build/CRime.xcframework || Native/build.py -nt Native/build/CRime.xcframework ]]; then
    bash scripts/build-native.sh
fi
python3 ../shared/generate-keyboard-catalog.py --check
args=(--phase "$FUYAO_BUILD_PHASE")
if [[ $sign == 1 ]]; then
    if [[ -n $(git status --porcelain -- . ../shared ../Android/app/src/main/res/raw ../Android/build-logic/convention/src/main/kotlin/Versions.kt ../Android/build-baseline.properties) ]]; then
        echo "Commit the Apple build inputs before recording their signed source revision." >&2
        exit 1
    fi
    : "${DEVELOPMENT_TEAM:?Set a signing team}"
    if [[ $platform != macos ]]; then
        : "${FUYAO_IOS_IDENTITY:?}" "${IOS_PROFILE:?}" "${EXTENSION_PROFILE:?}"
    fi
    if [[ $platform != ios ]]; then
        : "${FUYAO_MAC_IDENTITY:?}" "${MAC_PROFILE:?}" "${IME_PROFILE:?}" "${FUYAO_INSTALLER_IDENTITY:?}"
        if [[ $FUYAO_INSTALLER_IDENTITY != "Developer ID Installer: "*" ($DEVELOPMENT_TEAM)" ]]; then
            echo "Use a Developer ID Installer identity from the application team." >&2
            exit 1
        fi
    fi
    if [[ -n "${FUYAO_RESERVED_CONFIG:-}" ]]; then
        args+=(--reuse)
    else
        args+=(--reserve)
    fi
fi
version=$(python3 scripts/reserve-build-number.py "${args[@]}")
if [[ $sign == 1 && -n "${FUYAO_RESERVED_CONFIG:-}" ]]; then
    diff -u "$FUYAO_RESERVED_CONFIG" <(printf '%s\n' "$version")
fi
while read -r key equals value; do
    case "$key" in
        MARKETING_VERSION|CURRENT_PROJECT_VERSION|FUYAO_BUILD_TRAIN) export "$key=$value" ;;
        *) exit 1 ;;
    esac
done <<< "$version"
# Xcode's GUI can use the last local verification values without reserving a batch.
if [[ $sign == 0 && $config == Debug ]]; then
    python3 scripts/reserve-build-number.py --config "$output/Version.xcconfig" >/dev/null
fi
printf '%s\n' "$version"
common=(-project FuyaoKeyboard.xcodeproj -configuration "$config" -onlyUsePackageVersionsFromResolvedFile
    "MARKETING_VERSION=$MARKETING_VERSION" "CURRENT_PROJECT_VERSION=$CURRENT_PROJECT_VERSION"
    "FUYAO_BUILD_TRAIN=$FUYAO_BUILD_TRAIN")
revision=$(git rev-parse HEAD)
check=unsigned
mac_dir=Mac
if [[ $sign == local ]]; then
    # Local testing only. Keep Developer ID builds and their profiles isolated.
    check=local
    mac_dir=LocalMac
    common+=(CODE_SIGN_STYLE=Manual CODE_SIGN_IDENTITY=- DEVELOPMENT_TEAM= PROVISIONING_PROFILE_SPECIFIER=
        CODE_SIGN_ENTITLEMENTS= ENABLE_APP_SANDBOX=NO ENABLE_DEBUG_DYLIB=NO)
    if [[ $config == Release ]]; then common+=(CODE_SIGN_INJECT_BASE_ENTITLEMENTS=NO); fi
elif [[ $sign == 0 ]]; then
    common+=(CODE_SIGNING_ALLOWED=NO)
fi
build_target() {
    local target=$1 os=$2 dir=$3 sdk=$4 name=$5 app product="$app_name"
    if [[ $target == FuyaoInputMethod ]]; then product=$target; fi
    local flags=("${common[@]}" -scheme "$target" -destination "generic/platform=$os" -derivedDataPath "$output/$dir")
    if [[ $sign == 1 ]]; then
        local dest="$output/$FUYAO_BUILD_PHASE/$name/$CURRENT_PROJECT_VERSION"
        local archive="$dest/$target.xcarchive"
        if [[ -e "$archive" ]]; then echo "Archive already exists" >&2; exit 1; fi
        mkdir -p "$dest"
        flags+=("DEVELOPMENT_TEAM=$DEVELOPMENT_TEAM" CODE_SIGN_STYLE=Manual)
        if [[ $name == ios ]]; then
            flags+=("FUYAO_IOS_IDENTITY=$FUYAO_IOS_IDENTITY" "IOS_PROFILE=$IOS_PROFILE" "EXTENSION_PROFILE=$EXTENSION_PROFILE")
        else
            flags+=("FUYAO_MAC_IDENTITY=$FUYAO_MAC_IDENTITY" "MAC_PROFILE=$MAC_PROFILE" "IME_PROFILE=$IME_PROFILE")
        fi
        xcodebuild -quiet "${flags[@]}" -archivePath "$archive" archive
        app="$archive/Products/Applications/$product.app"
        if [[ $target == FuyaoInputMethod ]]; then app="$archive/Products/Library/Input Methods/$target.app"; fi
        bash scripts/verify-artifacts.sh "$app" | tee "$dest/$target.jsonl"
        printf '%s\n' "$revision" >"$dest/commit.txt"
    else
        xcodebuild -quiet "${flags[@]}" build
        app="$output/$dir/Build/Products/$config$sdk/$product.app"
        local dest="$output/$check/$FUYAO_BUILD_PHASE/$name"
        mkdir -p "$dest"
        bash scripts/verify-artifacts.sh "--$check" "$app" | tee "$dest/$target.jsonl"
    fi
}
if [[ $platform == all || $platform == ios ]]; then
    build_target FuyaoKeyboard iOS Mobile -iphoneos ios
fi
if [[ $platform == all || $platform == simulator ]]; then
    if [[ $sign == 0 ]]; then
        build_target FuyaoKeyboard "iOS Simulator" Simulator -iphonesimulator simulator
    fi
fi
if [[ $platform == all || $platform == macos ]]; then
    products="$output/$mac_dir/Build/Products/$config"
    build_target FuyaoInputMethod macOS "$mac_dir" "" macos
    if [[ $sign == local ]]; then
        # Bind the settings app to its exact ad-hoc companion before signing.
        hash=$(codesign -dv --verbose=4 "$products/FuyaoInputMethod.app" 2>&1 | sed -n 's/^CDHash=//p')
        [[ $hash =~ ^[0-9a-f]{40}$ ]] || exit 1
        # An ad-hoc app has no Team ID for hardened runtime library validation.
        # Load custom templates from the app catalog. Omit the baker's Swift references
        # and let the linker discard the now-unused dynamic framework.
        common+=("FUYAO_LOCAL_IME_CDHASH=$hash"
            'SWIFT_ACTIVE_COMPILATION_CONDITIONS=$(inherited) FUYAO_LOCAL_MAC'
            'EXCLUDED_SOURCE_FILE_NAMES=$(inherited) SFGiantBackports.swift'
            'OTHER_LDFLAGS=$(inherited) -Wl,-dead_strip_dylibs')
    fi
    build_target FuyaoKeyboardMac macOS "$mac_dir" "" macos
    package="FuyaoKeyboard-$MARKETING_VERSION-$FUYAO_BUILD_PHASE-$FUYAO_BUILD_TRAIN"
    if [[ $sign == 1 ]]; then
        dest="$output/$FUYAO_BUILD_PHASE/macos/$CURRENT_PROJECT_VERSION"
        bash scripts/package-macos.sh \
            "$dest/FuyaoKeyboardMac.xcarchive/Products/Applications/$app_name.app" \
            "$dest/FuyaoInputMethod.xcarchive/Products/Library/Input Methods/FuyaoInputMethod.app" \
            "$dest/$package.pkg"
    else
        # Only non-distribution builds may replace their previous local copy.
        dest="$output/$check/$FUYAO_BUILD_PHASE/macos"
        stage=$(mktemp -d "$dest/.verification.XXXXXX")
        trap 'rm -rf "$stage"' EXIT
        if [[ $sign == local ]]; then package="$package-local"; fi
        preview="$package-unsigned.pkg"
        bash scripts/package-macos.sh "--$check" "$products/$app_name.app" \
            "$products/FuyaoInputMethod.app" "$stage/$preview" > "$stage/assembly.log" || {
            cat "$stage/assembly.log" >&2
            exit 1
        }
        [[ ! -L "$dest/$preview" && ! -d "$dest/$preview" ]] || exit 1
        mv -f "$stage/$preview" "$dest/$preview"
        if [[ $sign == local ]]; then
            echo "For local testing only. Both apps are ad-hoc signed. The installer is unsigned."
        else
            echo "Unsigned structural check only; not for installation or distribution."
        fi
        shasum -a 256 "$dest/$preview"
    fi
fi
