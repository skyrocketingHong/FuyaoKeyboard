#!/usr/bin/env bash
# Rebuild only the narrow sherpa bridge and ONNX Runtime pair.
set -euo pipefail
: "${ANDROID_NDK:?Use NDK 28.2.13676358}"
# ARM64 retains Qualcomm acceleration. Other Android ABIs use the same CPU backend.
if (( $# == 0 )); then set -- arm64-v8a armeabi-v7a x86 x86_64; fi
for abi in "$@"; do
  case "$abi" in
    arm64-v8a) : "${QNN_SDK_ROOT:?Use QAIRT 2.40.0.251030}" ;;
    armeabi-v7a|x86|x86_64) ;;
    *) echo "Unsupported Android ABI" >&2; exit 2 ;;
  esac
done
root=$(cd "$(dirname "$0")/.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cd "$work"
curl -fLsS https://codeload.github.com/k2-fsa/sherpa-onnx/tar.gz/refs/tags/v2.0.3 -o sherpa.tgz
curl -fLsS https://github.com/csukuangfj/onnxruntime-libs/releases/download/v1.28.2/onnxruntime-android-1.28.2.zip -o ort.zip
shasum -a 256 -c <<'HASH'
40e2ded061e16eda9750a49d1dee78ba308d5c37fc544108d8a660611d3b4c8d  sherpa.tgz
01518867f78241138b6aa25925802e843a4fa9085af8d303d49e35bbb52aff4d  ort.zip
HASH
mkdir sherpa
tar xf sherpa.tgz --strip-components 1 -C sherpa
unzip -q ort.zip -d ort
python3 "$root/voice-native/configure.py" sherpa
for abi in "$@"; do
  qnn=OFF
  if [[ "$abi" == arm64-v8a ]]; then qnn=ON; fi
  export SHERPA_ONNXRUNTIME_LIB_DIR="$PWD/ort/jni/$abi"
  export SHERPA_ONNXRUNTIME_INCLUDE_DIR="$PWD/ort/headers"
  cmake -S sherpa -B "native-$abi" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_PLATFORM=android-30 -DANDROID_ABI="$abi" -DANDROID_STL=c++_shared \
    -DCMAKE_BUILD_TYPE=Release -DSHERPA_ONNX_ENABLE_QNN="$qnn" -DBUILD_SHARED_LIBS=ON \
    -DSHERPA_ONNX_ENABLE_TTS=OFF -DSHERPA_ONNX_ENABLE_SPEAKER_DIARIZATION=OFF \
    -DSHERPA_ONNX_ENABLE_PORTAUDIO=OFF -DSHERPA_ONNX_ENABLE_TESTS=OFF -DSHERPA_ONNX_ENABLE_CHECK=OFF \
    -DSHERPA_ONNX_ENABLE_JNI=ON -DSHERPA_ONNX_ENABLE_C_API=OFF -DSHERPA_ONNX_ENABLE_BINARY=OFF \
    -DSHERPA_ONNX_ENABLE_WEBSOCKET=OFF -DSHERPA_ONNX_LINK_LIBSTDCPP_STATICALLY=OFF
  cmake --build "native-$abi" --target sherpa-onnx-jni
  dst="$root/app/src/main/jniLibs/$abi"
  mkdir -p "$dst"
  "$ANDROID_NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip -o "$dst/libsherpa-onnx-jni.so" "native-$abi/lib/libsherpa-onnx-jni.so"
  cp "$SHERPA_ONNXRUNTIME_LIB_DIR/libonnxruntime.so" "$dst/"
done
