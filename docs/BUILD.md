<p align="center">
  English | <a href="BUILD_ZH.md">简体中文</a>
</p>

# Build & Release Guide

[Back to README](../README.md) | [User Guide](GUIDE.md) | [Changelog](../CHANGELOG.md)

This guide covers building FuyaoKeyboard from source, staging optional Qualcomm QNN NPU components, running tests, and publishing tag-verified releases.

## Build environment

- **Android SDK**: Compile SDK `37.2`, Target/Min SDK `37` (Android 17), Build Tools `37.0.0`
- **Native toolchain**: NDK `28.2.13676358`, CMake `3.31.6`
- **Gradle**: Gradle `9.9.3` (provided via `./gradlew`)
- **Python**: Python 3.11+ (needed for Qualcomm QNN staging and the release draft script)

Prebuilt `librime` and third-party static libraries are checked into `app/src/main/cpp/prebuilt/`, so no Git submodules are needed.

The text inference library reuses the packaged ONNX Runtime. CMake compiles the [Vulkan compute shader](../app/src/main/cpp/text/projection.comp) with `glslc` from the pinned NDK’s `shader-tools`. Check the NDK version and installation if the compiler is missing. The isolated process loads the text model. A separate non-exported driver worker receives only bounded matrix operations for Vulkan, QNN HTP or NNAPI, independently of speech models. NNAPI has been deprecated since Android 15 and dedicated drivers may be absent. A successful build only confirms compilation. Check the actual device under **Input model**.

## FuyaoUI and ALWave

The app uses `liquidglass` for its UI and `alwave` for the spectrum, both under `ing.fuyaoskyrocket.ui`. FuyaoUI includes a pinned AppleLikeWavesKotlin snapshot. The keyboard owns recording, recognition and spectrum preferences. Do not also include a local `:alwave` project. Building the library requires Android SDK platform 37.0 alongside 37.2.

Place FuyaoUI 27.0.0 next to this checkout. Publish its local Maven artifacts before the first build and after library changes. If the artifacts already exist, skip the first command and pass `-PfuyaoRepository=<repository URI>` to the app build.

```sh
(cd ../FuyaoUI && ./gradlew :core:publishReleasePublicationToStagingRepository :ui:publishReleasePublicationToStagingRepository :liquidglass:publishReleasePublicationToStagingRepository :alwave:publishReleasePublicationToStagingRepository)
./gradlew :app:assembleFuyaoLiteRelease
```

## Build variants and commands

The app combines `identity` and `voiceDelivery`. The Gradle build types `release`, `releaseUnsigned`, `debug` and `debugUnsigned` produce release, unsigned release, Beta and unsigned Beta packages respectively. The table lists release IDs.

| Variant | Identity / Package Name | Voice Delivery | Fresh Checkout |
| --- | --- | --- | --- |
| `fuyaoLite` | Standard (`ing.fuyaoskyrocket.keyboard`) | Lite (CPU built-in; downloads chip NPU model when QNN runtime is packaged) | Enabled |
| `fuyaoUniversal` | Standard (`ing.fuyaoskyrocket.keyboard`) | Universal (bundles generic Qualcomm `libmodel.so`) | Requires QNN pack |
| `miuiLite` | HyperOS (`com.baidu.input_mi`) | Lite | Enabled |
| `miuiUniversal` | HyperOS (`com.baidu.input_mi`) | Universal | Requires QNN pack |

Build all currently enabled Release APKs:

```sh
./gradlew :app:assembleFuyaoRelease :app:assembleMiuiRelease
```

Build a single variant:

```sh
./gradlew :app:assembleFuyaoLiteRelease
./gradlew :app:assembleMiuiLiteRelease
```

Release outputs are written to `app/build/outputs/apk/<variant>/release/`.

> [!NOTE]
> The HyperOS identity uses `com.baidu.input_mi` (Baidu Input Method for Xiaomi). Use the Standard identity (`fuyaoLite` / `fuyaoUniversal`) if a preinstalled keyboard already owns that package name on your device.

## Signing configuration

Copy [`signing.properties.example`](../signing.properties.example) to `signing.properties` (ignored by Git) and fill in your keystore path, alias, and passwords. When `signing.properties` is absent, local Release builds fall back to the development certificate. Never commit real signing credentials.

## Building with Qualcomm QNN acceleration

A clean checkout builds Lite APKs with CPU speech support out of the box. To include Qualcomm QNN HTP (NPU) support or enable Universal variants, stage the verified QAIRT runtime and generic model into the git-ignored `app/voice-pack/` directory.

### Automated staging

Both Lite and Universal arm64 builds with Qualcomm components require `libQnnHtpPrepare.so` to compile text projections on the phone. Only Universal includes the speech library `libmodel.so`. Build headers are [verified by SHA-256](../voice-native/qnn-headers.sha256) and never packaged. To upgrade a legacy staging folder, set `QNN_SDK_ROOT` as described below and run `python3 voice-native/stage-qnn.py --text-only`. It verifies the existing runtime and adds the missing build components. If verification fails, keep the original folder and check the SDK version. Lite still supports Vulkan, NNAPI and CPU without these optional components.

From a clean checkout without `app/voice-pack/`:

```sh
bash voice-native/fetch-qnn.sh
```

The script downloads QAIRT and the generic model, checks every SHA-256 against [`voice-native/qnn.sha256`](../voice-native/qnn.sha256), stages them into `app/voice-pack/`, and removes temporary downloads. It stops if `app/voice-pack/` already exists.

### Manual staging

If you already have the components locally:

1. Obtain [QAIRT 2.40.0.251030](https://k2-fsa.github.io/sherpa/onnx/qnn/download-qnn.html) under Qualcomm's AI Stack License and set `QNN_SDK_ROOT` to the SDK version directory.
2. For Universal builds, extract the [official generic Android model](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models-qnn/sherpa-onnx-qnn-10-seconds-sense-voice-zh-en-ja-ko-yue-2024-07-17-int8-android-aarch64.tar.bz2) and set `SENSEVOICE_DIR` to the extracted directory.
3. Run the staging script with Python 3.11+ and assemble:

```sh
# Lite with QNN runtime only (no generic model download required):
python3 voice-native/stage-qnn.py

# Both Lite and Universal:
python3 voice-native/stage-qnn.py "$SENSEVOICE_DIR/libmodel.so"
./gradlew :app:assembleFuyaoRelease :app:assembleMiuiRelease
```

`stage-qnn.py` validates every file's SHA-256 against [`voice-native/qnn.sha256`](../voice-native/qnn.sha256) before writing `app/voice-pack/`. Move `app/voice-pack/` aside before switching versions or returning to CPU-only builds. Do not redistribute the Qualcomm SDK separately.

### Native speech libraries

`voice-native/rebuild.sh` verifies pinned archives for sherpa-onnx and ONNX Runtime. Use NDK 28.2.13676358, CMake and Ninja. Set `ANDROID_NDK` to your NDK directory. The script replaces the JNI bridge and ONNX Runtime in `app/src/main/jniLibs/<ABI>/` for all four ABIs by default. To rebuild a subset, run a command such as `bash voice-native/rebuild.sh x86_64`. Only arm64 needs `QNN_SDK_ROOT`. All other architectures use CPU recognition.

## Testing and verification

- **Shared JVM unit tests** (runs against `fuyaoLiteRelease`):

  ```sh
  ./gradlew :app:testFuyaoReleaseUnitTest
  ```

The isolated process handles token lookup and output reduction. Vulkan records all layers in one submission. HTP compiles four lengths of the complete Transformer graph on the device. Its INT8 dense layers use per-channel weights, calibrated activations and INT32 bias. A causal mask isolates candidates sharing a prefix. The host check below needs JAVA_HOME and no models or device. Replace darwin with linux on Linux. A successful run reports 96 branch layouts.

```sh
(
  set -e
  work=$(mktemp -d)
  trap 'rm -f "$work/decoder-test"; rmdir "$work"' EXIT
  clang++ -std=c++17 -O1 -fsanitize=address,undefined -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/darwin" -Iapp/src/main/cpp/text app/src/test/cpp/decoder_test.cpp -o "$work/decoder-test"
  "$work/decoder-test"
)
```

- **HyperOS Lite release build verification**:

  ```sh
  ./gradlew :app:assembleMiuiLiteRelease
  ```

- **Patch and whitespace check**:

  ```sh
  git diff --check
  ```

## Packaging and GitHub Releases

Keep the full product version in `Versions.kt`. Stable display names omit trailing zero fields, so `27.0.0` appears as `27`. The product version stays fixed during development. The shared APK plugin reserves one build per Gradle invocation across identities, model deliveries and ABIs using the [release baseline](../build-baseline.properties) and the local `.build-counter`. Keep the cumulative counter. The migration baseline comes from an existing APK. After each confirmed release, record its product version, release build number, cumulative counter and release version code in the baseline.

Beta inserts a `9` marker between the train and sequence, uses the `.beta` package suffix and appears as **Fuyao Keyboard Beta**. An unchanged product version uses the next serial for local release builds. A patch drops the marker. A minor release advances the train letter and uses the number of development builds in this cycle. The last five digits of the version code contain the zero-padded numeric suffix including the Beta marker. For instance, after `1A123`, the third development build is `1A9125`, the corresponding patch is `1A125` and the alternative minor release is `1B3`. Compare version codes within each package ID and identify Beta by its channel. The former Debug app and Beta have different package IDs and separate data.

Use `output-metadata.json` to select files. Each variant has four ABI splits and one universal APK. Only APKs containing arm64 carry QNN libraries. Stage the verified voice package before release and run `./gradlew :app:assembleRelease :app:assembleDebug` on one commit. Two identities, two model flavors, two signed build types and five ABI choices yield 40 files. Beta uses the same app source as release. Both Beta variants keep Android and native debugging, the BETA ribbon and crash reports. Both release variants disable debugging and exclude the diagnostics library. Unsigned builds add `.unsigned` and stay out of GitHub Releases.

Follow FuyaoUI’s `docs/Integration.md` to configure both signing identities. Set local `RELEASE_CERT_SHA256` and `DEBUG_CERT_SHA256` to their distinct certificate fingerprints. Run `python3 tools/release.py check` locally. With release authorization, update the bilingual changelogs and run `python3 tools/release.py draft` to upload a signed draft and verify its digests. Only a matching `vY.M.P` tag on the same commit triggers publication. The workflow verifies the version, commit, signatures, native components and draft hashes. Manual runs produce workflow artifacts only.
