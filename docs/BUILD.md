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

## FuyaoUI and ALWave

The app uses `liquidglass` for its UI and `alwave` for the spectrum, both under `ing.fuyaoskyrocket.ui`. FuyaoUI includes a pinned AppleLikeWavesKotlin snapshot. The keyboard owns recording, recognition and spectrum preferences. Do not also include a local `:alwave` project. Building the library requires Android SDK platform 37.0 alongside 37.2.

Place FuyaoUI 27.0.0 next to this checkout. Publish its local Maven artifacts before the first build and after library changes. If the artifacts already exist, skip the first command and pass `-PfuyaoRepository=<repository URI>` to the app build.

```sh
(cd ../FuyaoUI && ./gradlew :core:publishReleasePublicationToStagingRepository :ui:publishReleasePublicationToStagingRepository :liquidglass:publishReleasePublicationToStagingRepository :alwave:publishReleasePublicationToStagingRepository)
./gradlew :app:assembleFuyaoLiteRelease
```

## Build variants and commands

The app uses two product-flavor dimensions—`identity` and `voiceDelivery`—and four build types (`release`, `releaseUnsigned`, `debug`, `debugUnsigned`):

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

### Rebuilding the speech JNI bridge

To reproduce the prebuilt speech native libraries in `app/src/main/jniLibs/arm64-v8a/`:

1. Set `ANDROID_NDK` and ensure `cmake` and `ninja` are on your `PATH`.
2. Back up the two existing speech `.so` files if you want to keep a local build.
3. Run:

```sh
bash voice-native/rebuild.sh
```

The script replaces only the two speech JNI libraries under `app/src/main/jniLibs/arm64-v8a/`.

## Testing and verification

- **Shared JVM unit tests** (runs against `fuyaoLiteRelease`):

  ```sh
  ./gradlew :app:testFuyaoReleaseUnitTest
  ```

- **HyperOS Lite release build verification**:

  ```sh
  ./gradlew :app:assembleMiuiLiteRelease
  ```

- **Patch and whitespace check**:

  ```sh
  git diff --check
  ```

## Publishing a release

Only pushing a `vY.M.P` version tag triggers [`.github/workflows/ci.yml`](../.github/workflows/ci.yml). Regular commits, branch pushes, and pull requests do not run CI.

1. Add a level-two heading for the display version (for example, `## 27.0`) to both [`CHANGELOG.md`](../CHANGELOG.md) and [`CHANGELOG_ZH.md`](../CHANGELOG_ZH.md).
2. Commit and push the source changes.
3. Build all four Release APKs (`fuyaoLite`, `fuyaoUniversal`, `miuiLite`, `miuiUniversal`) at that exact commit using the original signing certificate (private keys stay local).
4. Set `ANDROID_HOME` and run the draft helper with Python 3.11+ and an authenticated GitHub CLI (`gh`):

   ```sh
   python3 tools/release.py draft
   ```

   The script verifies all four APKs, generates the download table and `SHA256SUMS`, uploads a GitHub Release draft, and verifies the remote digests.
5. Once the draft passes verification, push the tag printed by the script (such as `v27.0.0`) at the same commit.

CI runs both JVM test suites, rebuilds all four variants, downloads the locally signed APKs from the draft, verifies their signing certificate, source commit, package names, versions, native components, and digests, and then publishes the release. If verification fails, the draft stays unpublished—check the tag, signature, and assets before retrying, and never rewrite published tags.
