<p align="center">
  English | <a href="README_ZH.md">简体中文</a>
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
  A personal Android Rime keyboard built on fcitx5-android, with an embedded engine, three skins, and offline dictation.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-17%2B-3DDC84?logo=android&amp;logoColor=white" alt="Android 17+">
  <img src="https://img.shields.io/badge/Engine-librime%201.16.1-4F6B00" alt="librime 1.16.1">
  <img src="https://img.shields.io/badge/version-27.3.4-blue" alt="Version 27.3.4">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-LGPL--2.1--or--later-blue" alt="LGPL-2.1-or-later license"></a>
</p>

FuyaoKeyboard is a personal keyboard for Android 17 and later. It builds on the Android frontend from fcitx5-android and compiles prebuilt `librime` 1.16.1 directly into the app, so you do not need a separate Rime plugin APK. Everyday typing, Rime schema management, in-app config updates, cross-device dictionary sync, customizable keyboard skins, and offline voice dictation all live in one app.

## Features

- **Built-in Rime engine and schema management**: Chinese input schemas and direct English input share one local Rime session. Enable, reorder, switch, or batch-manage schemas, edit YAML config files, and inspect deployment logs in the app. The APK ships without schemas or dictionaries, and removing a standalone schema keeps your user dictionaries and custom patches.
- **Offline conversions**. Type 一点五倍速 to offer `1.5倍速` or 两百块 to offer `200块钱`, `贰佰元整`, and `¥200.00`. The keyboard recognizes complete Chinese candidates across schemas. The **Convert** tool also works on selected text.
- **In-app config updates and dictionary sync**: Update [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime) directly from the app (preferring incremental diff packages when available), or pull from other date-tagged GitHub releases and local ZIPs/folders. Updates keep your device ID (`installation.yaml`) and user dictionaries, and roll back on failure. You can also merge user dictionaries both ways with desktop Rime using `.fuyaokeyboardbackup` archives.
- **Classic, Gboard Pro, and Apple skins**: All three skins share the same letter and number layouts, touch targets, and gestures, while saving their own colors, blur, opacity, and corner radius. Classic keeps Fcitx5 key faces; Gboard Pro offers Material 3 Expressive, Liquid Glass, Glassmorphism, and Nothing styles; Apple brings an iOS-style layout and glass look. Toolbar, candidate bar, preedit box, and portrait/landscape dimensions can all be adjusted with a live preview.
- **System fonts, 38-category symbols, and online emoji fonts**: Supports Android system fonts with an optional local TTF/OTF/TTC fallback font used only for missing glyphs. Tap `#+=` for a borderless 38-category offline symbol library (covering punctuation, math, phonetics, CJK radicals, and full Japanese kana), with missing glyphs shown by Unicode code point. Download monochrome Noto Emoji, Google Noto 3D Emoji, or Apple Color Emoji and update the Unicode emoji list in-app.
- **Everyday gestures and smart clipboard suggestions**: Secondary labels, long-press symbols, and the landscape number row draw from FuyaoKey v2, paired with swipe-up shortcuts, swipe-down copy/paste on selected text, spacebar cursor movement, and a custom bottom-bar globe key (tap to cycle schemas/English, hold to pick from a list). Paste the full clipboard text or use **Split text** to select links, email addresses, numbers and words in source order. Segmentation runs on the device and skips entries marked sensitive.
- **Offline voice dictation**: Runs SenseVoice-Small INT8 on Qualcomm QNN HTP (NPU) or ONNX Runtime CPU to recognize Mandarin, Cantonese, English, Japanese, and Korean on-device. Hold Space to speak, review speech in a confirmation panel, or turn on live dictation to keep typing and picking candidates while talking, paired with an [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/b86fbe352684f90484d842d272a73d78c0f9739c/README.md) live spectrum. Audio and transcripts stay on your device; password and private fields are excluded.
- **Key feedback, HyperOS support, and remote input**: Automatically selects HyperOS keyboard presets or Android system haptics (with optional RichTap profiles and per-event strength where supported), adapts to the HyperOS bottom bar and blur backdrop, follows Android's per-app language independently of your active Rime schema, and defaults remote desktop compatibility to UU Remote.

## Preview

<p align="center">
  <img src="docs/keyboard-preview.jpg" width="600" alt="FuyaoKeyboard with a translucent QWERTY layout, a toolbar above the keys, and language and microphone buttons below" />
</p>

## Requirements

- **Device**: Android 17 (API 37) or later.
- **Building from source**: Android SDK platforms 37.0 and 37.2, Build Tools 37.0.0, NDK `28.2.13676358`, and CMake `3.31.6`. The repository includes the Gradle 9.9.3 wrapper and prebuilt native static libraries, so no Git submodules are required.

## Quick Start

### Install an APK

Download one `.apk` from [GitHub Releases](https://github.com/skyrocketingHong/FuyaoKeyboard/releases/latest) (source archives cannot be installed):

| Package | Lite (downloads chip-specific NPU model) | Universal (compiles bundled Qualcomm model on-device) |
| --- | --- | --- |
| Standard `ing.fuyaoskyrocket.keyboard` | **fuyaoLite** | fuyaoUniversal |
| HyperOS `com.baidu.input_mi` | miuiLite | miuiUniversal |

Pick **fuyaoLite** for most phones, including Xiaomi devices that already ship Baidu Input Method for Xiaomi. Only pick **miuiLite** / **miuiUniversal** if you specifically need the `com.baidu.input_mi` package name for HyperOS integration and it does not conflict with a preinstalled keyboard. Both editions support on-demand CPU speech models. Verify downloads against `SHA256SUMS` on the release page; see the [User Guide](docs/GUIDE.md#choosing-an-apk-and-upgrading) for upgrade and signing details.

### First-time setup

1. Open **Fuyao Keyboard** and choose **Download FuyaoRime**, **Import ZIP**, **Import folder**, or **Restore from a backup**.
2. New installations default to the keyboard edition with Hybrid enhancement. To download just the schemas and dictionaries, use Smart input or turn off Wanxiang in Traditional input. Import FuyaoKeyboardLM separately as described in the [user guide](docs/GUIDE.md#input-model).
3. Follow the prompts to enable and select **Fuyao Keyboard** in Android's input method settings.

User Rime configuration files live in `Android/data/<package>/files/data/rime`.

Choose the signed Release APK for your ABI or the `universal` APK for all four ABIs. Supported architectures are `arm64-v8a`, `armeabi-v7a`, `x86` and `x86_64`. The `fuyaoUniversal` and `miuiUniversal` flavors refer to model delivery. Qualcomm acceleration requires a supported arm64 device. Other architectures use the CPU. Beta uses a separate signing key and the `.beta` application ID suffix. It appears as **Fuyao Keyboard Beta** and can coexist with the release app. Enable its input method separately. Beta supports debugging and includes a BETA ribbon and crash reports.

### Build from source

Place FuyaoUI 27.2.1 next to this checkout and use the commit pinned by `ref` in the FuyaoUI checkout step of the [Android workflow](.github/workflows/ci.yml). Publish local Maven artifacts before the first build and after library changes. Skip the publishing step if the artifacts already exist. To use a custom location, pass `-PfuyaoRepository=<repository URI>` to the app build.

Start at the repository root and run subsequent app builds inside `Android/`.

```sh
(cd ../FuyaoUI && ./gradlew :core:publishReleasePublicationToStagingRepository :ui:publishReleasePublicationToStagingRepository :liquidglass:publishReleasePublicationToStagingRepository :alwave:publishReleasePublicationToStagingRepository)
cd Android
./gradlew :app:assembleFuyaoLiteDebug :app:assembleFuyaoLiteRelease
```

A fresh checkout builds the Lite edition with CPU voice support (`./gradlew :app:assembleFuyaoRelease :app:assembleMiuiRelease` builds all available Release APKs). For Qualcomm QNN NPU staging, signing setup (`signing.properties`), unit tests, and the tag-based release workflow, see the [Build & Release Guide](docs/BUILD.md).

## Architecture and Project Structure

- **App and UI**: Kotlin 2.4 on Android 17 (API 37). Settings and setup use Jetpack Compose and [Miuix 0.9.5-rc06](https://github.com/compose-miuix-ui/miuix/tree/v0.9.5-rc06). Classic, Gboard Pro, and Apple renderers live in separate Android library modules that share the toolbar, candidate strip, and panels. Translucent keyboards combine regional blur, a tinted gradient, and an original AGSL edge effect.
- **Input and voice engines**: `libfuyao-rime.so` (C++17 and JNI) statically links prebuilt [librime](https://github.com/rime/librime) 1.16.1 with Lua, OpenCC, LevelDB, marisa, yaml-cpp, and glog, with key events, candidates, deployment, and sync serialized in Kotlin. Offline speech runs on demand in an isolated non-exported `:inference` worker process.
- **System integration**: HyperOS bottom-bar coloring, native keyboard haptics, and RichTap use reflection when supported and fall back to public Android APIs.

```text
Android/app/src/main/java/ing/fuyaoskyrocket/keyboard/
├── core/           Rime engine API, event models, and lifecycle management
├── daemon/         Serialized Rime runtime daemon and connection dispatch
├── input/          IME service (KeyboardService), keyboard views, gestures, and remote input
├── rime/           Rime JNI wrapper, schema management, online updater, and dictionary backup
├── data/           Themes, clipboard, emoji lists, haptics, and preference storage
├── hyperos/        HyperOS bottom bar, native haptics, and RichTap
└── ui/             Compose + Miuix settings screens, live preview, and setup flow
Android/app/src/main/cpp/
├── rimejni/        librime JNI bridge and native logging
├── prebuilt/       Prebuilt librime and third-party static libraries
└── rime/           Shared defaults and Prelude punctuation, symbols, and key bindings
Android/skins/              Shared geometry plus separate Classic, Gboard Pro, and Apple renderers
Android/voice-native/       sherpa-onnx JNI source, reproducible build script, and QAIRT staging
Android/app/src/voice/      Offline diagnostic clip and voice license notices
Android/store/              Android store icon
Android/build-logic/        Gradle convention plugins and version definitions
Android/codegen/            KSP code generation for key mappings
Android/tools/              Release helper, emoji locale builder, and Gboard Pro table extractor
docs/                       User guide, build guide, icons, and preview image
../FuyaoUI/                 Settings, navigation and the Kotlin ALWave spectrum
```

## Related Documentation

- [Apple builds and acceptance](apple/BUILD.md) — Build and configure the iPhone and iPad keyboard extension and Mac input method. See the [platform plan](apple/PLAN.md).
- [User Guide](docs/GUIDE.md) — APK selection and upgrades, Rime config updates, skins and fonts, gestures, symbols and online emoji fonts, offline dictation, haptics and HyperOS diagnostics, and desktop dictionary sync.
- [Build & Release Guide](docs/BUILD.md) — Build variants, signing setup, Qualcomm QNN NPU staging, JNI rebuilds, tests, and tag-based release publishing.
- [Changelog](CHANGELOG.md) — Version history and net changes.

## Upstream and Acknowledgements

- [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android) (baseline revision `0f4ef1d5`) and [fcitx5-android/prebuilt](https://github.com/fcitx5-android/prebuilt/tree/3f987c60ae1485a7b2a2cf7db301726af4700f29): Android IME frontend foundation and prebuilt native libraries.
- [librime](https://github.com/rime/librime): Core input method engine.
- [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime): Online configuration update source and FuyaoKey v2 layout reference.
- [Miuix](https://github.com/compose-miuix-ui/miuix/tree/v0.9.5-rc06): Settings components and glass app bars.
- [Noto Emoji](https://github.com/google/fonts/tree/main/ofl/notoemoji): Optional monochrome emoji font.
- [Gboard Pro (`3e352b84`)](https://github.com/smartworldarafath/Gboard_Pro/tree/3e352b84eda5d5f50a05cea1da43af9150837db1) by Arafath Rahman ([GPL-3.0](https://github.com/smartworldarafath/Gboard_Pro/blob/3e352b84eda5d5f50a05cea1da43af9150837db1/LICENSE)): Color, keycap, and toolbar motion parameters extracted into a Kotlin data table via [Android/tools/extract-gboard-pro.py](Android/tools/extract-gboard-pro.py). FuyaoKeyboard draws the skin locally without installing or patching Gboard.
- Chinese noun index derived from [jieba 0.42.1](https://github.com/fxsjy/jieba/tree/v0.42.1) ([MIT](Android/app/src/main/res/raw/clipboard_nouns_license.txt)) for offline clipboard segmentation.
- [Material Symbols Rounded](https://github.com/google/material-design-icons) by Google LLC ([Apache 2.0](https://github.com/google/material-design-icons/blob/master/LICENSE)), converted to Android vectors for keyboard and app controls.
- Gboard 18.8.3 (keycap and palette references) and [GKME RichTap notes](https://github.com/RobertPiers/gkme-controller-mouse/blob/main/docs/richtap-hd-vibration.md) (optional HyperOS haptics documentation).
- Voice and archive components: [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) (Apache-2.0), [sherpa-onnx 2.0.3](https://github.com/k2-fsa/sherpa-onnx/tree/v2.0.3) (Apache-2.0), [ONNX Runtime 1.28.2](https://github.com/microsoft/onnxruntime/tree/v1.28.2) and [Silero VAD](https://github.com/snakers4/silero-vad) (MIT), [SenseVoice-Small](https://huggingface.co/FunAudioLLM/SenseVoiceSmall) (FunASR Model License 1.1), optional Qualcomm QAIRT (AI Stack License), and [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/b86fbe352684f90484d842d272a73d78c0f9739c/LICENSE) (MIT, porting [apple-like-waves](https://github.com/kmgcc/apple-like-waves)).

See [bundled voice notices](Android/app/src/voice/assets/voice/licenses/) for speech dependency and recording attribution, and **About → Projects and resources** in the app for additional third-party licenses.

## License

Licensed under the [GNU Lesser General Public License v2.1 or later (LGPL-2.1-or-later)](LICENSE).

## AI-Assisted Development

This project was developed with assistance from generative AI.

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
