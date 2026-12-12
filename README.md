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
- Choose Classic, Gboard · Material 3 or HyperOS material. Diagnostics show device capabilities, the last material request and any fallback reason.
- Choose an app language independently of the active Rime schema. FuyaoKey v2 informs the long-press variants and landscape number layout.

## Build and use

Use Android SDK 37.1, Build Tools 37.0.0, NDK `28.2.13676358`, and CMake `3.31.6`. The Gradle wrapper selects Gradle 9.9.3. The native build compiles the JNI bridge and logging code, then links the bundled static libraries. No Git submodules are required. Build the standard `arm64-v8a` Release from the repository root.

```sh
./gradlew :app:assembleFuyaoRelease
```

The APK is written to `app/build/outputs/apk/fuyao/release/`. Use `signing.properties.example` to set up private release signing. Without a release signing configuration, local Release builds use the development certificate. For the optional HyperOS identity build, run `./gradlew :app:assembleMiuiRelease`. It uses `com.baidu.input_mi`, the package name of the Xiaomi edition of Baidu Input Method. Use the standard build on devices where that package is preinstalled. HyperOS determines whether the bottom bar and system material are available.

On an Android 17 or later device, enable Fuyao Keyboard and choose it as the input method. Open **Rime → Check for updates** and select **Update** for the first FuyaoRime installation. The user configuration lives in `Android/data/<package>/files/data/rime`.

## Back up and restore Rime dictionaries

1. In **Rime dictionary backup**, give this phone a unique device name. Saving it updates `installation_id` in the local `installation.yaml`. Each device needs its own name.
2. Synchronize user data in desktop Rime. Zip one or more device folders inside its sync directory, then change the extension to `.fuyaokeyboardbackup`. Each device folder sits directly at the archive root, for example `Laptop/fuyao_rime.userdb.txt`. Keep the original device folders on the desktop.
3. Open the file from an Android file manager or choose **Open a backup** inside the app. Check the filename and device name, then tap **Merge and share**. The app validates the archive and asks Rime to merge each device’s `*.userdb.txt` snapshots into the local dictionaries. Local schemas, settings and device identity are preserved. Install input schemas separately through **Rime → Check for updates**.
4. After merging, Rime synchronizes local data and opens the Android Sharesheet. Send the new archive to your desktop and extract it with a ZIP tool into the Rime sync directory. The phone folder should be next to the laptop folder. Synchronize once more on the desktop to merge new words and frequencies.

The outgoing archive contains this device’s dictionary snapshots, YAML and text files from its sync folder. **Back up and share** exports current data independently and can retry an export after a successful merge. Use **Share again** if you dismissed the chooser. The app backs up affected local dictionaries before merging, rolls back failed merges, and restores interrupted operations at startup.

## Keyboard, gestures and haptics

Gboard · Material 3 is the default for new setups, with dynamic color and 22 fixed palettes. Classic retains image themes and key customization. Both have an optional rounded top edge. HyperOS material has controls for blur, opacity and corner radius. If vendor blur is unavailable, the keyboard requests Android 17 regional blur. The fallback uses a translucent tint. The background extends into the gesture area inside the IME window, keeping keys clear of the system handle.

Choose **Virtual keyboard → Shortcuts → FuyaoKey** for Yuanshu v2 gestures. Swipe up on Q for 1, X for a decimal point, or comma for a Chinese period. Swipe down on C to copy or V to paste. Swipe up on Space to select the second candidate on the current page. Horizontal swipes on Space move the cursor. Swipe up on Return to send Enter. Existing swipe preferences are preserved.

Under **Virtual keyboard → Key tap**, enable haptics and choose **Android** or **HyperOS · RichTap**. Android follows the system setting by default. Try both a tap and a long press. Expand **Fine-tune** to adjust duration and amplitude separately. RichTap also accepts frequency in HE units, distinct from hertz. If RichTap is missing or rejects the request, the keyboard uses Android feedback. A zero duration selects system key feedback.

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
- Gboard 18.8.3 supplied geometry, icons, emoji and colors. The optional HyperOS haptics path follows the [GKME RichTap notes](https://github.com/RobertPiers/gkme-controller-mouse/blob/main/docs/richtap-hd-vibration.md). No installed Gboard, GKME or Shizuku app is required. Full research materials remain in the ignored `reference/` directory.
- `build-logic/` manages builds and versions. `codegen/` generates key mappings. See the [implementation plan](docs/PLAN.md) and **About → Projects and resources** for details and links.

## License

[GNU Lesser General Public License v2.1 or later](LICENSE).

## AI assistance

This project was developed with assistance from generative AI.

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
