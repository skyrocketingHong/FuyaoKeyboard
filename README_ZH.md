<p align="center">
  <a href="README.md">English</a> | 简体中文
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/icon_dark_512.png" />
    <source media="(prefers-color-scheme: light)" srcset="docs/icon_light_512.png" />
    <img src="docs/icon_light_512.png" width="128" height="128" alt="FuyaoKeyboard 图标" />
  </picture>
</p>

<h1 align="center">FuyaoKeyboard</h1>

<p align="center">
  基于 fcitx5-android 的个人安卓 Rime 输入法，内置引擎、三套皮肤与离线语音听写。
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-17%2B-3DDC84?logo=android&amp;logoColor=white" alt="Android 17 及以上">
  <img src="https://img.shields.io/badge/Engine-librime%201.16.1-4F6B00" alt="librime 1.16.1">
  <img src="https://img.shields.io/badge/version-27.3.4-blue" alt="版本 27.3.4">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-LGPL--2.1--or--later-blue" alt="LGPL-2.1-or-later 许可证"></a>
</p>

FuyaoKeyboard 是一款面向 Android 17 及以上设备的个人输入法，沿用 fcitx5-android 的安卓前端，并把预编译的 `librime` 1.16.1 直接编译进应用里，不用再单独装 Rime 插件包。日常打字、Rime 方案管理、应用内更新配置、跨设备词库合并、键盘换肤和离线语音听写都整合在同一个 APK 中。

## 主要特性

- **内置 Rime 引擎与方案管理**：中文输入方案和英文直输共用同一个本地 Rime 会话。应用内可直接启用、排序、切换或批量管理方案，编辑 YAML 配置文件并查看部署日志。APK 不预装输入方案和词典，删除独立方案时会保留个人词库和补丁。
- **直接输入数字和单位**。输入“一点五倍速”可选 `1.5倍速`，输入“两百块”可选 `200块钱`、`贰佰元整` 或 `¥200.00`。转换在本机完成，支持完整中文候选和选中文字，切换输入方案后仍可使用工具栏的“转换”。
- **应用内更新配置与词库合并**：内置更新器可直接安装和更新 [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime)（有匹配的增量包时优先拉取增量包），也兼容其他带日期标签的 GitHub Release 源和本地 ZIP 或文件夹导入。更新会保留设备标识（`installation.yaml`）和个人词库，失败时自动回滚。还支持用 `.fuyaokeyboardbackup` 归档与电脑端 Rime 双向合并用户词库。
- **经典、Gboard Pro 与 Apple 三套皮肤**：三套皮肤共用相同的字母和数字键位、触控区和手势，但各自独立保存配色、模糊、透明度和圆角。经典沿用 Fcitx5 键面，Gboard Pro 提供 Material 3 Expressive、液态玻璃、磨砂玻璃和 Nothing 黑红四种外观，Apple 提供 iOS 风格的键位和玻璃质感。工具栏、候选条、预输入框和横竖屏高度都带实时预览。
- **系统字体、38 类离线符号与在线表情字体**：支持使用系统字体，并可导入本地 TTF、OTF 或 TTC 文件专门补全系统缺字。点按 `#+=` 可打开 38 个分类的无框离线符号库（覆盖标点、数学、音标、汉字部首和完整日文假名），缺字时显示 Unicode 码位且点选仍输入原字符。应用内可按需下载单色 Noto Emoji、Google Noto 3D Emoji 或 Apple Color Emoji，并更新 Unicode 表情清单。
- **实用手势与剪贴板分词**：字母副键、长按符号和横屏数字布局参考 FuyaoKey v2，支持上划输入符号、选中文本后下划复制或粘贴、空格滑动移光标，以及自绘底栏地球键（单击循环切换已启用方案和英文直输，长按从列表选择）。剪贴板可直接粘贴原文，也能在本机拆分链接、邮箱、数字和中文词语。点“分词”可多选并按原文顺序粘贴。系统标记的敏感内容不参与分词。
- **本地离线语音与实时听写**：采用 SenseVoice-Small INT8，支持高通 QNN HTP（NPU）或 ONNX Runtime CPU 推理，可离线自动识别普通话、粤语、英语、日语和韩语。支持按住空格说话、确认面板校对，以及边打字边说话的实时听写，搭配 [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/b86fbe352684f90484d842d272a73d78c0f9739c/README_ZH.md) 实时声谱。录音和识别结果只在手机本地处理，密码框和隐私输入框禁用语音。
- **按键反馈、HyperOS 适配与远程输入**：自动选用 HyperOS 键盘触感预设或 Android 系统触感（支持可选 RichTap 手感和按事件调强度），适配 HyperOS 底栏配色和模糊背景，应用界面语言跟随 Android 应用语言设置、与当前输入方案解耦，远程桌面输入兼容默认适配 UU 远程。

## 界面展示

<p align="center">
  <img src="docs/keyboard-preview.jpg" width="600" alt="FuyaoKeyboard 半透明字母键盘，顶部是工具栏，底部是语言切换键和麦克风键" />
</p>

## 环境要求

- **运行设备**：Android 17（API 37）及以上 架构。
- **从源码构建**：Android SDK 37.0、37.2、Build Tools 37.0.0、NDK `28.2.13676358`、CMake `3.31.6`。仓库自带 Gradle 9.9.3 Wrapper 和预编译原生静态库，无需初始化 Git 子模块。

## 快速开始

### 下载安装

前往 [GitHub Releases](https://github.com/skyrocketingHong/FuyaoKeyboard/releases/latest) 选择一个 `.apk` 安装（源码压缩包无法直接安装）：

| 应用包名 | 精简包（按芯片下载 NPU 模型） | 通用模型包（首次使用时在本机编译高通模型） |
| --- | --- | --- |
| 标准版 `ing.fuyaoskyrocket.keyboard` | **fuyaoLite** | fuyaoUniversal |
| HyperOS 版 `com.baidu.input_mi` | miuiLite | miuiUniversal |

绝大多数设备直接选 **fuyaoLite** 即可（包括已预装小米版百度输入法的手机）。只有明确需要小米版百度输入法包名 `com.baidu.input_mi` 且本机没有签名冲突时，才选 **miuiLite** 或 **miuiUniversal**。两种包都支持按需下载 CPU 语音模型。安装前建议对照发布页的 `SHA256SUMS` 核对校验值，升级和签名细节见[使用指南](docs/GUIDE_ZH.md#选择安装包与升级)。

### 首次使用

1. 安装后打开 **Fuyao Keyboard**，在“下载输入方案”页面的“仓库”栏填写 `fuyaorime`（或粘贴 [FuyaoRime 仓库地址](https://github.com/skyrocketingHong/FuyaoRime)）。
2. 新增 FuyaoRime 来源默认使用键盘专用版，也可选择完整版。点击“下载并安装”，确认来源并等待部署完成。
3. 按引导在系统输入法设置中启用并切换到 **Fuyao Keyboard**。

本机 Rime 用户配置存放在 `Android/data/<包名>/files/data/rime`。

优先选择与设备架构匹配的签名 Release。可选 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64` 和 `universal`。文件名里的 `universal` 表示全架构包，`fuyaoUniversal` 和 `miuiUniversal` 表示包含通用语音模型的交付方式。高通加速需要支持的 arm64 设备，其他架构使用 CPU。Beta 使用独立签名，包名以 `.beta` 结尾，应用名为 `Fuyao Keyboard Beta`。它可以与正式版共存，需单独启用输入法。Beta 保留调试能力、BETA 角标和异常报告。

### 本地构建

将 FuyaoUI 27.2.1 与本仓库放在同一父目录，按 [Android 工作流](.github/workflows/ci.yml) 中检出 FuyaoUI 步骤的 `ref` 切换到对应提交。首次构建或修改公共库后，先生成本地 Maven 制品。已有制品时可跳过发布步骤，自定义仓库位置可用 `-PfuyaoRepository=<仓库 URI>` 指定。

从仓库根目录开始，后续应用构建在 `Android/` 中执行。

```sh
(cd ../FuyaoUI && ./gradlew :core:publishReleasePublicationToStagingRepository :ui:publishReleasePublicationToStagingRepository :liquidglass:publishReleasePublicationToStagingRepository :alwave:publishReleasePublicationToStagingRepository)
cd Android
./gradlew :app:assembleFuyaoLiteDebug :app:assembleFuyaoLiteRelease
```

新检出目录默认构建支持 CPU 语音的精简包（`./gradlew :app:assembleFuyaoRelease :app:assembleMiuiRelease` 会构建所有可用的 Release 包）。如需打包高通 NPU 加速、配置签名（`signing.properties`）、运行测试或执行标签发布，请参阅[构建与发布指南](docs/BUILD_ZH.md)。

## 架构与项目结构

- **应用与界面**：使用 Kotlin 2.4，面向 Android 17（API 37）。设置与引导页面基于 Jetpack Compose 和 [Miuix 0.9.5-rc06](https://github.com/compose-miuix-ui/miuix/tree/v0.9.5-rc06)。经典、Gboard Pro 和 Apple 三套皮肤拆分为独立 Android 库模块，共用工具栏、候选条和各面板。透明键盘在同一背景层叠加局部模糊、雾面渐变和原创 AGSL 边缘光效。
- **输入与语音引擎**：单原生库 `libfuyao-rime.so`（C++17 + JNI）静态链接预编译的 [librime](https://github.com/rime/librime) 1.16.1 及 Lua、OpenCC、LevelDB、marisa、yaml-cpp、glog，按键、候选、部署和同步操作在 Kotlin 层串行调度。离线语音识别在独立的非导出 `:inference` 进程按需运行。
- **厂商适配**：HyperOS 底栏配色、系统键盘触感和 RichTap 按需通过反射调用，不支持时自动回退到 Android 公开接口。

```text
Android/app/src/main/java/ing/fuyaoskyrocket/keyboard/
├── core/           Rime 引擎抽象、事件模型与生命周期管理
├── daemon/         串行化的 Rime 运行时守护与连接调度
├── input/          输入法服务（KeyboardService）、键盘视图、手势与远程输入适配
├── rime/           Rime 原生桥接、方案管理、在线更新与词库备份
├── data/           主题配色、剪贴板、表情清单、振动反馈与偏好存储
├── hyperos/        HyperOS 底栏、系统触感与 RichTap 适配
└── ui/             Compose 与 Miuix 设置页面、实时预览及引导流程
Android/app/src/main/cpp/
├── rimejni/        librime JNI 桥接与原生日志接入
├── prebuilt/       预编译 librime 及第三方静态库
└── rime/           Rime 通用配置与 Prelude 标点、符号和按键规则
Android/skins/              共用几何与经典、Gboard Pro、Apple 三个独立渲染模块
Android/voice-native/       sherpa-onnx JNI 源码、构建脚本与 QAIRT 打包工具
Android/app/src/voice/      离线诊断片段与语音许可声明
Android/store/              Android 商店图标
Android/build-logic/        Gradle 约定插件与版本管理
Android/codegen/            KSP 键码映射代码生成
Android/tools/              发布脚本、表情词表生成与 Gboard Pro 参数提取工具
docs/                       使用指南、构建指南、图标与预览图
../FuyaoUI/                 应用界面、导航及 Kotlin ALWave 频谱
```

## 相关文档

- [Apple 版构建与验收](apple/BUILD_ZH.md) — iPhone、iPad 键盘扩展和 Mac 输入法的构建、配置与[平台方案](apple/PLAN_ZH.md)。
- [使用指南](docs/GUIDE_ZH.md)：选包与升级、Rime 配置更新、皮肤与字体、手势、符号与在线表情字体、离线语音听写、按键反馈与 HyperOS 诊断、跨设备词库合并。
- [构建与发布指南](docs/BUILD_ZH.md)：构建变体说明、签名配置、高通 NPU 组件打包、JNI 复现编译、单测与标签发布流程。
- [更新日志](CHANGELOG_ZH.md)：版本更新记录。

## 上游项目与致谢

- [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android)（基线提交 `0f4ef1d5`）与 [fcitx5-android/prebuilt](https://github.com/fcitx5-android/prebuilt/tree/3f987c60ae1485a7b2a2cf7db301726af4700f29)：安卓输入法前端基础及预编译原生依赖。
- [librime](https://github.com/rime/librime)：核心输入引擎。
- [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime)：在线配置更新源与 FuyaoKey v2 布局参考。
- [Miuix](https://github.com/compose-miuix-ui/miuix/tree/v0.9.5-rc06)：设置页组件与玻璃顶栏。
- [Noto Emoji](https://github.com/google/fonts/tree/main/ofl/notoemoji)：可选单色表情字体。
- Arafath Rahman 的 [Gboard Pro（`3e352b84`）](https://github.com/smartworldarafath/Gboard_Pro/tree/3e352b84eda5d5f50a05cea1da43af9150837db1)（[GPL-3.0](https://github.com/smartworldarafath/Gboard_Pro/blob/3e352b84eda5d5f50a05cea1da43af9150837db1/LICENSE)）：配色、键帽和工具栏动效参数来源，通过 [Android/tools/extract-gboard-pro.py](Android/tools/extract-gboard-pro.py) 提取为 Kotlin 参数表。应用自行绘制皮肤，无需安装或修改 Gboard。
- [结巴分词 0.42.1](https://github.com/fxsjy/jieba/tree/v0.42.1) 的中文名词索引（[MIT](Android/app/src/main/res/raw/clipboard_nouns_license.txt)），用于剪贴板离线分词。
- Google LLC 的 [Material Symbols Rounded](https://github.com/google/material-design-icons)（[Apache 2.0](https://github.com/google/material-design-icons/blob/master/LICENSE)），转换为 Android 矢量资源，用于键盘和应用功能图标。
- Gboard 18.8.3（键帽和配色参考）与 [GKME RichTap 文档](https://github.com/RobertPiers/gkme-controller-mouse/blob/main/docs/richtap-hd-vibration.md)（可选 HyperOS 振动接口参考）。
- 语音与归档组件：[Apache Commons Compress](https://commons.apache.org/proper/commons-compress/)（Apache-2.0）、[sherpa-onnx 2.0.3](https://github.com/k2-fsa/sherpa-onnx/tree/v2.0.3)（Apache-2.0）、[ONNX Runtime 1.28.2](https://github.com/microsoft/onnxruntime/tree/v1.28.2) 与 [Silero VAD](https://github.com/snakers4/silero-vad)（MIT）、[SenseVoice-Small](https://huggingface.co/FunAudioLLM/SenseVoiceSmall)（FunASR 模型开源协议 1.1）、可选高通 QAIRT（AI Stack License），以及按 MIT 许可移植自 [apple-like-waves](https://github.com/kmgcc/apple-like-waves) 的 [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/b86fbe352684f90484d842d272a73d78c0f9739c/LICENSE)。

语音组件与内置诊断录音的归属见[随包许可声明](Android/app/src/voice/assets/voice/licenses/)，更多第三方组件许可可在应用内 **关于 → 项目与资源** 查看。

## 许可证

本项目基于 [GNU 宽通用公共许可证第 2.1 版或更新版本（LGPL-2.1-or-later）](LICENSE) 开源。

## AI 辅助开发

本项目在开发过程中使用生成式 AI 协助编码。

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
