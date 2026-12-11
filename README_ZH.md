<p align="center">
  <a href="README.md">English</a> | 简体中文
</p>

<h1 align="center">FuyaoKeyboard</h1>

<p align="center">
  以 Rime 为唯一输入引擎的个人安卓输入法，基于 fcitx5-android 派生
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-LGPL--2.1--or--later-blue" alt="LGPL-2.1-or-later 许可证"></a>
  <img src="https://img.shields.io/badge/status-planning-8A8A8A" alt="状态：方案阶段">
</p>

FuyaoKeyboard 是面向 Android 17 及更高版本的输入法，目前处于规划阶段。项目基于 [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android) 派生，把 Rime 插件并入单一应用，并增加方案管理、配置部署与更新，以及 Material 设计与 HyperOS 半透明材质之间的皮肤切换。

**当前状态：方案阶段。** 仓库目前只有调研结论和实施方案，尚未导入应用代码，也没有可安装的构建产物。

## 目标

- 只保留 Rime 一个输入引擎，以单一应用安装，不再依赖独立的插件 APK。
- 在应用内浏览、启用、排序和切换 Rime 方案，并编辑配置文件。
- 在应用内部署和更新 Rime 配置，首批支持 [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime) 的发布包。
- 通过可选的包名构建维度，激活 HyperOS 的键盘全面屏优化。
- 在 Material 设计与 HyperOS 风格的半透明材质之间切换键盘皮肤，并在系统不支持时自动降级。

## 上游

本项目派生自 fcitx5-android，后者采用 LGPL-2.1-or-later 许可证。导入代码时保留上游的许可证、版权声明和 Git 历史。

## 文档

- [实施方案](docs/PLAN.md)：调研结论、总体方案、风险与分阶段计划。

## 许可证

[GNU 宽通用公共许可证第 2.1 版或更新版本](LICENSE)。

## AI 辅助开发

本项目在开发过程中使用生成式 AI 协助编码。

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
