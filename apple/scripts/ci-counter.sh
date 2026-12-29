#!/bin/bash
# Called exclusively under the cross-channel apple-signing concurrency group.
set -euo pipefail
cd "$(dirname "$0")/../.."
[[ $GITHUB_ACTIONS == true && $RUNNER_ENVIRONMENT == github-hosted ]] || exit 1
[[ $GITHUB_EVENT_NAME == push || $GITHUB_EVENT_NAME == workflow_dispatch ]] || exit 1
[[ $GITHUB_RUN_ID =~ ^[1-9][0-9]*$ && $GITHUB_SHA =~ ^[a-f0-9]{40}$ ]] || exit 1
[[ $FUYAO_BUILD_PHASE == beta || $FUYAO_BUILD_PHASE == release ]] || exit 1
[[ ! -e apple/.build-counter && ! -L apple/.build-counter ]] || exit 1
endpoint="repos/$GITHUB_REPOSITORY/actions/variables/APPLE_BUILD_COUNTER"
current=$(gh api "$endpoint" --jq .value)
# Require explicit initialization. A missing or damaged variable cannot reset a live sequence.
operation=--reserve
if [[ $current != "0 - 0" ]]; then
    pattern='^([1-9][0-9]* [1-9][0-9]*[A-Z]+[1-9][0-9]* [1-9][0-9]*)( ([1-9][0-9]*) ([a-f0-9]{40}) (beta|release))?$'
    [[ $current =~ $pattern ]] || { echo "Invalid APPLE_BUILD_COUNTER" >&2; exit 1; }
    previous="${BASH_REMATCH[1]}"
    run="${BASH_REMATCH[3]:-}"
    sha="${BASH_REMATCH[4]:-}"
    phase="${BASH_REMATCH[5]:-}"
    if [[ $run == "$GITHUB_RUN_ID" ]]; then
        [[ $sha == "$GITHUB_SHA" && $phase == "$FUYAO_BUILD_PHASE" ]] || exit 1
        operation=--reuse
    elif [[ $GITHUB_RUN_ATTEMPT != 1 ]]; then
        echo "Cannot replay a superseded reservation. Start a new signed run." >&2
        exit 1
    fi
    printf '%s\n' "$previous" > apple/.build-counter
fi
config="$PWD/build/apple/ci-version.xcconfig"
env -u GH_TOKEN python3 apple/scripts/reserve-build-number.py --phase "$FUYAO_BUILD_PHASE" "$operation" --config "$config"
next="$(cat apple/.build-counter) $GITHUB_RUN_ID $GITHUB_SHA $FUYAO_BUILD_PHASE"
if [[ $operation == --reserve ]]; then
    [[ $(gh api "$endpoint" --jq .value) == "$current" ]] || exit 1
    gh api --silent --method PATCH "$endpoint" -f name=APPLE_BUILD_COUNTER -f value="$next"
fi
[[ $(gh api "$endpoint" --jq .value) == "$next" ]] || exit 1
echo "FUYAO_RESERVED_CONFIG=$config" >> "$GITHUB_ENV"
