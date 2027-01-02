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
  Android 版支持原生输入和 Rime 方案，可选本地预测模型、键盘皮肤与离线语音听写。iOS、iPadOS 与 macOS 版开发中。
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-17%2B-3DDC84?logo=android&amp;logoColor=white" alt="Android 17 及以上">
  <img src="https://img.shields.io/badge/iOS%20%2F%20iPadOS-27%2B%20(%E5%BC%80%E5%8F%91%E4%B8%AD)-555555?logo=apple&amp;logoColor=white" alt="iOS / iPadOS 27 及以上（开发中）">
  <img src="https://img.shields.io/badge/macOS-27%2B%20(%E5%BC%80%E5%8F%91%E4%B8%AD)-555555?logo=apple&amp;logoColor=white" alt="macOS 27 及以上（开发中）">
  <img src="https://img.shields.io/badge/Engine-librime%201.16.1%20%2F%201.18-4F6B00" alt="librime 1.16.1 / 1.18">
  <img src="https://img.shields.io/badge/version-27.3.4-blue" alt="版本 27.3.4">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-LGPL--2.1--or--later-blue" alt="LGPL-2.1-or-later 许可证"></a>
</p>

> [!NOTE]
> 本项目为个人自用而开发，代码开源仅供学习与参考，**不接受任何外部功能需求、适配请求或定制诉求**。

FuyaoKeyboard 是个人使用的跨平台输入法，支持 Android 17 及以上设备。Android 版沿用 fcitx5-android 前端，在同一个系统输入法内提供两种输入引擎。原生引擎使用独立离线词库，Rime 使用应用内置的 `librime` 1.16.1。两类方案可以同时安装，在键盘上直接切换。**iOS、iPadOS 与 macOS** 版本仍在开发中。

## 主要特性

### Android 版（当前源码）

- **原生和 Rime 方案**　原生引擎直接读取 Rime 格式词表，在本机建立索引，无需部署 Rime 或安装预测模型。按语言添加词库后可用普通话全拼、小鹤双拼、九宫格、粤拼、日语罗马音或英语。全拼会自动分隔音节，例如 `shide` 显示为 `shi de`。还支持手动分隔、简拼、模糊音、中英文混输和点选纠错。Rime 方案独立使用自己的配置、词典和脚本。
- **统一管理输入方案**　在 **输入方案** 中拖动排序手柄调整顺序，点名称进入详情，长按可禁用或确认删除。禁用保留偏好，删除清除该项设置，均保留词库和共享的 Rime 文件。通过 **添加输入方案** 可恢复禁用项或重新添加已删除的方案。至少保留一个可用方案。
- **输入语言和键盘布局**　原生与 Rime 方案可分别绑定 BCP 47 语言标签（如 `zh-Hans-CN`）和 26 键或九宫格布局。语言选择器在地区名称旁显示对应旗帜，日期格式跟随应用语言。九宫格显示 `ABC` 到 `WXYZ` 字母组。原生全拼与 Rime T9 直接接收数字编码，其他字母方案点选字母组后再选具体字母。数字输入框和 `123` 仍用数字键盘。可在 **键盘外观 → 字体与标注** 预览三种布局。
- **按方案使用本地模型**　FuyaoKeyboardLM 当前仅支持简体中文，可分别开启候选重排和上屏后联想。Rime 重排只调整已有候选顺序，关闭两项即可保留方案原始结果。原生全拼还可使用词图扩展。支持 Format 4 至 6、CPU、Vulkan 和高通 QNN HTP。个性化学习默认关闭。
- **按语言管理词库**　在 [**词库**](docs/GUIDE_ZH.md#按语言管理词库) 中手动填写可信的 HTTPS 直链，或导入本地 `.dict.yaml`、含词表的 ZIP。每份词库可分别启停、调整优先级或移除。通过链接添加的词库可手动更新，也可每天在非计费网络下检查更新。更新后可恢复上一版索引。订阅地址只保存在本机。
- **个人词库和输入历史**　长按原生候选可保存词条，也可单独固定。**个人词库** 管理手动保存的词条，**输入历史** 管理选词、自动造词和[从 Rime 导入的记录](docs/GUIDE_ZH.md#导入-rime-选词记录)。清空输入历史会保留[手动保存的词条](docs/GUIDE_ZH.md#管理个人词库和输入历史)。
- **个性化训练**　手动和空闲训练先读取输入历史，再按需读取本机 Rime 词频。相同语言的同一词只取较高词频，重复导入不会叠加词频。
- **离线转换**　原生简体中文方案可按需推荐数字、金额、分数、日期、农历、单位和算式等写法。工具栏的 **转换** 面板支持选中文字、组字、手动算式和拆字查询。
- **应用内更新配置、加密备份与跨设备同步**：内置更新器可直接安装和更新 [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime)（支持键盘专用版与匹配的增量包），也兼容其他带日期标签的 GitHub Release 源及本地 ZIP/文件夹导入；更新保留 `installation.yaml` 与 Rime 用户词库，失败时自动回滚。标准版、HyperOS 版和各自的 Beta 可通过加密 `.fkb` 归档按语言迁移历史记录，支持定期备份、共享目录与 HTTPS WebDAV 同步，也可通过 `.fuyaokeyboardbackup` 与桌面端 Rime 双向合并词库。
- **经典、Gboard Pro 与 Apple 三套皮肤及统一底栏背景**：三套皮肤共用相同的字母和数字键位、触控区和手势，各自独立保存配色、模糊、透明度和圆角。经典沿用 Fcitx5 键面，Gboard Pro 提供 Material 3 Expressive、液态玻璃、磨砂玻璃和 Nothing 黑红四种外观，Apple 提供 iOS 风格键面与玻璃质感。同一层纯色、图片或透明背景（局部模糊、雾面渐变与 AGSL 边缘光效）可延伸至系统与自绘底栏，覆盖按键、候选、快捷设置、表情、剪贴板与语音面板。
- **横屏键盘布局与下拉快捷设置**　横屏可用全宽键盘、带三点拉手的悬浮键盘或左右分开的双手键盘。分离键盘可选中间留空、数字九宫格或背景相连。下拉工具栏可打开快捷设置，按图标选择操作、调整常用开关或切换 Rime 方案选项。面板与工具栏按钮设置共用功能列表、图标和应用语言。
- **系统字体、38 类离线符号与在线表情字体**：支持使用系统字体，并可导入本地 TTF、OTF 或 TTC 文件专门补全系统缺字。点按 `#+=` 可打开 38 个分类的无框离线符号库（覆盖标点、数学、音标、汉字部首和完整日文假名），缺字时显示 Unicode 码位且点选仍输入原字符。应用内可按需下载单色 Noto Emoji、Google Noto 3D Emoji 或 Apple Color Emoji，并更新 Unicode 表情清单。空间充足时，表情/符号与分词面板可复用自绘底栏中间区域。
- **实用手势、可撤回滑动删除与剪贴板分词**：字母副键、长按符号和横屏数字布局参考 FuyaoKey v2，支持上划符号、选中文本后下划复制或粘贴、空格滑动移光标及自绘底栏地球键。从退格键向内滑动可按词或逐字刻度选中光标前文字，回滑缩减或取消、松手删除；显示联想词时按一次退格仅收起联想而不误删正文。剪贴板支持直接粘贴原文或通过 **分词** 在本机离线多选链接、邮箱、数字与中文词语（自动跳过敏感内容）。
- **本地离线语音与实时听写**：采用 SenseVoice-Small INT8，支持高通 QNN HTP（NPU）或 ONNX Runtime CPU 推理，可离线自动识别普通话、粤语、英语、日语和韩语。支持按住空格说话、确认面板校对，以及边打字边说话的实时听写，搭配 [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/b86fbe352684f90484d842d272a73d78c0f9739c/README_ZH.md) 实时声谱。录音和识别结果只在手机本地处理，密码框和隐私输入框禁用语音。
- **按键反馈、HyperOS 适配与远程输入**：自动选用 HyperOS 键盘触感预设或 Android 系统触感（支持可选 RichTap 手感和按事件调强度），适配 HyperOS 底栏配色和模糊背景，应用界面语言跟随 Android 应用语言设置、与当前输入方案解耦，远程桌面输入兼容默认适配 UU 远程。

### iOS、iPadOS 与 macOS 版（开发中）

面向 **iOS 27+**、**iPadOS 27+** 与 **macOS 27+**（Apple Silicon / arm64，Swift 6）的原生 Apple 平台版本正在积极开发中，尚未正式发布。

- **Swift 共享输入核心**：通过 `RimeKit` 与 `KeyboardCore` 内置 `librime` 1.18，与 Android 共享键盘符号表、离线转换规则与预测排序逻辑。支持传统 / 智能 / 混合增强三种输入模式、Core ML 版 `FuyaoKeyboardLM`（Format 4 至 6，含 V6.1 与 V7 预览版）、可选 Apple Intelligence（Foundation Models）、已签名动态词库、加密 `.fkb` 备份恢复、目录与 WebDAV 同步及本机个性化学习；听写默认调用系统听写。
- **iPhone 与 iPad（`FuyaoKeyboard` + `FuyaoKeyboardExtension`）**：贴合 iOS 27 / iPadOS 27 原生系统键盘风格，适配 iPhone 横竖屏及 iPad 全尺寸、左右分隔与系统悬浮布局，提供 FuyaoKey v2 符号手势、可撤回退格滑动删除预览、38 类离线符号与表情搜索、剪贴板/常用语及 SwiftUI 设置界面。
- **Mac（`FuyaoKeyboardMac` + `FuyaoInputMethod`）**：原生 InputMethodKit 系统输入法与 SwiftUI 设置应用，包含：
  - **可定制候选窗口**：支持紧凑横排、分页横排与纵向排列，支持网格展开动画、词频/部首/笔画/表情/拆字筛选、键盘导航、独立浅色/深色配色、多字体按序补字回退，并与设置页实时预览共享绘制。
  - **输入效率与按应用切换**：支持单按 Shift 切换中英文直输、按前台应用自动切换与锁定系统输入源及状态提示（交互参考 Input Source Pro）、`⌘F` 搜索设置、拖放导入方案与模型、可搜索的个人词条管理及原生剪贴板与常用语管理。
  - **原生 Rime 同步目录**：支持与鼠须管等桌面端 Rime 客户端共用同步根目录并按设备名称（`installation_id`）交换词库快照，且可选附加口令加密的个人学习记录与排序模型同步。

当前架构设计、本地无签名编译方式及验收进展见 [Apple 版建设方案](apple/PLAN_ZH.md) 与 [Apple 版构建与验收](apple/BUILD_ZH.md)。

## 界面展示

<p align="center">
  <img src="docs/keyboard-preview.jpg" width="600" alt="FuyaoKeyboard 半透明字母键盘，顶部是工具栏，底部是语言切换键和麦克风键" />
</p>

## 环境要求

- **Android 运行设备**：Android 17（API 37）及以上。
- **从源码构建 Android**：Android SDK 37.0、37.2、Build Tools 37.0.0、NDK `28.2.13676358`、CMake `3.31.6`。仓库自带 Gradle 9.9.3 Wrapper 和预编译原生静态库，无需初始化 Git 子模块。
- **Apple 平台（开发中）**：iOS 27+、iPadOS 27+ 与 macOS 27+（Apple Silicon / arm64）；从源码编译需 Xcode 27.2、Swift 6.4、27.2 SDK 及 Python 3.11 及以上（详见 [Apple 版构建与验收](apple/BUILD_ZH.md)）。

## 快速开始

### 下载安装

前往 [GitHub Releases](https://github.com/skyrocketingHong/FuyaoKeyboard/releases/latest) 选择一个 `.apk` 安装（源码压缩包无法直接安装）：

| 应用包名 | 精简包（按芯片下载 NPU 模型） | 通用模型包（首次使用时在本机编译高通模型） |
| --- | --- | --- |
| 标准版 `ing.fuyaoskyrocket.keyboard` | **fuyaoLite** | fuyaoUniversal |
| HyperOS 版 `com.baidu.input_mi` | miuiLite | miuiUniversal |

绝大多数设备直接选 **fuyaoLite** 即可（包括已预装小米版百度输入法的手机）。只有明确需要小米版百度输入法包名 `com.baidu.input_mi` 且本机没有签名冲突时，才选 **miuiLite** 或 **miuiUniversal**。两种包都支持按需下载 CPU 语音模型。安装前建议对照发布页的 `SHA256SUMS` 核对校验值，升级和签名细节见[使用指南](docs/GUIDE_ZH.md#选择安装包与升级)。

### 首次使用

1. 打开 **Fuyao Keyboard**，选择 **下载 Rime Dict → 添加词库**，选择语言，填写 HTTPS 直链和可选名称并点 **下载并保存**，或点 **导入原生词库** 选择本地文件。也可通过 **导入 Rime 方案** 安装 FuyaoRime、导入 Rime 配置 ZIP 或文件夹，或恢复含可用词库或方案的备份。APK 不预装原生输入词库或预测模型。在线安装 FuyaoRime 默认选择完整版，可改选键盘专用版。
2. 按引导在系统输入法设置中启用并选择对应版本。进入 **输入方案 → 添加输入方案**，添加所需的原生或 Rime 方案。在方案详情中分别选择输入语言和键盘布局。需要更新配置、部署或同步时，从 **输入方案** 主页进入 **Rime 资源管理**。万象开关在 FuyaoRime 全拼方案详情中。
3. 在 **输入方案 → 切换设置** 选择默认方案。按应用记住的方案优先，其次是上次使用的方案，再次是默认方案。设置默认值会保留当前选择。要立即切换，在方案详情点 **切换到此方案**。详见[管理输入方案](docs/GUIDE_ZH.md#管理输入方案)。
4. 需要预测时，在首页 **输入模型** 中导入 Android 模型包，再到简体中文方案中选择模型和功能。当前 Android Release 与 Beta 都可直接导入清单指纹匹配的 **V7-02 第 1000 步体验包**（`7.0.0-preview.2`）。其他带 `debugOnly` 标记的模型仍限 Beta。详见[模型导入与选择](docs/GUIDE_ZH.md#输入模型)。

**Android 旧版升级**　旧版 `.fydict` 和动态词库 `knowledge.zip` 已停止加载、导入和恢复。请按语言重新添加 Rime 格式词表。个人词条、输入历史和 Rime 原始数据会保留。

本机 Rime 用户配置存放在 `Android/data/<包名>/files/data/rime`。

优先选择与设备架构匹配的签名 Release。可选 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64` 和 `universal`。文件名里的 `universal` 表示全架构包，`fuyaoUniversal` 和 `miuiUniversal` 表示包含通用语音模型的交付方式。高通加速需要支持的 arm64 设备，其他架构使用 CPU。Beta 使用独立签名，包名以 `.beta` 结尾，应用名为 `Fuyao Keyboard Beta`。它可以与正式版共存，需单独启用输入法。Beta 保留调试能力、BETA 角标和异常报告。

### 本地构建

将 FuyaoUI 27.2.1 与本仓库放在同一父目录，按 [Android 工作流](.github/workflows/ci.yml) 中检出 FuyaoUI 步骤的 `ref` 切换到对应提交。首次构建或修改公共库后，先生成本地 Maven 制品。已有制品时可跳过发布步骤，自定义仓库位置可用 `-PfuyaoRepository=<仓库 URI>` 指定。

从仓库根目录开始，后续应用构建在 `android/` 中执行。

```sh
(cd ../FuyaoUI && ./gradlew :core:publishReleasePublicationToStagingRepository :ui:publishReleasePublicationToStagingRepository :liquidglass:publishReleasePublicationToStagingRepository :alwave:publishReleasePublicationToStagingRepository)
cd android
./gradlew :app:assembleFuyaoLiteDebug :app:assembleFuyaoLiteRelease
```

新检出目录默认构建支持 CPU 语音的精简包（`./gradlew :app:assembleFuyaoRelease :app:assembleMiuiRelease` 会构建所有可用的 Release 包）。如需打包高通 NPU 加速、配置签名（`signing.properties`）、运行测试或执行标签发布，请参阅[构建与发布指南](docs/BUILD_ZH.md)。

## 架构与项目结构

- **Android 应用与界面**：使用 Kotlin 2.4，面向 Android 17（API 37）。设置与引导页面基于 Jetpack Compose 和 [Miuix 0.9.5-rc06](https://github.com/compose-miuix-ui/miuix/tree/v0.9.5-rc06)。经典、Gboard Pro 和 Apple 三套皮肤拆分为独立 Android 库模块，共用工具栏、候选条和各面板。透明键盘在同一背景层叠加局部模糊、雾面渐变和原创 AGSL 边缘光效。
- **Android 输入与语音引擎**　Kotlin 按输入方案调度原生解码器或 [librime](https://github.com/rime/librime)。`libfuyao-rime.so` 通过 JNI 接入 Rime 和 Lua 等依赖，`libfuyao-conversion.so` 独立提供离线转换和 OpenCC。语音识别、文本推理和硬件投影分别由非导出的 `:inference`、`:text_inference` 和 `:text_projection` 进程按需处理。
- **Apple 应用与共享核心（开发中）**：基于 Swift 6 面向 iOS、iPadOS 与 macOS 27+。`apple/Sources/` 提供封装 `librime` 1.18 XCFramework 的共享 `KeyboardCore` 与 `RimeKit` 模块，供 iOS/iPadOS 主应用与 UIKit 键盘扩展，以及 macOS SwiftUI 设置应用与 InputMethodKit 输入法共用。
- **厂商适配**：HyperOS 底栏配色、系统键盘触感和 RichTap 按需通过反射调用，不支持时自动回退到 Android 公开接口。

```text
android/app/src/main/java/ing/fuyaoskyrocket/keyboard/
├── core/           输入队列、组字、候选事件与生命周期管理
├── nativeime/      原生词库、音节匹配与解码
├── profiles/       输入方案、键盘切换顺序与方案设置
├── daemon/         串行化的 Rime 运行时守护与连接调度
├── input/          输入法服务（KeyboardService）、键盘视图、手势与远程输入适配
├── lm/             本地预测模型（FuyaoKeyboardLM）、候选排序与个性化学习
├── rime/           Rime 原生桥接、方案管理、在线更新与词库备份
├── data/           主题配色、剪贴板、表情清单、振动反馈与偏好存储
├── hyperos/        HyperOS 底栏、系统触感与 RichTap 适配
└── ui/             Compose 与 Miuix 设置页面、实时预览及引导流程
android/app/src/main/cpp/
├── rimejni/        librime JNI 桥接与原生日志接入
├── prebuilt/       预编译 librime 及第三方静态库
└── rime/           Rime 通用配置与 Prelude 标点、符号和按键规则
android/skins/              共用几何与经典、Gboard Pro、Apple 三个独立渲染模块
android/voice-native/       sherpa-onnx JNI 源码、构建脚本与 QAIRT 打包工具
android/app/src/voice/      离线诊断片段与语音许可声明
android/store/              Android 商店图标
android/build-logic/        Gradle 约定插件与版本管理
android/codegen/            KSP 键码映射代码生成
android/tools/              主机输入回放、发布脚本、表情词表生成与 Gboard Pro 参数提取工具
apple/                      iOS、iPadOS 与 macOS 工程、Swift 共享核心及原生构建脚本（开发中）
shared/                     跨端键盘符号目录、离线转换规则与共用测试夹具
docs/                       使用指南、构建指南、图标与预览图
../FuyaoUI/                 应用界面、导航及 Kotlin ALWave 频谱
```

## 相关文档

- [Apple 版构建与验收](apple/BUILD_ZH.md) — iPhone、iPad 键盘扩展和 Mac 输入法的构建、配置与[平台方案](apple/PLAN_ZH.md)。
- [使用指南](docs/GUIDE_ZH.md)：选包与升级、输入方案管理、原生词库、Rime 配置更新、模型导入、皮肤与字体、手势、符号与在线表情字体、离线语音听写、按键反馈与 HyperOS 诊断、跨设备词库合并。
- [原生与 Rime 主机回放](android/tools/REPLAY_ZH.md)　用同一批合成输入对比原生拼音、Rime、万象和可选的本地模型。
- [构建与发布指南](docs/BUILD_ZH.md)　构建变体说明、签名配置、高通 NPU 组件打包、JNI 复现编译、单测与标签发布流程。
- [更新日志](CHANGELOG_ZH.md)：版本更新记录。

## 上游项目与致谢

- [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android)（基线提交 `0f4ef1d5`）与 [fcitx5-android/prebuilt](https://github.com/fcitx5-android/prebuilt/tree/3f987c60ae1485a7b2a2cf7db301726af4700f29)：安卓输入法前端基础及预编译原生依赖。
- [librime](https://github.com/rime/librime)：核心输入引擎。
- [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime)：在线配置更新源与 FuyaoKey v2 布局参考。
- [Miuix](https://github.com/compose-miuix-ui/miuix/tree/v0.9.5-rc06)：设置页组件与玻璃顶栏。
- [Noto Emoji](https://github.com/google/fonts/tree/main/ofl/notoemoji)：可选单色表情字体。
- Arafath Rahman 的 [Gboard Pro（`3e352b84`）](https://github.com/smartworldarafath/Gboard_Pro/tree/3e352b84eda5d5f50a05cea1da43af9150837db1)（[GPL-3.0](https://github.com/smartworldarafath/Gboard_Pro/blob/3e352b84eda5d5f50a05cea1da43af9150837db1/LICENSE)）：配色、键帽和工具栏动效参数来源，通过 [android/tools/extract-gboard-pro.py](android/tools/extract-gboard-pro.py) 提取为 Kotlin 参数表。应用自行绘制皮肤，无需安装或修改 Gboard。
- [结巴分词 0.42.1](https://github.com/fxsjy/jieba/tree/v0.42.1) 的中文名词索引（[MIT](android/app/src/main/res/raw/clipboard_nouns_license.txt)），用于剪贴板离线分词。
- Google LLC 的 [Material Symbols Rounded](https://github.com/google/material-design-icons)（[Apache 2.0](https://github.com/google/material-design-icons/blob/master/LICENSE)），转换为 Android 矢量资源，用于键盘和应用功能图标。
- Gboard 18.8.3（键帽和配色参考）与 [GKME RichTap 文档](https://github.com/RobertPiers/gkme-controller-mouse/blob/main/docs/richtap-hd-vibration.md)（可选 HyperOS 振动接口参考）。
- 语音与归档组件：[Apache Commons Compress](https://commons.apache.org/proper/commons-compress/)（Apache-2.0）、[sherpa-onnx 2.0.3](https://github.com/k2-fsa/sherpa-onnx/tree/v2.0.3)（Apache-2.0）、[ONNX Runtime 1.28.2](https://github.com/microsoft/onnxruntime/tree/v1.28.2) 与 [Silero VAD](https://github.com/snakers4/silero-vad)（MIT）、[SenseVoice-Small](https://huggingface.co/FunAudioLLM/SenseVoiceSmall)（FunASR 模型开源协议 1.1）、可选高通 QAIRT（AI Stack License），以及按 MIT 许可移植自 [apple-like-waves](https://github.com/kmgcc/apple-like-waves) 的 [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/b86fbe352684f90484d842d272a73d78c0f9739c/LICENSE)。
- Apple 平台组件与参考：[Input Source Pro](https://github.com/runjuu/InputSourcePro/tree/9f83badd50526eb3ad43d6a6c52bb270def7bffc)（macOS 按应用切换输入法与提示交互参考）、[SF Giant](https://github.com/edwardsanchez/sf-giant)（SwiftUI 设置图标）与 [ZIPFoundation](apple/Notices/ZIPFoundation.txt)（MIT）。

语音组件与内置诊断录音的归属见[随包许可声明](android/app/src/voice/assets/voice/licenses/)，更多第三方组件许可可在应用内 **关于 → 项目与资源** 查看。

## 许可证

本项目基于 [GNU 宽通用公共许可证第 2.1 版或更新版本（LGPL-2.1-or-later）](LICENSE) 开源。

## AI 辅助开发

本项目在开发过程中使用生成式 AI 协助编码。

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
