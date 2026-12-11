<p align="center">
  <a href="README_ZH.md">简体中文</a> | English
</p>

<h1 align="center">FuyaoKeyboard</h1>

<p align="center">
  A personal Android keyboard derived from fcitx5-android with Rime as its only input engine
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-LGPL--2.1--or--later-blue" alt="LGPL-2.1-or-later license"></a>
  <img src="https://img.shields.io/badge/status-planning-8A8A8A" alt="Status: planning">
</p>

FuyaoKeyboard is a planned keyboard for Android 17 and later. It derives from [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android), folds the Rime plugin into a single app, and adds schema management, configuration deployment and updates, and a skin switch between Material design and HyperOS translucent material.

**Status: planning.** The repository currently holds the research findings and the implementation plan. No application code has been imported and no installable build exists yet.

## Goals

- Ship one app with Rime as the only input engine, without the separate plugin APK.
- Browse, enable, reorder and switch Rime schemas, and edit configuration files in the app.
- Deploy and update Rime configuration from the app, starting with the [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime) releases.
- Activate the HyperOS keyboard full-screen optimization through an optional package identity build.
- Switch the keyboard skin between Material design and a translucent HyperOS-style material, with automatic fallback.

## Upstream

This project derives from fcitx5-android, which is licensed under LGPL-2.1-or-later. The upstream license, copyright notices and git history are preserved when the code is imported.

## Documentation

- [Implementation plan](docs/PLAN.md) (Simplified Chinese): research findings, architecture, risks and the staged plan.

## License

[GNU Lesser General Public License v2.1 or later](LICENSE).

## AI assistance

This project was developed with assistance from generative AI.

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
