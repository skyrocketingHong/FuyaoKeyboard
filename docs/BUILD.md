<p align="center">
  English | <a href="BUILD_ZH.md">简体中文</a>
</p>

# Build & Release Guide

[Back to README](../README.md) | [User Guide](GUIDE.md) | [Changelog](../CHANGELOG.md)

This guide covers building FuyaoKeyboard from source, staging optional Qualcomm QNN NPU components, running tests, and publishing tag-verified releases.

Run `cd android` from the repository root. Commands and project paths below are relative to this Gradle project directory. Open `android/` in Android Studio. When updating an existing checkout, move any local `local.properties`, `signing.properties`, `.build-counter`, and staged `app/voice-pack/` to their corresponding locations under `android/` to preserve the build counter and signing configuration.

## Build environment

- **Android SDK**: Compile SDK `37.2`, Target/Min SDK `37` (Android 17), Build Tools `37.0.0`
- **Native toolchain**: NDK `28.2.13676358`, CMake `3.31.6`
- **Gradle**: Gradle `9.9.3` (provided via `./gradlew`)
- **Python**: Python 3.11+ (needed for Qualcomm QNN staging and the release draft script)

Prebuilt `librime` and third-party static libraries are checked into `app/src/main/cpp/prebuilt/`, so no Git submodules are needed.

The text inference library reuses the packaged ONNX Runtime. CMake compiles the [Vulkan compute shader](../android/app/src/main/cpp/text/projection.comp) with `glslc` from the pinned NDK’s `shader-tools`. Check the NDK version and installation if the compiler is missing. The isolated process loads the text model. A separate non-exported driver worker receives only bounded matrix operations for Vulkan, QNN HTP or NNAPI, independently of speech models. NNAPI has been deprecated since Android 15 and dedicated drivers may be absent. A successful build only confirms compilation. Check the actual device under **Input model**.

## Shared conversion rules

Android and Apple use Lua rules compiled into the app. After editing `overlay/lua/fuyao_conversion.lua` and `tests/conversion_cases.tsv` in a sibling FuyaoRime checkout, run `python3 shared/sync-conversion.py ../FuyaoRime` from the keyboard repository root. Add `--check` for a read-only comparison. Commit the generated `shared/ConversionRules.inc` and `shared/ConversionCases.tsv` so a standalone build needs no external checkout.

## FuyaoUI and ALWave

The app uses `liquidglass` for its UI and `alwave` for the spectrum, both under `ing.fuyaoskyrocket.ui`. FuyaoUI includes a pinned AppleLikeWavesKotlin snapshot. The keyboard owns recording, recognition and spectrum preferences. Do not also include a local `:alwave` project. Building the library requires Android SDK platform 37.0 alongside 37.2.

Place FuyaoUI 27.2.1 next to this checkout and use the commit pinned by `ref` in the FuyaoUI checkout step of the [Android workflow](../.github/workflows/ci.yml). Publish local Maven artifacts before the first build and after library changes. Skip the publishing step if the artifacts already exist. To use a custom location, pass `-PfuyaoRepository=<repository URI>` to the app build.

```sh
(cd ../../FuyaoUI && ./gradlew :core:publishReleasePublicationToStagingRepository :ui:publishReleasePublicationToStagingRepository :liquidglass:publishReleasePublicationToStagingRepository :alwave:publishReleasePublicationToStagingRepository)
./gradlew :app:assembleFuyaoLiteDebug :app:assembleFuyaoLiteRelease
```

## Build variants and commands

For local Beta testing, build signed Beta (Gradle debug) and Release APKs for the same flavor in one Gradle invocation. Verify each signature separately. Local testing keeps the product version unchanged and does not publish a release. Pushes to `main`, `beta`, `beta/**` or `vY.M.P-beta…` tags build only signed, debuggable Beta APKs as Actions artifacts. Only stable `vY.M.P` tags enter the release workflow. The `identity` and `voiceDelivery` dimensions determine the production variants below.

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

Build both test channels for Standard Lite and HyperOS Lite together

```sh
./gradlew :app:assembleFuyaoLiteDebug :app:assembleFuyaoLiteRelease \
  :app:assembleMiuiLiteDebug :app:assembleMiuiLiteRelease
```

Check the Beta and Release `output-metadata.json` files under `app/build/outputs/apk/<variant>/debug/` and `release/`, respectively.

> [!NOTE]
> The HyperOS identity uses `com.baidu.input_mi` (Baidu Input Method for Xiaomi). Use the Standard identity (`fuyaoLite` / `fuyaoUniversal`) if a preinstalled keyboard already owns that package name on your device.

## Signing configuration

Copy [`signing.properties.example`](../android/signing.properties.example) to `signing.properties` (ignored by Git) and fill in your keystore path, alias, and passwords. When `signing.properties` is absent, local Release builds fall back to the development certificate. Never commit real signing credentials.

## Building with Qualcomm QNN acceleration

A clean checkout builds Lite APKs with CPU speech support out of the box. To include Qualcomm QNN HTP (NPU) support or enable Universal variants, stage the verified QAIRT runtime and generic model into the git-ignored `app/voice-pack/` directory.

### Automated staging

Both Lite and Universal arm64 builds with Qualcomm components require `libQnnHtpPrepare.so` to compile text projections on the phone. Only Universal includes the speech library `libmodel.so`. Build headers are [verified by SHA-256](../android/voice-native/qnn-headers.sha256) and never packaged. To upgrade a legacy staging folder, set `QNN_SDK_ROOT` as described below and run `python3 voice-native/stage-qnn.py --text-only`. It verifies the existing runtime and adds the missing build components. If verification fails, keep the original folder and check the SDK version. Lite still supports Vulkan, NNAPI and CPU without these optional components.

From a clean checkout without `app/voice-pack/`:

```sh
bash voice-native/fetch-qnn.sh
```

The script downloads QAIRT and the generic model, checks every SHA-256 against [`voice-native/qnn.sha256`](../android/voice-native/qnn.sha256), stages them into `app/voice-pack/`, and removes temporary downloads. It stops if `app/voice-pack/` already exists.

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

`stage-qnn.py` validates every file's SHA-256 against [`voice-native/qnn.sha256`](../android/voice-native/qnn.sha256) before writing `app/voice-pack/`. Move `app/voice-pack/` aside before switching versions or returning to CPU-only builds. Do not redistribute the Qualcomm SDK separately.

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

To compare native Pinyin and Rime candidates, follow the [host replay guide](../android/tools/REPLAY.md) with a trusted full FuyaoRime ZIP and its SHA-256. The native run builds an index with the Android dictionary reader and needs no installed dictionary. Optionally run Rime with Wanxiang off or on and rerank native candidates with a local model.

From the FuyaoKeyboardLM root, compare raw tokens with the displayed candidates using the command below. Each independent synthetic JSONL row contains a scenario kind, context, a single target character and an empty pinyin string. Use a fresh output path. The report separates leading punctuation from punctuation-only results. Timings include JVM to Python communication.

```sh
python ../Keyboard/android/tools/host_replay.py --compile --boundary --fuyao data/panel.jsonl --dictionary data/rime/source --model artifacts/export/keyboard.zip --output artifacts/boundary.json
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

Keep the full product version in [`Versions.kt`](../android/build-logic/convention/src/main/kotlin/Versions.kt). Stable display names omit trailing zero fields, so `27.0.0` appears as `27`. The product version stays fixed during development. The shared APK plugin reserves one build per Gradle invocation across identities, model deliveries and ABIs using the [release baseline](../android/build-baseline.properties) and the local `.build-counter`. Keep the cumulative counter. The migration baseline comes from an existing APK. After each confirmed release, record its product version, release build number, cumulative counter and release version code in the baseline.

Beta inserts a `9` marker between the train and sequence, uses the `.beta` package suffix and appears as **Fuyao Keyboard Beta**. An unchanged product version uses the next serial for local release builds. Production letters follow the target minor from A at 0 to Z at 25 and AA at 26. A patch preserves the serial when correcting an old letter. A minor release uses the number of development builds in this cycle. Beta retains the previous production train during the transition. The last five digits of the version code contain the zero-padded numeric suffix including the Beta marker. For instance, after `1A123`, the third development build is `1A9125`, the corresponding patch is `1A125` and the alternative minor release is `1B3`. Compare version codes within each package ID and identify Beta by its channel. The former Debug app and Beta have different package IDs and separate data.

From the repository root, run `python3 ../FuyaoUI/tools/android_ci.py baseline FuyaoKeyboard . --tag vY.M.P` with the target tag. The authenticated GitHub CLI verifies the previous production release against its tagged source, attachments and checksums. A mismatch stops publication. After the new release is published, replace the tag argument with `--write`, review and commit the four baseline fields, and keep the local counter.

Verify the APK signature and upgrade code against the previous build of each channel. Beta keeps Android and native debugging, the BETA ribbon and error reporting. Release disables debugging and excludes diagnostics.

The [Android workflow](../.github/workflows/ci.yml) passes the `android/` directory to FuyaoUI’s `tools/android_ci.py` to build, sign, and verify APKs. [`tools/release.py`](../android/tools/release.py) validates tags and publishes drafts.

Configure signing as described in FuyaoUI’s `docs/Integration.md`. A stable tag builds 40 signed APKs from one commit across two identities, two model flavors, two channels and five ABI choices. Validation covers versions, timestamps, source commits, package IDs, certificates, native libraries and SHA256SUMS. The workflow verifies an existing draft or creates one from verified signed packages. It downloads and checks the draft assets and tag again before publication. Manual runs produce workflow artifacts only.
