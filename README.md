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
- Choose Classic, dynamic Material 3, or a translucent HyperOS skin. The diagnostics screen shows available HyperOS capabilities and the last applied material.
- Choose an app language independently of the active Rime schema. FuyaoKey v2 informs the long-press variants and landscape number layout.

## Build and use

Use Android SDK 37.1, Build Tools 37.0.0, NDK `28.2.13676358`, CMake `3.31.6`, Extra CMake Modules, and GNU gettext. The Gradle wrapper selects Gradle 9.9.3. The checkout includes the native sources and prebuilt libraries needed to build the app. Build the standard `arm64-v8a` Release from the repository root.

```sh
./gradlew :app:assembleFuyaoRelease
```

The APK is written to `app/build/outputs/apk/fuyao/release/`. Use `signing.properties.example` to set up private release signing. Without a release signing configuration, local Release builds use the development certificate. For the optional HyperOS identity build, run `./gradlew :app:assembleMiuiRelease`. It uses `com.baidu.input_mi`, the package name of the Xiaomi edition of Baidu Input Method. Use the standard build on devices where that package is preinstalled. HyperOS determines whether the bottom bar and system material are available.

On an Android 17 or later device, enable Fuyao Keyboard and choose it as the input method. Open **Rime → Check for updates** and select **Update** for the first FuyaoRime installation. The user configuration lives in `Android/data/<package>/files/data/rime`.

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
