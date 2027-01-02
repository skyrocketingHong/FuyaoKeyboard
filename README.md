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
  Android keyboard with native and Rime input profiles, optional on-device prediction, customizable skins and offline dictation. iOS, iPadOS and macOS editions are in development.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-17%2B-3DDC84?logo=android&amp;logoColor=white" alt="Android 17+">
  <img src="https://img.shields.io/badge/iOS%20%2F%20iPadOS-27%2B%20(In%20Dev)-555555?logo=apple&amp;logoColor=white" alt="iOS / iPadOS 27+ (In Development)">
  <img src="https://img.shields.io/badge/macOS-27%2B%20(In%20Dev)-555555?logo=apple&amp;logoColor=white" alt="macOS 27+ (In Development)">
  <img src="https://img.shields.io/badge/Engine-librime%201.16.1%20%2F%201.18-4F6B00" alt="librime 1.16.1 / 1.18">
  <img src="https://img.shields.io/badge/version-27.3.4-blue" alt="Version 27.3.4">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-LGPL--2.1--or--later-blue" alt="LGPL-2.1-or-later license"></a>
</p>

> [!NOTE]
> This project is built and maintained for personal use. The source code is open for reference and learning only; **external feature requests, adaptation requests, or custom requirements are not accepted**.

FuyaoKeyboard is a personal keyboard for Android 17 and later. It builds on the fcitx5-android frontend and offers two engines in one Android input method. The native engine uses an independent offline dictionary. Rime uses the embedded `librime` 1.16.1. Both types of profiles can coexist and you can switch between them on the keyboard. Native **iOS, iPadOS and macOS** editions are in development.

## Features

### Android (current source)

- **Native and Rime profiles** — The native engine indexes Rime-format tables locally and works without a Rime deployment or prediction model. Add dictionaries for Mandarin Pinyin, Flypy, 9-key, Cantonese Jyutping, Japanese Romaji or English. Pinyin displays syllable boundaries automatically (`shide` appears as `shi de`). It supports explicit boundaries, abbreviations, fuzzy matching, mixed Chinese and English, and tap-to-accept corrections. Rime profiles use their own configuration, dictionaries and scripts.
- **One profile list** — Under **Input profiles**, drag the handles to reorder profiles, tap for details or hold to disable or confirm deletion. Disabling preserves preferences. Deleting clears that profile’s settings. Both keep the dictionary and shared Rime files. Use **Add input profile** to re-enable a profile or add a deleted one afresh. Keep at least one working profile enabled.
- **Language and layout** — Assign each native or Rime profile a BCP 47 language tag such as `zh-Hans-CN` and a QWERTY or 9-key layout. The language picker shows regional flags, and date formats follow the app language. The keypad shows letter groups from `ABC` to `WXYZ`. Native Pinyin and Rime T9 take digit codes directly. For other alphabetic profiles, tap a group and choose a letter. Numeric fields and `123` keep the number pad. Preview all three layouts under **Keyboard appearance → Fonts and labels**.
- **Per-profile prediction** — FuyaoKeyboardLM currently supports Simplified Chinese only. Enable candidate ranking and post-commit prediction independently. Rime ranking only reorders existing candidates. Turn both options off to keep Rime output intact. Native Mandarin Pinyin can also expand spelling paths. Formats 4–6 support CPU, Vulkan and Qualcomm QNN HTP. Personal learning is off by default.
- **Dictionaries by language** — In [**Dictionaries**](docs/GUIDE.md#manage-dictionaries-by-language), type a trusted direct HTTPS URL or select a local `.dict.yaml` file or ZIP containing dictionary tables. Enable, prioritize or remove each table independently. Dictionaries added by URL support manual updates and daily checks on unmetered networks. You can roll back to the previous index. Subscription URLs stay on the device.
- **Personal dictionary and input history** — Hold a native candidate to save it or pin it independently. **Personal dictionary** manages manually saved terms. **Input history** contains selections, generated phrases and [records imported from Rime](docs/GUIDE.md#import-rime-selections). Clearing input history keeps [manually saved words](docs/GUIDE.md#manage-your-personal-dictionary-and-input-history).
- **Personal training** — Manual and idle runs start with input history, then use local Rime frequencies when available. Training keeps the higher frequency for each word in a language. Repeated imports do not create extra training events.
- **Offline conversions** — Native Simplified Chinese profiles can suggest formats for numbers, currency, fractions, dates, lunar dates, units and calculations. The **Convert** tool handles selections, compositions, expressions and character component searches.
- **In-app config updates, encrypted backup, and cross-device sync**: Update [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime) directly from the app (including standalone keyboard editions and incremental diff packages), or import other date-tagged GitHub releases and local ZIPs/folders. Updates keep `installation.yaml` and user dictionaries and roll back on failure. Transfer settings, Rime snapshots, learning data, phrases, and clipboard history across editions via encrypted `.fkb` backups, schedule automatic backups, sync via shared folder or HTTPS WebDAV, or merge user dictionaries with desktop Rime using `.fuyaokeyboardbackup` archives.
- **Classic, Gboard Pro, and Apple skins with unified backdrop**: All three skins share the same letter and number layouts, touch targets, and gestures while saving independent colors, blur, opacity, and corner radius. Classic keeps Fcitx5 key faces; Gboard Pro offers Material 3 Expressive, Liquid Glass, Glassmorphism, and Nothing styles; Apple brings an iOS-style layout and glass look. One continuous solid, image, or translucent backdrop (local blur, tinted gradient, and AGSL edge effect) extends seamlessly through the system and custom bottom bars across keys, candidates, quick settings, emoji, clipboard, and voice panels.
- **Landscape layouts and pull-down quick settings** let you switch between a full-width keyboard, a floating keyboard with a three-dot handle and a split keyboard with an empty center, a number pad or a continuous background. Swipe down on the toolbar for an icon grid of tools, switches and active Rime schema options. Quick settings share the toolbar button catalog, icon choices and app language.
- **System fonts, 38-category symbols, and online emoji fonts**: Supports Android system fonts with an optional local TTF/OTF/TTC fallback font used only for missing glyphs. Tap `#+=` for a borderless 38-category offline symbol library (covering punctuation, math, phonetics, CJK radicals, and full Japanese kana), with missing glyphs shown by Unicode code point. Download monochrome Noto Emoji, Google Noto 3D Emoji, or Apple Color Emoji and update the Unicode emoji list in-app. Pickers and Split text reuse the center of the custom bottom bar when space permits.
- **Everyday gestures, reversible swipe deletion, and smart clipboard**: Secondary labels, long-press symbols, and the landscape number row draw from FuyaoKey v2, paired with swipe-up shortcuts, swipe-down copy/paste on selected text, spacebar cursor movement, and a custom bottom-bar globe key. Slide inward from Backspace along a ruler to select text by word or character before releasing to delete, or slide back to shrink/cancel; tapping Backspace when predictions are visible dismisses suggestions first without deleting text. Paste full clipboard entries or use **Split text** to multi-select links, email addresses, numbers, and Chinese words offline (skipping sensitive entries).
- **Offline voice dictation**: Runs SenseVoice-Small INT8 on Qualcomm QNN HTP (NPU) or ONNX Runtime CPU to recognize Mandarin, Cantonese, English, Japanese, and Korean on-device. Hold Space to speak, review speech in a confirmation panel, or turn on live dictation to keep typing and picking candidates while talking, paired with an [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/b86fbe352684f90484d842d272a73d78c0f9739c/README.md) live spectrum. Audio and transcripts stay on your device; password and private fields are excluded.
- **Key feedback, HyperOS support, and remote input**: Automatically selects HyperOS keyboard presets or Android system haptics (with optional RichTap profiles and per-event strength where supported), adapts to the HyperOS bottom bar and blur backdrop, follows Android's per-app language independently of your active input profile, and defaults remote desktop compatibility to UU Remote.

### iOS, iPadOS, and macOS (In Development)

Native Apple platform editions targeting **iOS 27+**, **iPadOS 27+**, and **macOS 27+** (Apple silicon / arm64, Swift 6) are under active development and have not yet been formally released.

- **Shared Swift core**: Embeds `librime` 1.18 via `RimeKit` and `KeyboardCore`, sharing keyboard catalogs, offline conversion rules, and prediction/ranking logic with Android. Supports Traditional / Smart / Hybrid input modes, Core ML `FuyaoKeyboardLM` (Formats 4–6, including V6.1 and V7 preview), optional Apple Intelligence (Foundation Models), signed dynamic dictionaries, encrypted `.fkb` backup/restore, folder and WebDAV sync, and on-device personal learning. Uses system Dictation by default.
- **iPhone and iPad (`FuyaoKeyboard` + `FuyaoKeyboardExtension`)**: Follows the native iOS 27 / iPadOS 27 keyboard aesthetic across iPhone portrait/landscape and iPad full-size, split, and system floating layouts, bringing FuyaoKey v2 symbols and gestures, reversible backspace swipe previews, 38-category symbols and emoji search, clipboard/phrases, and SwiftUI settings.
- **Mac (`FuyaoKeyboardMac` + `FuyaoInputMethod`)**: Native InputMethodKit input method and SwiftUI Settings app with:
  - **Customizable candidate panel**: Compact horizontal, paged horizontal, and vertical layouts with animated grid expansion, Pinyin/radical/stroke/emoji/component filters, keyboard navigation, independent light/dark palettes, ordered installed-font fallback, and a live preview shared with the input method.
  - **Typing and per-app switching**: Standalone Shift tap to toggle Chinese and direct English input, per-app input source switching and locking with animated status indicators (inspired by Input Source Pro), searchable settings (`⌘F`), drag-and-drop imports, searchable personal dictionary, and native clipboard/phrases management.
  - **Native Rime folder sync**: Share a Rime sync folder with Squirrel or other desktop Rime clients by device name (`installation_id`), with optional passphrase-encrypted personal learning and ranking model sync.

See the [Apple Platform Plan](apple/PLAN.md) and [Apple Builds & Acceptance Guide](apple/BUILD.md) for current architecture, local unsigned build steps, and acceptance status.

## Preview

<p align="center">
  <img src="docs/keyboard-preview.jpg" width="600" alt="FuyaoKeyboard with a translucent QWERTY layout, a toolbar above the keys, and language and microphone buttons below" />
</p>

## Requirements

- **Android device**: Android 17 (API 37) or later.
- **Building Android from source**: Android SDK platforms 37.0 and 37.2, Build Tools 37.0.0, NDK `28.2.13676358`, and CMake `3.31.6`. The repository includes the Gradle 9.9.3 wrapper and prebuilt native static libraries, so no Git submodules are required.
- **Apple platforms (In Development)**: iOS 27+, iPadOS 27+, and macOS 27+ on Apple silicon / arm64; building from source requires Xcode 27.2, Swift 6.4, the 27.2 SDKs, and Python 3.11+ (see [Apple Builds & Acceptance](apple/BUILD.md)).

## Quick Start

### Install an APK

Download one `.apk` from [GitHub Releases](https://github.com/skyrocketingHong/FuyaoKeyboard/releases/latest) (source archives cannot be installed):

| Package | Lite (downloads chip-specific NPU model) | Universal (compiles bundled Qualcomm model on-device) |
| --- | --- | --- |
| Standard `ing.fuyaoskyrocket.keyboard` | **fuyaoLite** | fuyaoUniversal |
| HyperOS `com.baidu.input_mi` | miuiLite | miuiUniversal |

Pick **fuyaoLite** for most phones, including Xiaomi devices that already ship Baidu Input Method for Xiaomi. Only pick **miuiLite** / **miuiUniversal** if you specifically need the `com.baidu.input_mi` package name for HyperOS integration and it does not conflict with a preinstalled keyboard. Both editions support on-demand CPU speech models. Verify downloads against `SHA256SUMS` on the release page; see the [User Guide](docs/GUIDE.md#choosing-an-apk-and-upgrading) for upgrade and signing details.

### First-time setup

1. Open **Fuyao Keyboard** and choose **Download Rime Dict → Add dictionary**. Choose the language, enter a direct HTTPS URL and an optional name, then tap **Download and save**, or tap **Import offline dictionary** for a local file. You can also choose **Import Rime schema** to install FuyaoRime, import a Rime configuration ZIP or folder, or restore a backup containing usable dictionaries or schemas. The APK contains no native input dictionaries or prediction models. Online FuyaoRime setup defaults to the Full edition and also offers the Keyboard edition.
2. Enable and select the installed edition in Android settings. Open **Input profiles → Add input profile** to add a native or Rime profile. Choose its language and keyboard layout separately in the profile details. To update, deploy or sync schemas, open **Rime resources** on the main **Input profiles** page. The FuyaoRime full Pinyin profile contains the Wanxiang switch.
3. Choose a default under **Input profiles → Switching preferences**. A saved app choice takes priority, followed by the last-used profile and then the default. Setting the default preserves your current selection. To switch immediately, tap **Use this profile** in the profile details. See [Manage input profiles](docs/GUIDE.md#manage-input-profiles).
4. For optional prediction, import an Android model under **Input model** on the home screen and choose its features in a Simplified Chinese profile. Current Android Release and Beta builds both accept the **V7-02 step 1000 preview** (`7.0.0-preview.2`) with the verified manifest fingerprint. Other models marked `debugOnly` still require Beta. See [Input model](docs/GUIDE.md#input-model).

**Upgrading Android** — The keyboard no longer loads, imports or restores legacy `.fydict` files or dynamic `knowledge.zip` packages. Add Rime-format tables again for each language. Personal entries, input history and original Rime data are preserved.

User Rime configuration files live in `Android/data/<package>/files/data/rime`.

Choose the signed Release APK for your ABI or the `universal` APK for all four ABIs. Supported architectures are `arm64-v8a`, `armeabi-v7a`, `x86` and `x86_64`. The `fuyaoUniversal` and `miuiUniversal` flavors refer to model delivery. Qualcomm acceleration requires a supported arm64 device. Other architectures use the CPU. Beta uses a separate signing key and the `.beta` application ID suffix. It appears as **Fuyao Keyboard Beta** and can coexist with the release app. Enable its input method separately. Beta supports debugging and includes a BETA ribbon and crash reports.

### Build from source

Place FuyaoUI 27.2.1 next to this checkout and use the commit pinned by `ref` in the FuyaoUI checkout step of the [Android workflow](.github/workflows/ci.yml). Publish local Maven artifacts before the first build and after library changes. Skip the publishing step if the artifacts already exist. To use a custom location, pass `-PfuyaoRepository=<repository URI>` to the app build.

Start at the repository root and run subsequent app builds inside `android/`.

```sh
(cd ../FuyaoUI && ./gradlew :core:publishReleasePublicationToStagingRepository :ui:publishReleasePublicationToStagingRepository :liquidglass:publishReleasePublicationToStagingRepository :alwave:publishReleasePublicationToStagingRepository)
cd android
./gradlew :app:assembleFuyaoLiteDebug :app:assembleFuyaoLiteRelease
```

A fresh checkout builds the Lite edition with CPU voice support (`./gradlew :app:assembleFuyaoRelease :app:assembleMiuiRelease` builds all available Release APKs). For Qualcomm QNN NPU staging, signing setup (`signing.properties`), unit tests, and the tag-based release workflow, see the [Build & Release Guide](docs/BUILD.md).

## Architecture and Project Structure

- **Android app and UI**: Kotlin 2.4 on Android 17 (API 37). Settings and setup use Jetpack Compose and [Miuix 0.9.5-rc06](https://github.com/compose-miuix-ui/miuix/tree/v0.9.5-rc06). Classic, Gboard Pro, and Apple renderers live in separate Android library modules that share the toolbar, candidate strip, and panels. Translucent keyboards combine regional blur, a tinted gradient, and an original AGSL edge effect.
- **Android input and speech engines** — Kotlin routes input to the native decoder or [librime](https://github.com/rime/librime) by profile. `libfuyao-rime.so` connects Rime, Lua and related dependencies through JNI. `libfuyao-conversion.so` provides independent offline conversions and OpenCC. Speech, text inference and hardware projection run on demand in the non-exported `:inference`, `:text_inference` and `:text_projection` processes, respectively.
- **Apple apps and shared core (In Development)**: Swift 6 targeting iOS, iPadOS, and macOS 27+. `apple/Sources/` provides the shared `KeyboardCore` and `RimeKit` modules backed by `librime` 1.18 XCFrameworks, consumed by the iOS/iPadOS app + UIKit keyboard extension and the macOS SwiftUI settings app + InputMethodKit input method.
- **System integration**: HyperOS bottom-bar coloring, native keyboard haptics, and RichTap use reflection when supported and fall back to public Android APIs.

```text
android/app/src/main/java/ing/fuyaoskyrocket/keyboard/
├── core/           Input queue, composition, candidate events and lifecycle management
├── nativeime/      Native offline dictionary, spelling and decoding
├── profiles/       Input profiles, keyboard switch order and profile settings
├── daemon/         Serialized Rime runtime daemon and connection dispatch
├── input/          IME service (KeyboardService), keyboard views, gestures, and remote input
├── lm/             Local prediction models (FuyaoKeyboardLM), ranking, and personalized learning
├── rime/           Rime JNI wrapper, schema management, online updater, and dictionary backup
├── data/           Themes, clipboard, emoji lists, haptics, and preference storage
├── hyperos/        HyperOS bottom bar, native haptics, and RichTap
└── ui/             Compose + Miuix settings screens, live preview, and setup flow
android/app/src/main/cpp/
├── rimejni/        librime JNI bridge and native logging
├── prebuilt/       Prebuilt librime and third-party static libraries
└── rime/           Shared defaults and Prelude punctuation, symbols, and key bindings
android/skins/              Shared geometry plus separate Classic, Gboard Pro, and Apple renderers
android/voice-native/       sherpa-onnx JNI source, reproducible build script, and QAIRT staging
android/app/src/voice/      Offline diagnostic clip and voice license notices
android/store/              Android store icon
android/build-logic/        Gradle convention plugins and version definitions
android/codegen/            KSP code generation for key mappings
android/tools/              Host input replay, release scripts, emoji data and Gboard Pro parameter extraction
apple/                      iOS, iPadOS, and macOS projects, shared Swift core, and native scripts (In Development)
shared/                     Cross-platform keyboard catalogs, conversion rules, and shared test fixtures
docs/                       User guide, build guide, icons, and preview image
../FuyaoUI/                 Settings, navigation and the Kotlin ALWave spectrum
```

## Related Documentation

- [Apple builds and acceptance](apple/BUILD.md) — Build and configure the iPhone and iPad keyboard extension and Mac input method. See the [platform plan](apple/PLAN.md).
- [User Guide](docs/GUIDE.md) — APK selection and upgrades, input profiles, offline dictionaries, Rime updates, model imports, skins and fonts, gestures, symbols and online emoji fonts, offline dictation, haptics and HyperOS diagnostics, and desktop dictionary sync.
- [Native and Rime host replay](android/tools/REPLAY.md) — Compare native Pinyin, Rime, Wanxiang and an optional local model on the same synthetic inputs.
- [Build & Release Guide](docs/BUILD.md) — Build variants, signing setup, Qualcomm QNN NPU staging, JNI rebuilds, tests, and tag-based release publishing.
- [Changelog](CHANGELOG.md) — Version history and net changes.

## Upstream and Acknowledgements

- [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android) (baseline revision `0f4ef1d5`) and [fcitx5-android/prebuilt](https://github.com/fcitx5-android/prebuilt/tree/3f987c60ae1485a7b2a2cf7db301726af4700f29): Android IME frontend foundation and prebuilt native libraries.
- [librime](https://github.com/rime/librime): Core input method engine.
- [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime): Online configuration update source and FuyaoKey v2 layout reference.
- [Miuix](https://github.com/compose-miuix-ui/miuix/tree/v0.9.5-rc06): Settings components and glass app bars.
- [Noto Emoji](https://github.com/google/fonts/tree/main/ofl/notoemoji): Optional monochrome emoji font.
- [Gboard Pro (`3e352b84`)](https://github.com/smartworldarafath/Gboard_Pro/tree/3e352b84eda5d5f50a05cea1da43af9150837db1) by Arafath Rahman ([GPL-3.0](https://github.com/smartworldarafath/Gboard_Pro/blob/3e352b84eda5d5f50a05cea1da43af9150837db1/LICENSE)): Color, keycap, and toolbar motion parameters extracted into a Kotlin data table via [android/tools/extract-gboard-pro.py](android/tools/extract-gboard-pro.py). FuyaoKeyboard draws the skin locally without installing or patching Gboard.
- Chinese noun index derived from [jieba 0.42.1](https://github.com/fxsjy/jieba/tree/v0.42.1) ([MIT](android/app/src/main/res/raw/clipboard_nouns_license.txt)) for offline clipboard segmentation.
- [Material Symbols Rounded](https://github.com/google/material-design-icons) by Google LLC ([Apache 2.0](https://github.com/google/material-design-icons/blob/master/LICENSE)), converted to Android vectors for keyboard and app controls.
- Gboard 18.8.3 (keycap and palette references) and [GKME RichTap notes](https://github.com/RobertPiers/gkme-controller-mouse/blob/main/docs/richtap-hd-vibration.md) (optional HyperOS haptics documentation).
- Voice and archive components: [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) (Apache-2.0), [sherpa-onnx 2.0.3](https://github.com/k2-fsa/sherpa-onnx/tree/v2.0.3) (Apache-2.0), [ONNX Runtime 1.28.2](https://github.com/microsoft/onnxruntime/tree/v1.28.2) and [Silero VAD](https://github.com/snakers4/silero-vad) (MIT), [SenseVoice-Small](https://huggingface.co/FunAudioLLM/SenseVoiceSmall) (FunASR Model License 1.1), optional Qualcomm QAIRT (AI Stack License), and [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/b86fbe352684f90484d842d272a73d78c0f9739c/LICENSE) (MIT, porting [apple-like-waves](https://github.com/kmgcc/apple-like-waves)).
- Apple platform components and references: [Input Source Pro](https://github.com/runjuu/InputSourcePro/tree/9f83badd50526eb3ad43d6a6c52bb270def7bffc) (macOS per-app switching and indicator interaction reference), [SF Giant](https://github.com/edwardsanchez/sf-giant) (SwiftUI settings symbols), and [ZIPFoundation](apple/Notices/ZIPFoundation.txt) (MIT).

See [bundled voice notices](android/app/src/voice/assets/voice/licenses/) for speech dependency and recording attribution, and **About → Projects and resources** in the app for additional third-party licenses.

## License

Licensed under the [GNU Lesser General Public License v2.1 or later (LGPL-2.1-or-later)](LICENSE).

## AI-Assisted Development

This project was developed with assistance from generative AI.

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
