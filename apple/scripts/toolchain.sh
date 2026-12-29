#!/bin/bash
# Source from test.sh and build.sh. Honor an explicit Xcode selection.
set -euo pipefail
if [[ -z "${DEVELOPER_DIR:-}" ]]; then
    DEVELOPER_DIR=$(xcode-select -p)
    export DEVELOPER_DIR
fi
if [[ $(uname -m) != arm64 || $(xcodebuild -version) != $'Xcode 27.2\nBuild version 27B52' ]]; then
    echo "Select Xcode 27.2 (27B52) on Apple Silicon with DEVELOPER_DIR." >&2
    exit 1
fi
for sdk in iphoneos iphonesimulator macosx; do
    if [[ $(xcrun --sdk "$sdk" --show-sdk-version) != 27.2 ]]; then
        echo "Expected $sdk SDK 27.2" >&2
        exit 1
    fi
done
