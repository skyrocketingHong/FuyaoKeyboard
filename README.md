<p align="center">
  <a href="README_ZH.md">简体中文</a> | English
</p>

<h1 align="center">FuyaoKeyboard</h1>

<p align="center">
  A personal Android Rime keyboard derived from fcitx5-android, with built-in schema management and config updates
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-17%2B-3DDC84?logo=android&amp;logoColor=white" alt="Android 17+">
  <img src="https://img.shields.io/badge/Engine-librime%201.16.1-4F6B00" alt="librime 1.16.1">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-LGPL--2.1--or--later-blue" alt="LGPL-2.1-or-later license"></a>
</p>

FuyaoKeyboard is a personal keyboard for Android 17 and later. It builds on the Android frontend from fcitx5-android and links prebuilt librime 1.16.1 directly into the app, removing the need for external engine plugins. Typing, Rime schema management, online config updates, cross-device dictionary merging, and keyboard styling all live in a single APK.

## Features

- **Integrated Rime engine and schema management**: Chinese schemas and direct English input share one local Rime session. Browse, reorder, switch, or batch-manage schemas, edit configuration files, and inspect deployment logs directly in the app. Base schemas such as Luna Pinyin and Stroke are bundled, and removing bundled schemas keeps your user dictionaries and patches intact.
- **In-app configuration updates**: Install and update [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime) from the built-in updater, which prefers matching incremental packages when available. It also supports other date-tagged GitHub releases as well as local ZIP archives or folders. Updates keep your device identity (`installation.yaml`) and user dictionaries, and roll back automatically on failure.
- **Classic, Gboard (Material 3) and Apple** remember separate palettes, including light and dark Frost colors. Apple has a seven-key bottom row and its own glass background settings. Adjust top corners, regional blur, keyboard height and bottom spacing. Portrait and landscape have separate sizing controls. System fonts, monochrome Noto Emoji and on-demand Unicode emoji updates are available.
- **Clipboard suggestions** let you paste the full text or tap one of up to six distinct numbers in order of appearance. Masked sensitive entries never show number suggestions.
- **Toolbar and preedit settings** let you choose shortcuts, reorder them, switch icons and adjust their size. In the Candidates tab, preview the preedit text and change its background, transparency, corner radius, font size and padding.
- **Offline dictation** uses SenseVoice-Small INT8 with Qualcomm QNN HTP or ONNX Runtime CPU. The toolbar and HyperOS bottom bar share a live [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/8f720902b4e3a081d2c2c371e8e1dbb9059d2867/README.md) spectrum, microphone and editor-bound confirmation panel.
- **Gestures and independent app language**: Secondary key labels, long-press symbols, and the landscape number layout draw from FuyaoKey v2, alongside swipe-up symbol shortcuts, swipe-down copy/paste for selected text, and spacebar cursor and candidate gestures. App UI language follows Android's per-app language setting independently of your active Rime schema.
- **Haptics and remote desktop input**: Supports standard Android haptics and optional HyperOS RichTap feedback with Light, Soft, and Crisp presets plus custom tuning. Includes a remote-input compatibility mode targeting UU Remote by default.
- **Cross-device dictionary backup and merge**: Exchange `.fuyaokeyboardbackup` archives with a desktop Rime sync directory to merge user dictionaries in both directions, with automatic local backup and rollback if a merge fails or is interrupted.

## Requirements

- **Runtime**: Android 17 (API 37) or later on an `arm64-v8a` device.
- **Build**: Android SDK 37.2, Build Tools 37.0.0, NDK `28.2.13676358`, and CMake `3.31.6`. The repository includes the Gradle Wrapper (Gradle 9.9.3) and prebuilt native static libraries, so no Git submodules are required.

## Build and quick start

### Build from source

The spectrum library lives in a separate repository. From the keyboard project root, clone it into the adjacent directory once. Reuse an existing checkout if present.

```sh
git clone https://github.com/skyrocketingHong/AppleLikeWavesKotlin.git ../AppleLikeWavesKotlin
```

Run the following command from the repository root to build the standard `arm64-v8a` Release APK (`ing.fuyaoskyrocket.keyboard`):

```sh
./gradlew :app:assembleFuyaoRelease
```

The APK is written to `app/build/outputs/apk/fuyao/release/`. To sign releases with your own keystore, copy `signing.properties.example` to `signing.properties` and fill in your credentials; without it, local Release builds use the development certificate.

For an optional HyperOS identity build compatible with Xiaomi's full-screen bottom bar, run:

```sh
./gradlew :app:assembleMiuiRelease
```

This variant uses `com.baidu.input_mi` (the package name of the Xiaomi edition of Baidu Input Method). Use the standard build if that package is already preinstalled on your device.

### First-time setup

1. Install the APK, then enable and select **Fuyao Keyboard** in Android's input method settings.
2. To install the FuyaoRime configuration, open **Rime → Check for updates** and tap **Update**.
3. User Rime configuration files are stored in `Android/data/<package>/files/data/rime`.

## Offline voice input

Open **Keyboard settings → Toolbar → Voice input** even if the toolbar microphone is hidden. Select **Prepare model**. On supported Qualcomm devices with the optional pack, first use compiles the generic 10-second Android `libmodel.so` locally. The app verifies the generated context by reopening it before activation. No microphone is needed for preparation. CPU recognition uses a separate [pinned ONNX model](https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/tree/2365baeacb507f821a0c8120fcee3d484dba7a07) downloaded on demand (239,233,841 bytes). Refreshing reinstalls this verified revision.

Grant microphone access on use and tap again after returning. Once prepared and authorized, the toolbar microphone or the HyperOS Voice input shortcut starts dictation immediately. Language detection covers Mandarin, Cantonese, English, Japanese and Korean. The offline recognizer periodically decodes the active phrase for provisional text. Stop to review, insert directly or enable automatic insertion on stop. Cancel discards unconfirmed text. Password and private editors are excluded.

Automatic mode prefers HTP and reports CPU fallback. For fallback without connectivity, download the CPU model beforehand. Forced NPU mode reports failures. Model files, generated contexts and the latest 20 numeric measurements live under private no-backup storage. The default idle timeout is 60 seconds. Releasing memory keeps the cache. Recompile and clear-cache operations are separate from deleting the CPU model. The original NPU library is part of the signed application.

**Speech diagnostics** shows initialization, execution receipts, timing, real-time factor, worker memory and spectrum performance. An HTP execution requires a successful `graphExecute` on the HTP provider. A fixed public-domain JFK recording supports offline comparisons. **Test microphone** starts visualization without loading a recognizer. Recorded audio stays in memory. The app does not upload audio or transcripts.

One AudioRecord feeds the spectrum at its actual 48 or 16 kHz rate. A separate path low-pass filters and decimates 48 kHz to 16 kHz, applies Silero VAD and splits long speech at 9.6 seconds with 640 ms of overlap. The optional Compose adapter and native View share the same Kotlin DSP and spring solver. See [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/8f720902b4e3a081d2c2c371e8e1dbb9059d2867/README.md).

### Building with Qualcomm acceleration

A fresh checkout includes the CPU runtime and builds without the proprietary pack. To build an NPU-capable APK, use [QAIRT 2.40.0.251030](https://k2-fsa.github.io/sherpa/onnx/qnn/download-qnn.html) under its AI Stack License and extract the [official generic Android model](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models-qnn/sherpa-onnx-qnn-10-seconds-sense-voice-zh-en-ja-ko-yue-2024-07-17-int8-android-aarch64.tar.bz2). Set `QNN_SDK_ROOT` to the SDK version directory and `SENSEVOICE_DIR` to the extracted model directory. With Python 3.11+ run

```sh
python3 voice-native/stage-qnn.py "$SENSEVOICE_DIR/libmodel.so"
./gradlew :app:assembleFuyaoRelease :app:assembleMiuiRelease
```

The staging tool validates SHA-256 for each file before creating the ignored `app/voice-pack/` directory. A mismatch means the inputs differ from [the manifest](voice-native/qnn.sha256). Move that directory aside before replacing the pack or returning to CPU-only builds. Do not distribute the SDK separately. To reproduce the JNI bridge, set `ANDROID_NDK`, put CMake and Ninja on PATH and run `bash voice-native/rebuild.sh`. It replaces only the two speech libraries in `app/src/main/jniLibs/arm64-v8a/`. Back up those files beforehand if keeping a local build.

## Back up and restore Rime dictionaries

You can sync user dictionaries between this keyboard and desktop Rime using `.fuyaokeyboardbackup` archives:

1. **Name this device**: Open **Rime dictionary backup** on the settings home screen and set a unique device name (for example, `MyPhone`). Saving writes it to `installation_id` in the local `installation.yaml`.
2. **Pack your desktop sync folder**: Run Rime's user data sync on your computer, zip one or more device folders from its sync directory so each device folder sits directly at the archive root (for example, `Laptop/fuyao_rime.userdb.txt`), and rename the extension to `.fuyaokeyboardbackup`.
3. **Merge on your phone**: Open the file from a file manager or tap **Open a backup** in **Rime dictionary backup**. Verify the filename and device name, then tap **Merge and share**. The app validates the archive and merges each device's `*.userdb.txt` snapshots into local dictionaries while preserving your local schemas, settings, and device identity.
4. **Sync back to desktop**: After merging, the app packages this device's latest sync snapshot and opens the Android share sheet. Send the archive back to your computer, extract it into your Rime sync directory alongside the existing device folders, and run desktop sync once more to merge the new words and frequencies.

To export your phone's current data without importing first, tap **Back up and share**. Affected local dictionaries are backed up before every merge and restored automatically if an error or unexpected exit occurs.

## Tech stack and architecture

- **App and UI** use Kotlin 2.4 on Android 17 (API 37). Settings and setup use Jetpack Compose and [Miuix 0.9.5-rc06](https://github.com/compose-miuix-ui/miuix/tree/v0.9.5-rc06). All three key styles share the toolbar, candidates and panels. Character previews can be turned off independently under Keyboard settings. A single backdrop combines regional blur, a tinted gradient and an original AGSL edge effect. It extends under the HyperOS controls only where the IME can draw.
- **Input engine**: A single native library (`libfuyao-rime.so`, C++17 and JNI) statically links prebuilt [librime](https://github.com/rime/librime) 1.16.1 together with Lua, OpenCC, LevelDB, marisa, yaml-cpp, and glog. Key events, candidates, deployment, and sync operations are serialized in Kotlin.
- **System integration**: Optional HyperOS bottom-bar coloring and RichTap haptics are accessed via reflection and fall back cleanly to standard Android APIs when unavailable.

## Project structure

```text
app/src/main/java/ing/fuyaoskyrocket/keyboard/
├── core/           Rime engine API, event models, and lifecycle management
├── daemon/         Serialized Rime runtime daemon and connection dispatch
├── input/          IME service (KeyboardService), keyboard views, gestures, and remote input
├── rime/           Rime JNI wrapper, schema management, online updater, and dictionary backup
├── data/           Themes, clipboard, emoji lists, haptics, and preference storage
├── hyperos/        HyperOS bottom-bar bridge and optional RichTap haptics
└── ui/             Compose + Miuix settings screens, live preview, and setup flow
app/src/main/cpp/
├── rimejni/        librime JNI bridge and native logging
├── prebuilt/       Prebuilt librime and third-party static libraries
└── rime/           Bundled base schemas (Luna Pinyin, Stroke, Essay, Prelude)
../AppleLikeWavesKotlin/  Independent Kotlin PCM analyzer, capsule View and Compose adapter
voice-native/       sherpa-onnx JNI source, reproducible build and QAIRT staging
app/src/voice/      Silero VAD, tokens, test clip and notices
build-logic/        Gradle convention plugins and version definitions
codegen/            KSP code generation for key mappings
docs/PLAN.md        Research notes, implementation plan, and verification log
```

## Upstream and acknowledgements

- [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android) (baseline revision `0f4ef1d5`) and [fcitx5-android/prebuilt](https://github.com/fcitx5-android/prebuilt/tree/3f987c60ae1485a7b2a2cf7db301726af4700f29): Android IME frontend foundation and prebuilt native libraries.
- [librime](https://github.com/rime/librime): Core input method engine.
- [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime): Online configuration update source and FuyaoKey v2 layout reference.
- [Miuix](https://github.com/compose-miuix-ui/miuix/tree/v0.9.5-rc06): Settings components and glass app bars.
- [Noto Emoji](https://github.com/google/fonts/tree/main/ofl/notoemoji): Optional monochrome emoji font.
- Gboard 18.8.3 and [GKME RichTap notes](https://github.com/RobertPiers/gkme-controller-mouse/blob/main/docs/richtap-hd-vibration.md): Reference material for Material 3 keyboard styling and optional HyperOS haptic integration.

See the [implementation plan](docs/PLAN.md) for architecture notes and verification status, and **About → Projects and resources** in the app for additional third-party credits and licenses.

Voice dependencies include [sherpa-onnx 2.0.3](https://github.com/k2-fsa/sherpa-onnx/tree/v2.0.3) (Apache-2.0), [ONNX Runtime 1.28.2](https://github.com/microsoft/onnxruntime/tree/v1.28.2) and [Silero VAD](https://github.com/snakers4/silero-vad) (MIT), [SenseVoice-Small](https://huggingface.co/FunAudioLLM/SenseVoiceSmall) (FunASR Model License 1.1), and optional Qualcomm QAIRT (AI Stack License). [Bundled notices](app/src/voice/assets/voice/licenses/) include recording attribution. [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/8f720902b4e3a081d2c2c371e8e1dbb9059d2867/LICENSE) ports [apple-like-waves](https://github.com/kmgcc/apple-like-waves) under MIT.

## License

Licensed under the [GNU Lesser General Public License v2.1 or later (LGPL-2.1-or-later)](LICENSE).

## AI assistance

This project was developed with assistance from generative AI.

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
