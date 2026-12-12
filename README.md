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

FuyaoKeyboard is a personal Android 17 keyboard derived from fcitx5-android. Rime is built into the APK, with the US keyboard layout available for direct Latin input.

## Features

- Browse Rime schemas, change their order, switch the active schema, and edit configuration files. The Rime screen shows deployment status and logs.
- Install and update [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime). The updater selects a matching incremental package when available, supports other date-tagged GitHub releases, and imports local ZIPs or folders. Updates preserve installation settings and user dictionaries.
- Choose Classic, Gboard · Material 3 or HyperOS material. Diagnostics show device capabilities, the last material request and any fallback reason.
- Choose an app language independently of the active Rime schema. FuyaoKey v2 informs the long-press variants and landscape number layout.

## Build and use

Use Android SDK 37.1, Build Tools 37.0.0, NDK `28.2.13676358`, CMake `3.31.6`, Extra CMake Modules, and GNU gettext. The Gradle wrapper selects Gradle 9.9.3. The checkout includes the native sources and prebuilt libraries needed to build the app. Build the standard `arm64-v8a` Release from the repository root.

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

## Keyboard and remote input

- Classic, Gboard · Material 3, and HyperOS material have separate options. Classic and Gboard can use rounded top corners. Gboard includes dynamic color, 16 fixed palettes and a key border switch. HyperOS offers blur radius, panel opacity and top corner radius. Actual blur depends on the device.
- In **Virtual Keyboard**, choose the FuyaoKey swipe option for the up and down gestures from the Yuanshu v2 skin. Previously saved gesture choices are respected.
- Rime lets you remove and restore bundled schemas while keeping user dictionaries, custom patches and reverse-lookup data needed by other schemas.
- If UU Remote fails to insert text, test a local text field first. Enable **Remote input compatibility** in **Data and advanced settings**, then refocus the remote field. Test Latin keys and Chinese candidates separately. The switch applies to new editor sessions in all apps and can be turned off after testing.
- Export the developer logs and search for `RemoteInput`. The `keyEvent` and `commitText` routes send key events and committed text respectively. If `accepted=false`, the local connection rejected the request. If it reports `true` and the remote PC shows nothing, check input forwarding in UU and the input method on the PC.

## Project structure

- `app/` contains the keyboard, settings, Rime management and updater, and bundled native Rime addon.
- `lib/fcitx5/` packages the fcitx5 core and the native dependencies needed by the app.
- `build-logic/` holds the shared build configuration. See the [implementation plan](docs/PLAN.md) for design and verification status.

## Upstream

The project derives from [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android) at `0f4ef1d5`. The original license and copyright notices are preserved. Local research copies and the archived history live under the ignored `reference/` directory.

## License

[GNU Lesser General Public License v2.1 or later](LICENSE).

## AI assistance

This project was developed with assistance from generative AI.

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
