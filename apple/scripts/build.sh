#!/bin/bash
# Compilation is unsigned unless explicitly requested. Never launches or installs a product.
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/toolchain.sh
platform=${1:-all}
export FUYAO_BUILD_PHASE=${FUYAO_BUILD_PHASE:-beta}
sign=${FUYAO_SIGN:-0}
case "$platform" in all|ios|simulator|macos) ;; *) echo "Choose all, ios, simulator or macos" >&2; exit 2 ;; esac
case "$FUYAO_BUILD_PHASE" in
    beta) config=Debug ;;
    release) config=Release ;;
    *) echo "Choose beta or release" >&2; exit 2 ;;
esac
if [[ $sign != 0 && $sign != 1 ]] || [[ $sign == 1 && $platform == simulator ]]; then
    echo "Invalid signing mode" >&2
    exit 2
fi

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
build_target() {
    local target=$1 os=$2 dir=$3 sdk=$4 name=$5 app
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
        app="$archive/Products/Applications/$target.app"
        if [[ $target == FuyaoInputMethod ]]; then app="$archive/Products/Library/Input Methods/$target.app"; fi
        bash scripts/verify-artifacts.sh "$app" | tee "$dest/$target.jsonl"
        printf '%s\n' "$revision" >"$dest/commit.txt"
    else
        xcodebuild -quiet "${flags[@]}" CODE_SIGNING_ALLOWED=NO build
        app="$output/$dir/Build/Products/$config$sdk/$target.app"
        mkdir -p "$output/unsigned/$FUYAO_BUILD_PHASE/$name"
        bash scripts/verify-artifacts.sh --unsigned "$app" | tee "$output/unsigned/$FUYAO_BUILD_PHASE/$name/$target.jsonl"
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
    build_target FuyaoKeyboardMac macOS Mac "" macos
    build_target FuyaoInputMethod macOS Mac "" macos
    package="FuyaoKeyboard-$MARKETING_VERSION-$FUYAO_BUILD_PHASE-$FUYAO_BUILD_TRAIN"
    if [[ $sign == 1 ]]; then
        dest="$output/$FUYAO_BUILD_PHASE/macos/$CURRENT_PROJECT_VERSION"
        bash scripts/package-macos.sh \
            "$dest/FuyaoKeyboardMac.xcarchive/Products/Applications/FuyaoKeyboardMac.app" \
            "$dest/FuyaoInputMethod.xcarchive/Products/Library/Input Methods/FuyaoInputMethod.app" \
            "$dest/$package.pkg"
    else
        # Replace only the disposable verification copy, never signed packages.
        dest="$output/unsigned/$FUYAO_BUILD_PHASE/macos"
        products="$output/Mac/Build/Products/$config"
        stage=$(mktemp -d "$dest/.verification.XXXXXX")
        trap 'rm -rf "$stage"' EXIT
        preview="$package-unsigned.pkg"
        bash scripts/package-macos.sh --unsigned "$products/FuyaoKeyboardMac.app" \
            "$products/FuyaoInputMethod.app" "$stage/$preview" > "$stage/assembly.log" || {
            cat "$stage/assembly.log" >&2
            exit 1
        }
        [[ ! -L "$dest/$preview" && ! -d "$dest/$preview" ]] || exit 1
        mv -f "$stage/$preview" "$dest/$preview"
        echo "Unsigned structural check only; not for installation or distribution."
        shasum -a 256 "$dest/$preview"
    fi
fi
