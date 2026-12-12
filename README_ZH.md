<p align="center">
  <a href="README.md">English</a> | 简体中文
</p>

<h1 align="center">FuyaoKeyboard</h1>

<p align="center">
  以 Rime 为唯一输入引擎的个人安卓输入法，基于 fcitx5-android 派生
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-LGPL--2.1--or--later-blue" alt="LGPL-2.1-or-later 许可证"></a>
</p>

FuyaoKeyboard 是基于 fcitx5-android 派生的个人安卓输入法，支持 Android 17 及更高版本。APK 内置 Rime，保留美式键盘布局用于直接输入拉丁字符。

## 功能

- 在 Rime 管理页浏览方案、调整顺序、切换当前方案和编辑配置文件，并查看部署状态与日志。
- 安装和更新 [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime)。更新器优先选用匹配的增量包，也支持其他使用日期标签的 GitHub 发布源，以及本地 ZIP 或文件夹导入。更新保留安装信息和个人词库。
- 可切换 Classic、动态 Material 3 和 HyperOS 半透明皮肤。诊断页显示 HyperOS 能力及最近实际应用的材质。
- 界面语言和 Rime 方案可独立设置。长按变体和横屏数字布局参考 FuyaoKey v2。

## 构建与使用

构建需要 Android SDK 37.1、Build Tools 37.0.0、NDK `28.2.13676358`、CMake `3.31.6`、Extra CMake Modules 和 GNU gettext。Gradle Wrapper 使用 Gradle 9.9.3。构建所需的原生源码和预编译库随项目源码提供。在仓库根目录构建标准 `arm64-v8a` Release。

```sh
./gradlew :app:assembleFuyaoRelease
```

APK 位于 `app/build/outputs/apk/fuyao/release/`。可按 `signing.properties.example` 配置正式签名。未配置正式签名时，本机构建的 Release 使用开发证书。需要 HyperOS 专用包时，运行 `./gradlew :app:assembleMiuiRelease`，该变体使用小米版百度输入法的包名 `com.baidu.input_mi`。设备已预装同包名应用时请使用标准版。底栏和系统材质是否生效由 HyperOS 决定。

在 Android 17 或更高版本的设备上启用并选择 Fuyao Keyboard。打开「Rime → 检查更新」，选择「更新」即可首次安装 FuyaoRime。用户配置目录为 `Android/data/<包名>/files/data/rime`。

## 项目结构

- `app/` 包含键盘、设置、Rime 管理和更新器，以及内置的 Rime 原生组件。
- `lib/fcitx5/` 打包 fcitx5 核心及应用需要的原生依赖。
- `build-logic/` 保存共享构建规则。设计与验证进度见[实施方案](docs/PLAN.md)。

## 上游

本项目基于 [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android) 的 `0f4ef1d5` 派生，保留原许可证和版权声明。本地参考源码及旧历史归档统一放在 Git 忽略的 `reference/` 目录。

## 许可证

[GNU 宽通用公共许可证第 2.1 版或更新版本](LICENSE)。

## AI 辅助开发

本项目在开发过程中使用生成式 AI 协助编码。

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
