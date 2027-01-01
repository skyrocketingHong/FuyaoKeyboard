#!/bin/bash
# Source from test.sh and build.sh. Honor an explicit Xcode selection.
set -euo pipefail
expected_xcode=$'Xcode 27.2\nBuild version 27B52'
if [[ -z "${DEVELOPER_DIR:-}" ]]; then
    DEVELOPER_DIR=$(xcode-select -p)
    export DEVELOPER_DIR
    # Hosted images can change the default Xcode or rename the versioned app.
    if [[ ${GITHUB_ACTIONS:-} == true && $(xcodebuild -version) != "$expected_xcode" ]]; then
        for candidate in /Applications/Xcode*.app/Contents/Developer; do
            if [[ -d $candidate && $(DEVELOPER_DIR="$candidate" xcodebuild -version) == "$expected_xcode" ]]; then
                DEVELOPER_DIR=$candidate
                break
            fi
        done
    fi
fi
if [[ $(uname -m) != arm64 || $(xcodebuild -version) != "$expected_xcode" ]]; then
    echo "Select Xcode 27.2 (27B52) on Apple Silicon with DEVELOPER_DIR." >&2
    exit 1
fi
for sdk in iphoneos iphonesimulator macosx; do
    if [[ $(xcrun --sdk "$sdk" --show-sdk-version) != 27.2 ]]; then
        echo "Expected $sdk SDK 27.2" >&2
        exit 1
    fi
done
