<p align="center">
  <a href="README_ZH.md">简体中文</a> | English
</p>

<h1 align="center">FuyaoKeyboard</h1>

<p align="center">
  A personal Android keyboard derived from fcitx5-android with Rime as its only input engine
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-LGPL--2.1--or--later-blue" alt="LGPL-2.1-or-later license"></a>
</p>

FuyaoKeyboard is a personal Android 17 keyboard derived from fcitx5-android. The keyboard calls prebuilt librime 1.16.1 through JNI. Chinese schemas and direct English input share one local Rime session.

## Features

- Browse Rime schemas, change their order, switch the active schema, and edit configuration files. The Rime screen shows deployment status and logs.
- Install and update [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime). The updater selects a matching incremental package when available, supports other date-tagged GitHub releases, and imports local ZIPs or folders. Updates preserve installation settings and user dictionaries.
- Classic and Gboard (Material 3) remember separate colors. Transparency, extra symbols and the system font are available with both styles.
- Choose an app language independently of the active Rime schema. FuyaoKey v2 informs the long-press variants and landscape number layout.

## Build and use

Use Android SDK 37.2, Build Tools 37.0.0, NDK `28.2.13676358`, and CMake `3.31.6`. The Gradle wrapper selects Gradle 9.9.3. The native build compiles the JNI bridge and logging code, then links the bundled static libraries. No Git submodules are required. Build the standard `arm64-v8a` Release from the repository root.

```sh
./gradlew :app:assembleFuyaoRelease
```

The APK is written to `app/build/outputs/apk/fuyao/release/`. Use `signing.properties.example` to set up private release signing. Without a release signing configuration, local Release builds use the development certificate. For the optional HyperOS identity build, run `./gradlew :app:assembleMiuiRelease`. It uses `com.baidu.input_mi`, the package name of the Xiaomi edition of Baidu Input Method. Use the standard build on devices where that package is preinstalled. HyperOS determines whether the system bottom bar accepts color changes.

On an Android 17 or later device, enable Fuyao Keyboard and choose it as the input method. Open **Rime → Check for updates** and select **Update** for the first FuyaoRime installation. The user configuration lives in `Android/data/<package>/files/data/rime`.

## Back up and restore Rime dictionaries

1. In **Rime dictionary backup**, give this phone a unique device name. Saving it updates `installation_id` in the local `installation.yaml`. Each device needs its own name.
2. Synchronize user data in desktop Rime. Zip one or more device folders inside its sync directory, then change the extension to `.fuyaokeyboardbackup`. Each device folder sits directly at the archive root, for example `Laptop/fuyao_rime.userdb.txt`. Keep the original device folders on the desktop.
3. Open the file from an Android file manager or choose **Open a backup** inside the app. Check the filename and device name, then tap **Merge and share**. The app validates the archive and asks Rime to merge each device’s `*.userdb.txt` snapshots into the local dictionaries. Local schemas, settings and device identity are preserved. Install input schemas separately through **Rime → Check for updates**.
4. After merging, Rime synchronizes local data and opens the Android Sharesheet. Send the new archive to your desktop and extract it with a ZIP tool into the Rime sync directory. The phone folder should be next to the laptop folder. Synchronize once more on the desktop to merge new words and frequencies.

The outgoing archive contains this device’s dictionary snapshots, YAML and text files from its sync folder. **Back up and share** exports current data independently and can retry an export after a successful merge. Use **Share again** if you dismissed the chooser. The app backs up affected local dictionaries before merging, rolls back failed merges, and restores interrupted operations at startup.

## Keyboard settings

The preview stays above the controls on a phone in portrait and beside them on wide screens. It uses the system default wallpaper or a bundled landscape illustration. The app requests no permission to read a personal wallpaper or photo library. Tap the value in a slider row to enter an integer. Correct out-of-range values before confirming.

| Tab | Options |
| --- | --- |
| Theme | Select colors separately for Classic and Gboard (Material 3). Frost is a light and dark palette. Classic supports custom pictures, key shadows, outlines and spacing. |
| Background | Transparent keyboard enables Android 17 regional blur and a Miuix glass rim. Set transparency from 1% to 100% and blur from 1 to 160 dp. Turning transparency off restores an opaque background. Top corners remain adjustable from 0 to 96 dp. |
| Layout | Set portrait and landscape heights and margins separately. Choose 60% to 160% label size. Short keys shrink the glyphs and move hints to corners. System font honors Android locale priority, weight and fallback. |
| Extra symbols | Swipe up on Q for 1, X for a decimal point, or comma for a Chinese period. Swipe down on C to copy selected text or V to paste. Swipe up on Space for the second candidate on the current page or sideways to move the cursor. Swipe up on Return to send Enter. |
| Candidates | Configure the candidate strip, expanded view and hardware-keyboard candidate window. |
| Feedback | Select a haptic engine and preset, try a tap or hold, and adjust duration, amplitude, RichTap frequency and key sounds. |

The left arrow expands or collapses the toolbar. The right button hides the keyboard. The 㞢 symbol identifies Rime. Schema switches show their current states. The IME requests system bottom-bar colors separately and preserves control foregrounds when transparent. If cross-window blur is unavailable, the tint and rim remain. Check the latest request in HyperOS diagnostics under Background.

### Schemas and emoji

Open **Rime** to see enabled schemas in order. Other user schemas, bundled schemas and engine details expand separately. **Batch delete** supports multi-select and select all, with a confirmation list. Keep at least one usable enabled schema. Changes deploy together and roll back on failure. Independent user schema files move to local recovery storage. Dictionaries and patches remain. Restore will not overwrite a same-name file. Uninstalling clears recovery storage, so back up important configurations separately.

In **Emoji and symbols**, select system rendering or monochrome Noto Emoji. Only **Update from Unicode** fetches the [official emoji list](https://www.unicode.org/Public/emoji/latest/emoji-test.txt). Restore the bundled list at any time. The update does not install a system font. New glyphs depend on font coverage. Skin tone variants keep system color rendering. Display style leaves the submitted characters unchanged.

### Key haptics

Android feedback follows the system setting by default. If the optional HyperOS RichTap interface is unavailable or rejects a request, the keyboard tries Android feedback. A zero duration uses system key feedback. Amplitude zero selects default strength. The preview and last keypress show separate requests and parameters. Physical feedback depends on the device. HE frequency uses vendor units.

| Preset | Tap duration and amplitude | Hold duration and amplitude | HE frequency |
| --- | --- | --- | --- |
| Light | 9 ms, 98 | 16 ms, 146 | 63 |
| Soft | 12 ms, 68 | 19 ms, 108 | 50 |
| Crisp | 11 ms, 150 | 20 ms, 192 | 59 |

## Remote input

**Data and advanced settings → Remote input compatibility** automatically targets UU Remote (`com.netease.uuremote`). Upgrades preserve an existing global opt-in as **All apps**. Refocus the editor after changing the mode. It keeps composition on the keyboard, explicitly commits completed text, and prefers key events for single printable ASCII characters in `TYPE_NULL` editors. Password fields and editors that prohibit personalized learning use direct input.

Test Latin characters, Chinese candidates and Enter separately. If only the remote PC misses text, export developer logs and search for `RemoteInput`. An `accepted=true` result confirms local acceptance only. Check forwarding on the remote client. Sensitive editors omit these receipts.

## Project structure and upstream projects

- `app/src/main/java/ing/fuyaoskyrocket/keyboard/` contains the keyboard, settings and Rime management. The Android frontend derives from [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android) revision `0f4ef1d5`. The original IME component remains as a compatibility entry point for upgrades. Its implementation lives in `input/KeyboardService.kt`.
- `app/src/main/cpp/rimejni/` connects key events, candidates, schemas, deployment and sync to [librime](https://github.com/rime/librime). Static libraries in `prebuilt/` come from [fcitx5-android/prebuilt](https://github.com/fcitx5-android/prebuilt/tree/3f987c60ae1485a7b2a2cf7db301726af4700f29) and include Lua, OpenCC, LevelDB, marisa, yaml-cpp and glog. The APK contains `libfuyao-rime.so` and its runtime dependencies.
- `app/src/main/cpp/rime/` includes Luna Pinyin, Stroke, Essay and shared settings. Removing a bundled schema preserves user dictionaries, custom patches and reverse-lookup data needed by other schemas. [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime) supplies optional configuration updates and the Yuanshu v2 layout reference.
- [Miuix 0.9.5-rc06](https://github.com/compose-miuix-ui/miuix/tree/v0.9.5-rc06) supplies settings controls, glass edges and app-bar effects. [Noto Emoji](https://github.com/google/fonts/tree/main/ofl/notoemoji) provides the monochrome style. See **Emoji and symbols** for font and Unicode licenses.
- Gboard 18.8.3 supplied geometry, icons, emoji and colors. The optional HyperOS haptics path follows the [GKME RichTap notes](https://github.com/RobertPiers/gkme-controller-mouse/blob/main/docs/richtap-hd-vibration.md). No installed Gboard, GKME or Shizuku app is required. Full research materials remain in the ignored `reference/` directory.
- `build-logic/` manages builds and versions. `codegen/` generates key mappings. See the [implementation plan](docs/PLAN.md) and **About → Projects and resources** for details and links.

## License

[GNU Lesser General Public License v2.1 or later](LICENSE).

## AI assistance

This project was developed with assistance from generative AI.

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
