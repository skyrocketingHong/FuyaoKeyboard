<p align="center">
  <a href="README_ZH.md">简体中文</a> | English
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/icon_dark_512.png" />
    <source media="(prefers-color-scheme: light)" srcset="docs/icon_light_512.png" />
    <img src="docs/icon_light_512.png" width="128" height="128" alt="FuyaoKeyboard icon" />
  </picture>
</p>

<h1 align="center">FuyaoKeyboard</h1>

<p align="center">
  A personal Android Rime keyboard derived from fcitx5-android, with schema management and config updates
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-17%2B-3DDC84?logo=android&amp;logoColor=white" alt="Android 17+">
  <img src="https://img.shields.io/badge/Engine-librime%201.16.1-4F6B00" alt="librime 1.16.1">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-LGPL--2.1--or--later-blue" alt="LGPL-2.1-or-later license"></a>
</p>

FuyaoKeyboard is a personal keyboard for Android 17 and later. It builds on the Android frontend from fcitx5-android and links prebuilt librime 1.16.1 directly into the app, removing the need for external engine plugins. Typing, Rime schema management, online config updates, cross-device dictionary merging, and keyboard styling all live in a single APK.

## Download and install

[Download the latest APK](https://github.com/skyrocketingHong/FuyaoKeyboard/releases/latest) | [Changelog](CHANGELOG.md) | [First-time setup](#first-time-setup)

Requires Android 17 (API 37) or later and `arm64-v8a`. Choose **fuyaoLite** for most devices, including phones with Baidu Input Method for Xiaomi already installed. Download one APK from the release page. The source archives cannot be installed.

| Package | Lite, downloads a chip-specific NPU model | Universal, compiles the bundled Qualcomm model on first use |
| --- | --- | --- |
| Standard `ing.fuyaoskyrocket.keyboard` | **fuyaoLite** | fuyaoUniversal |
| HyperOS `com.baidu.input_mi` | miuiLite | miuiUniversal |

The two builds in each row share app data. Install just one. The HyperOS package shares its name with Baidu Input Method for Xiaomi. Use Standard if the signatures conflict. Both builds support on-demand CPU speech models. On first launch, enter `fuyaorime` in **Repository** to download input schemas.

Compare the APK’s SHA-256 with its entry in `SHA256SUMS` on the release page. Download again if they differ. Version 27.0 uses a development certificate. In-place updates require the same package and signature. Test builds above version code `27000000` may block installation. Back up dictionaries and custom configuration before uninstalling.

## Keyboard preview

<p align="center">
  <img src="docs/keyboard-preview.jpg" width="600" alt="FuyaoKeyboard with a translucent QWERTY layout, a toolbar above the keys, and language and microphone buttons below" />
</p>

## Features

- **Integrated Rime engine and schema management**: Chinese schemas and direct English input share one local Rime session. Browse, reorder, switch, or batch-manage schemas, edit configuration files, and inspect deployment logs directly in the app. The APK ships without input schemas or dictionaries. Removing a standalone schema preserves your user dictionaries and patches.
- **In-app configuration updates**: Install and update [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime) from the built-in updater, which prefers matching incremental packages when available. It also supports other date-tagged GitHub releases as well as local ZIP archives or folders. Updates keep your device identity (`installation.yaml`) and user dictionaries, and roll back automatically on failure.
- **Classic, Gboard Pro and Apple** share the same letter and number layouts, touch targets and actions. The letter keyboard has seven keys in the bottom row by default. Hiding the language key gives its space to the spacebar. The emoji key icon scales with the key labels. Switching skins changes styling and motion. Each skin saves its own palette, blur, opacity and top corner radius.
- **Classic** uses the original Fcitx5 for Android key faces and rectangular previews. **Gboard Pro** offers Material 3 Expressive, Liquid Glass, Glassmorphism and Nothing. Keyboard height and bottom spacing can be adjusted separately for portrait and landscape. With system fonts enabled, import a local TTF, OTF or TTC under **Fonts and labels** for missing glyphs. Color emoji fonts and Unicode updates are available separately.
- **Clipboard suggestions** let you paste the full text or tap one of up to six distinct numbers in order of appearance. Masked sensitive entries never show number suggestions.
- **Keyboard appearance** separates toolbar sizing from button selection and order. Adjust the side margins of the candidate bar and the preedit box independently. The preview also shows changes to text padding and font size.
- **Custom bottom bar** lets you tap the globe to cycle through enabled Rime schemas and direct English input. Hold it to choose a keyboard from the list.
- **Offline dictation** uses SenseVoice-Small INT8 with Qualcomm QNN HTP or ONNX Runtime CPU. The toolbar and HyperOS bottom bar share a live [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/8f720902b4e3a081d2c2c371e8e1dbb9059d2867/README.md) spectrum, microphone and editor-bound confirmation panel.
- **Gestures and independent app language**: Secondary key labels, long-press symbols, and the landscape number layout draw from FuyaoKey v2, alongside swipe-up symbol shortcuts, swipe-down copy/paste for selected text, and spacebar cursor and candidate gestures. App UI language follows Android's per-app language setting independently of your active Rime schema.
- **Haptics and remote desktop input**: Automatically selects the HyperOS keyboard preset or Android haptics, with separate tap and long-press strengths where supported. Remote input compatibility targets UU Remote by default.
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

The standard build uses `ing.fuyaoskyrocket.keyboard`. The optional HyperOS identity uses `com.baidu.input_mi`, the Xiaomi edition of Baidu Input Method. Use the standard identity if the preinstalled keyboard already owns that package name.

```sh
./gradlew :app:assembleFuyaoRelease :app:assembleMiuiRelease
```

This command builds all available Release packages. A fresh checkout produces Lite with CPU support. To enable Qualcomm acceleration or build Universal, stage the dependencies described below. Outputs are under `app/build/outputs/apk/<variant>/release/`, with `fuyaoLite`, `fuyaoUniversal`, `miuiLite` and `miuiUniversal` as the variant names. To build one, use a task such as `:app:assembleFuyaoLiteRelease`.

Copy `signing.properties.example` to `signing.properties` and configure your own certificate for distribution. Local Release builds fall back to the development certificate when no signing configuration is present.

### Publishing a release

Only a `vY.M.P` tag push triggers the [Release workflow](.github/workflows/ci.yml). Ordinary commits and pull requests do not run CI. Maintainers add a level-two heading for the display version, such as `## 27.0`, to both changelogs. Commit and push the source, then build all four Release APKs at that commit with the original certificate. Set `ANDROID_HOME` and run `python3 tools/release.py draft` with Python 3.11+ and an authenticated GitHub CLI. The script verifies the four APKs, generates a download table and `SHA256SUMS`, uploads a draft and checks the remote digests.

Once the draft passes verification, push the tag printed by the script, such as `v27.0.0`, at the same commit. CI runs both JVM suites and rebuilds all four variants. The publishing job downloads the locally signed APKs from the draft, verifies their certificate, commit, package names, versions, components and digests, then publishes the release. Failed verification leaves the draft unpublished. Check the tag, signature and assets before retrying. Keep published tags unchanged.

### First-time setup

1. Open **Fuyao Keyboard** after installation. On **Download input schemas**, enter `fuyaorime` in **Repository** or paste the [FuyaoRime repository URL](https://github.com/skyrocketingHong/FuyaoRime). No asset pattern is needed. The proxy prefix is optional.
2. Tap **Download and install** and confirm the source. The app downloads the full package, validates the files and deploys them. Setup continues once at least one enabled schema is ready. If the download fails, retry on the same screen.
3. Follow the prompts to enable and select **Fuyao Keyboard** in Android's input method settings. Existing working schemas skip the download. For future updates, additional GitHub sources or local imports, open **Rime → Check for updates**.

User Rime configuration files are stored in `Android/data/<package>/files/data/rime`.

## Key feedback

Open **Typing and gestures → Key feedback**. New installations follow system vibration settings and use **Automatic**. The keyboard tries the HyperOS keyboard preset first. If the request is declined, it tries Android system haptics, a supported predefined effect, then a short pulse. Release and repeat feedback are off by default.

On supported HyperOS devices, custom tap and long-press strengths each default to 50%. Set either to 0% to silence that event. If a custom request fails, the keyboard tries the same preset at system strength first. Android custom mode offers duration controls and, where supported, amplitude controls. Saved Android and HyperOS selections from earlier versions map to Android custom and HyperOS RichTap respectively.

RichTap is opt-in and offers Light, Soft, Crisp and Custom profiles. If the device cannot explicitly mark RichTap requests as touch feedback, the keyboard tries the HyperOS system preset and continues through the automatic fallback order. **Fine-tune** shows the responses to the preview and the last key request, along with any fallback reason. These responses describe API results. The physical feel depends on the device.

## Symbols

Tap **#+=** to open the borderless symbol grid. Swipe the category strip or tap the arrow next to Backspace to jump to any of 38 categories. The offline collection includes punctuation, math, units, phonetics, scripts, music, games and CJK radicals. Japanese kana include hiragana, katakana, half-width and historical forms. When a glyph is missing, the key shows its Unicode code point. Tapping it inserts the original character.

## Emoji fonts

Open **Emoji & Symbols → Online fonts** to download [monochrome Noto Emoji](https://github.com/google/fonts/tree/main/ofl/notoemoji), [Google Noto 3D Emoji](https://github.com/googlefonts/noto-emoji/tree/main/3D/fonts) or [Apple Color Emoji](https://github.com/samuelngs/apple-emoji-ttf/releases/latest). Choose the downloaded font under **Emoji style**. Five samples stay on one line. The system font is available without downloads.

Use **Check** for installed fonts and the [Unicode emoji list](https://www.unicode.org/Public/emoji/latest/emoji-test.txt). The keyboard looks up the latest change to each Google font on its default branch and the latest stable Apple conversion release. It shows the version and size before replacing an installed resource and skips unchanged fonts. Failed verification leaves the previous installation in place. Restoring the built-in emoji list keeps your fonts. Removing the active font restores the system default.

Font files stay in private app storage. Search and input work offline. The selected style changes the keyboard display only. Apps receive the same Unicode text. Apple Color Emoji comes from a third-party conversion project. Check the applicable Apple license before using it.

## Offline voice input

In **Typing and gestures**, choose **Hold to speak, release to insert** for the spacebar. After model setup and microphone permission, hold Space to record and release it to insert the result. Select **Live dictation** in Voice input to keep typing while the microphone is on. The toolbar shows a horizontal spectrum. Interim text stays in the toolbar. Each completed phrase is inserted automatically. You can keep typing, expand the candidate list and select words without stopping dictation. Pending phrases are inserted once composition ends and the selection collapses. Tap Stop to finish the last phrase. Cancel or hide the keyboard to discard pending speech.

Open **Voice input** from the settings home screen to choose a language, insertion mode and inference device. **Model management** shows the downloads required for that selection. **Typing and gestures** contains key behavior, shortcuts and feedback. **Keyboard appearance** controls appearance.

Lite and Universal share a package name within each identity. Install one of them. **Lite** downloads the [official 10-second HTP context](https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models-qnn-binary) for the detected chip. The supported model identifiers are SM8350, SM8450, SM8475, SM8550, SM8650, SM8750 and SM8850. The app verifies the archive, extracts just `model.bin` and checks that QNN can open it. **Universal** includes a generic `libmodel.so` in the signed APK. The phone compiles it on first preparation and reopens the result before switching caches.

Both packages download the vocabulary and Silero VAD on demand. CPU recognition uses a separate [pinned INT8 ONNX model](https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/tree/2365baeacb507f821a0c8120fcee3d484dba7a07) of 239,233,841 bytes. Prepare the required data once while online. The recorder and recognizer then work offline.

Grant microphone access on use and tap again after returning. Once prepared and authorized, the toolbar microphone or the HyperOS Voice input shortcut starts dictation immediately. Language detection covers Mandarin, Cantonese, English, Japanese and Korean. The offline recognizer periodically decodes the active phrase for provisional text. Stop to review, insert directly or enable automatic insertion on stop. Cancel discards unconfirmed text. Password and private editors are excluded.

Automatic mode prefers HTP and reports CPU fallback. For fallback without connectivity, download the CPU model beforehand. Forced NPU mode reports failures. Model files, generated contexts and the latest 20 numeric measurements live under private no-backup storage. The default idle timeout is 60 seconds. Releasing memory keeps the cache. Lite lets you remove and download the NPU model again. Universal can clear or rebuild its compiled cache. You can remove the CPU model independently in either package.

Open **Developer** for **Speech diagnostics** and **HyperOS diagnostics**. HyperOS diagnostics covers keyboard materials, bottom controls and gesture insets. Speech diagnostics shows initialization, execution receipts, timing, real-time factor, worker memory and spectrum performance. An HTP execution requires a successful `graphExecute` on the HTP provider. A fixed public-domain JFK recording supports offline comparisons. In **Keyboard appearance**, use **Spectrum** for the voice panel and **Dictation bar** for in-keyboard dictation. Both support [Voice Glow](https://libraries.dev/voice), a single keyboard color and thin 0.5 dp capsules. Tap **Test microphone** to preview the current settings as you adjust them. Leaving the tab stops the microphone. This preview does not load the recognizer. Recorded audio stays in memory. The app does not upload audio or transcripts.

One AudioRecord feeds the spectrum at its actual 48 or 16 kHz rate. A separate path low-pass filters and decimates 48 kHz to 16 kHz, applies Silero VAD and splits long speech at 9.6 seconds with 640 ms of overlap. The optional Compose adapter and native View share the same Kotlin DSP and spring solver. See [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/8f720902b4e3a081d2c2c371e8e1dbb9059d2867/README.md).

### Building with Qualcomm acceleration

In a clean checkout, run `bash voice-native/fetch-qnn.sh` to download the SDK and generic model listed below, verify them and stage the files in `app/voice-pack/`. The script cleans up temporary downloads and stops if the staging directory exists. If you have the components locally, follow the manual steps below.

A fresh checkout includes the CPU runtime and builds without the proprietary pack. To build an NPU-capable APK, use [QAIRT 2.40.0.251030](https://k2-fsa.github.io/sherpa/onnx/qnn/download-qnn.html) under its AI Stack License and extract the [official generic Android model](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models-qnn/sherpa-onnx-qnn-10-seconds-sense-voice-zh-en-ja-ko-yue-2024-07-17-int8-android-aarch64.tar.bz2). Set `QNN_SDK_ROOT` to the SDK version directory and `SENSEVOICE_DIR` to the extracted model directory. With Python 3.11+ run

For Lite alone, omit the model download and run `python3 voice-native/stage-qnn.py` without arguments. For both packages, use the following commands.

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

- **App and UI** use Kotlin 2.4 on Android 17 (API 37). Settings and setup use Jetpack Compose and [Miuix 0.9.5-rc06](https://github.com/compose-miuix-ui/miuix/tree/v0.9.5-rc06). All three key styles share the toolbar, candidates and panels. Key popups can be turned off under Typing and gestures → Key feedback. A single backdrop combines regional blur, a tinted gradient and an original AGSL edge effect. It extends under the HyperOS controls only where the IME can draw.
- **Input engine**: A single native library (`libfuyao-rime.so`, C++17 and JNI) statically links prebuilt [librime](https://github.com/rime/librime) 1.16.1 together with Lua, OpenCC, LevelDB, marisa, yaml-cpp, and glog. Key events, candidates, deployment, and sync operations are serialized in Kotlin.
- **System integration**: HyperOS bottom-bar coloring, native keyboard haptics and RichTap use reflection with public Android APIs as fallbacks.

## Project structure

```text
app/src/main/java/ing/fuyaoskyrocket/keyboard/
├── core/           Rime engine API, event models, and lifecycle management
├── daemon/         Serialized Rime runtime daemon and connection dispatch
├── input/          IME service (KeyboardService), keyboard views, gestures, and remote input
├── rime/           Rime JNI wrapper, schema management, online updater, and dictionary backup
├── data/           Themes, clipboard, emoji lists, haptics, and preference storage
├── hyperos/        HyperOS bottom bar, native haptics and RichTap
└── ui/             Compose + Miuix settings screens, live preview, and setup flow
app/src/main/cpp/
├── rimejni/        librime JNI bridge and native logging
├── prebuilt/       Prebuilt librime and third-party static libraries
└── rime/           Shared defaults and Prelude punctuation, symbols and key bindings
../AppleLikeWavesKotlin/  Independent Kotlin PCM analyzer, capsule View and Compose adapter
voice-native/       sherpa-onnx JNI source, reproducible build and QAIRT staging
app/src/voice/      Offline diagnostic clip and license notices
skins/              Core geometry and separate Classic, Gboard Pro and Apple renderers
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
- [Gboard Pro at `3e352b84`](https://github.com/smartworldarafath/Gboard_Pro/tree/3e352b84eda5d5f50a05cea1da43af9150837db1) by Arafath Rahman ([GPL-3.0](https://github.com/smartworldarafath/Gboard_Pro/blob/3e352b84eda5d5f50a05cea1da43af9150837db1/LICENSE)) provides the color, keycap and toolbar motion parameters. The [extractor](tools/extract-gboard-pro.py) verifies five source files and produces a Kotlin data table. Fuyao Keyboard draws the skin locally without installing or patching Gboard.
- Gboard 18.8.3 provided base icon and palette references. The [GKME RichTap notes](https://github.com/RobertPiers/gkme-controller-mouse/blob/main/docs/richtap-hd-vibration.md) document optional HyperOS haptics.

See the [implementation plan](docs/PLAN.md) for architecture notes and verification status, and **About → Projects and resources** in the app for additional third-party credits and licenses.

[Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) (Apache-2.0) reads the official tar.bz2 archives. Voice dependencies include [sherpa-onnx 2.0.3](https://github.com/k2-fsa/sherpa-onnx/tree/v2.0.3) (Apache-2.0), [ONNX Runtime 1.28.2](https://github.com/microsoft/onnxruntime/tree/v1.28.2) and [Silero VAD](https://github.com/snakers4/silero-vad) (MIT), [SenseVoice-Small](https://huggingface.co/FunAudioLLM/SenseVoiceSmall) (FunASR Model License 1.1), and optional Qualcomm QAIRT (AI Stack License). [Bundled notices](app/src/voice/assets/voice/licenses/) include recording attribution. [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/8f720902b4e3a081d2c2c371e8e1dbb9059d2867/LICENSE) ports [apple-like-waves](https://github.com/kmgcc/apple-like-waves) under MIT.

## License

Licensed under the [GNU Lesser General Public License v2.1 or later (LGPL-2.1-or-later)](LICENSE).

## AI assistance

This project was developed with assistance from generative AI.

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
