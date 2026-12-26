#!/usr/bin/env bash
# Fetch only for full builds. The QAIRT license permits distribution inside the app.
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ -e app/voice-pack ]]; then
  echo 'Move app/voice-pack aside before staging a new pack.' >&2
  exit 1
fi
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
version=2.40.0.251030
model=sherpa-onnx-qnn-10-seconds-sense-voice-zh-en-ja-ko-yue-2024-07-17-int8-android-aarch64
curl -fsSL --retry 3 -o "$work/model.tar.bz2" \
  "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models-qnn/$model.tar.bz2"
echo "40f45f277140affc020ad53a3511bbb5d4ef75ddf57da921c48462e703167191  $work/model.tar.bz2" | shasum -a 256 -c -
tar -xOjf "$work/model.tar.bz2" "$model/libmodel.so" > "$work/libmodel.so"

curl -fsSL --retry 3 -o "$work/sdk.zip" \
  "https://softwarecenter.qualcomm.com/api/download/software/sdks/Qualcomm_AI_Runtime_Community/All/$version/v$version.zip"
files=()
while read -r _ path; do
  if [[ "$path" != libmodel.so ]]; then
    files+=("qairt/$version/$path")
  fi
done < <(cat voice-native/qnn.sha256 voice-native/qnn-headers.sha256)
unzip -q "$work/sdk.zip" "${files[@]}" -d "$work"
QNN_SDK_ROOT="$work/qairt/$version" python3 voice-native/stage-qnn.py "$work/libmodel.so"
