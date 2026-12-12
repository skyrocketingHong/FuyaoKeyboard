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
- 可切换经典、Gboard · Material 3 和 HyperOS 高级材质。诊断页显示 HyperOS 能力、最近的材质请求和降级原因。
- 界面语言和 Rime 方案可独立设置。长按变体和横屏数字布局参考 FuyaoKey v2。

## 构建与使用

构建需要 Android SDK 37.1、Build Tools 37.0.0、NDK `28.2.13676358`、CMake `3.31.6`、Extra CMake Modules 和 GNU gettext。Gradle Wrapper 使用 Gradle 9.9.3。构建所需的原生源码和预编译库随项目源码提供。在仓库根目录构建标准 `arm64-v8a` Release。

```sh
./gradlew :app:assembleFuyaoRelease
```

APK 位于 `app/build/outputs/apk/fuyao/release/`。可按 `signing.properties.example` 配置正式签名。未配置正式签名时，本机构建的 Release 使用开发证书。需要 HyperOS 专用包时，运行 `./gradlew :app:assembleMiuiRelease`，该变体使用小米版百度输入法的包名 `com.baidu.input_mi`。设备已预装同包名应用时请使用标准版。底栏和系统材质是否生效由 HyperOS 决定。

在 Android 17 或更高版本的设备上启用并选择 Fuyao Keyboard。打开「Rime → 检查更新」，选择「更新」即可首次安装 FuyaoRime。用户配置目录为 `Android/data/<包名>/files/data/rime`。

## Rime 词库备份与恢复

1. 在设置首页打开「Rime 词库备份」，为手机设置一个独立名称，例如“我的手机”。保存后会写入本机 `installation.yaml` 的 `installation_id`。每台设备使用不同名称。
2. 在电脑上运行 Rime 的「同步用户资料」。把同步目录内的一个或多个设备文件夹一起压缩成 ZIP，将扩展名改为 `.fuyaokeyboardbackup`。压缩包顶层直接放设备文件夹，例如 `电脑 A/fuyao_rime.userdb.txt`。保留其他设备原有的文件夹。
3. 在 Android 文件管理器打开该文件，或在「Rime 词库备份」中选择「打开备份文件」。确认文件名和本机名称后，点击「合并并分享」。应用校验归档，将各设备的 `*.userdb.txt` 交给 Rime 合并，沿用本机方案、配置和设备标识。若要安装输入方案，请使用「Rime → 检查更新」。
4. 合并完成后，Rime 生成本机最新同步快照，应用自动打开 Android 分享面板。把新文件发回电脑，用 ZIP 工具解压到电脑的 Rime 同步目录，使“我的手机”文件夹与“电脑 A”并列。在电脑上再执行一次「同步用户资料」，即可合并手机上的新词与词频。

回传文件只包含本机同步目录中的用户词库快照、YAML 和文本配置。要单独导出最新资料，点「备份并分享」。如果已经合并成功但导出失败，重新导出即可。分享取消后，仍可在本页点「再次分享」。应用会在合并前备份涉及的本地用户词库，合并失败时回滚，进程意外退出后在下次启动时恢复。

## 键盘与远程输入

- 经典、Gboard · Material 3 和 HyperOS 材质分别提供对应的选项。经典和 Gboard 可开启顶部圆角。Gboard 支持动态取色、16 套固定配色和按键边框。HyperOS 可设置模糊半径、面板不透明度及上角半径，实际效果取决于系统支持。
- 在「虚拟键盘」选择「FuyaoKey · 上下划」可启用元书 v2 的上下划键位。已有的手势偏好会保留。
- 在「Rime」中可删除内置方案，也可通过「恢复内置方案」找回。删除操作保留个人词库、补丁和其他方案引用的反查数据。
- 若 UU 远程中无法上屏，先在手机本地文本框测试，再打开「数据与高级设置 → 远程输入兼容模式」并重新聚焦远程输入框。分别测试英文字母和中文候选。此模式对所有应用的新输入会话生效，测试完成后可关闭。
- 在「开发者 → 实时日志」导出日志，查找 `RemoteInput`。其中 `keyEvent` 表示按键事件，`commitText` 表示提交文字。`accepted=false` 表示本地输入连接拒绝请求。若为 `true` 但远程电脑仍无文字，检查 UU 客户端的输入转发和远端输入法。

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
