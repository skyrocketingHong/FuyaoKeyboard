#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/toolchain.sh
python3 ../shared/generate-keyboard-catalog.py --check
python3 scripts/test-version.py
python3 scripts/reserve-build-number.py --config ../build/apple/Version.xcconfig
bash scripts/build-native.sh
swift test --force-resolved-versions --xunit-output "$PWD/../build/apple/tests.xml"
