#!/bin/bash
# GitHub hosted image toolchain and signing eligibility. Never select a different SDK silently.
set -euo pipefail
cd "$(dirname "$0")/../.."
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]] || exit 1
[[ $(git rev-parse HEAD) == "$GITHUB_SHA" ]] || exit 1
source apple/scripts/toolchain.sh
echo "DEVELOPER_DIR=$DEVELOPER_DIR" >> "$GITHUB_ENV"

# Preapprove just the reviewed build tool on the disposable runner. Xcode still
# validates plug-ins and SwiftPM verifies the binary checksums in the pinned package.
python3 - <<'PY'
import json
import sys
from pathlib import Path

if sys.version_info < (3, 11):
    raise SystemExit("Apple CI requires Python 3.11 or later")
resolved = Path("apple/FuyaoKeyboard.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved")
plugin = {"packageIdentity": "sf-giant", "targetName": "SFGiantBaker",
          "fingerprint": "5458a089cb226a7f354038c03a402c1196d8171c"}
pins = [p for p in json.loads(resolved.read_bytes())["pins"] if p["identity"] == plugin["packageIdentity"]]
if (len(pins) != 1 or pins[0]["location"] != "https://github.com/edwardsanchez/sf-giant.git"
        or pins[0]["state"]["revision"] != plugin["fingerprint"]):
    raise SystemExit("Review the new SF Giant package and SFGiantBaker before updating CI trust")
trust = Path.home() / "Library/org.swift.swiftpm/security/plugins.json"
trust.parent.mkdir(parents=True, exist_ok=True)
if trust.exists():
    if json.loads(trust.read_bytes()) != [plugin]:
        raise SystemExit("Unexpected SwiftPM plug-in trust on the hosted runner")
else:
    with trust.open("x") as stream:
        json.dump([plugin], stream)
PY

phase=${FUYAO_BUILD_PHASE:?}
platform=${PLATFORM:?}
case $platform in
    all|ios|macos) ;;
    simulator) [[ $phase == verify ]] || exit 1 ;;
    *) exit 1 ;;
esac
if [[ $phase == verify ]]; then exit 0; fi

# Recheck inside the protected job, even if a different workflow calls this one.
[[ $GITHUB_EVENT_NAME == push || $GITHUB_EVENT_NAME == workflow_dispatch ]] || exit 1
if [[ $GITHUB_REF_TYPE == tag ]]; then
    [[ $(git rev-parse "$GITHUB_REF^{commit}") == "$GITHUB_SHA" ]] || exit 1
    if [[ $phase == release ]]; then
        git merge-base --is-ancestor "$GITHUB_SHA" origin/main
        python3 apple/scripts/reserve-build-number.py --phase release --tag "$GITHUB_REF_NAME"
    else
        [[ $phase == beta ]] || exit 1
        python3 - "$GITHUB_REF_NAME" <<'CHECK'
import re, sys
match = re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+-(beta[0-9A-Za-z-]*(?:\.[0-9A-Za-z-]+)*)", sys.argv[1])
if not match or any(part.isdigit() and len(part) > 1 and part.startswith("0") for part in match[1].split(".")):
    raise SystemExit("Invalid beta tag")
CHECK
        python3 apple/scripts/reserve-build-number.py --phase beta --tag "${GITHUB_REF_NAME%%-beta*}"
    fi
else
    [[ $phase == beta && $GITHUB_REF_TYPE == branch ]] || exit 1
    case "$GITHUB_REF_NAME" in
        main|beta|beta/*) ;;
        *) exit 1 ;;
    esac
fi
