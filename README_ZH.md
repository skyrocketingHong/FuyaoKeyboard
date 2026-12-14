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
  基于 fcitx5-android 派生的个人安卓 Rime 输入法，支持方案管理与配置更新
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-17%2B-3DDC84?logo=android&amp;logoColor=white" alt="Android 17 及以上">
  <img src="https://img.shields.io/badge/Engine-librime%201.16.1-4F6B00" alt="librime 1.16.1">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-LGPL--2.1--or--later-blue" alt="LGPL-2.1-or-later 许可证"></a>
</p>

FuyaoKeyboard 是一款面向 Android 17 及以上设备的个人输入法，沿用 fcitx5-android 的安卓前端，并直接内置预编译的 librime 1.16.1，不再依赖外部引擎插件。日常输入、Rime 方案管理、在线配置更新、跨设备词库合并以及键盘外观设置都整合在同一个应用中。

## 下载安装

[下载最新版 APK](https://github.com/skyrocketingHong/FuyaoKeyboard/releases/latest) | [更新日志](CHANGELOG_ZH.md) | [首次使用](#首次使用)

需要 Android 17（API 37）及以上和 `arm64-v8a`。大多数设备选 **fuyaoLite**，包括已预装小米版百度输入法的手机。打开发布页，按下表选择一个 APK，源码压缩包无法安装。

| 应用包名 | 精简包，按芯片下载 NPU 模型 | 通用模型包，首次使用时编译内置高通模型 |
| --- | --- | --- |
| 标准版 `ing.fuyaoskyrocket.keyboard` | **fuyaoLite** | fuyaoUniversal |
| HyperOS 版 `com.baidu.input_mi` | miuiLite | miuiUniversal |

同一行的两个包共用应用数据，安装一个即可。HyperOS 版与小米版百度输入法包名相同，签名冲突时请使用标准版。两种包都可按需下载 CPU 语音模型。首次打开需下载输入方案，在“仓库”栏填写 `fuyaorime` 即可。

发布页的 `SHA256SUMS` 列出每个 APK 的 SHA-256。校验值不一致时请重新下载。27.0 使用开发证书，覆盖升级需保持包名和签名一致。早期测试包版本码高于 `27000000` 时可能无法覆盖，请在卸载前备份词库和自定义配置。

## 界面展示

<p align="center">
  <img src="docs/keyboard-preview.jpg" width="600" alt="FuyaoKeyboard 半透明字母键盘，顶部是工具栏，底部是语言切换键和麦克风键" />
</p>

## 主要特性

- **一体化 Rime 引擎与方案管理**：中文输入方案与英文直输共用同一本地 Rime 会话。应用内可直接查看、排序、切换或批量管理方案，编辑配置文件并查看部署日志。APK 不预装输入方案或词典。删除独立方案时保留个人词库与补丁。
- **应用内更新配置**：内置更新器支持直接安装与更新 [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime)，优先拉取匹配的增量包，也兼容其他带日期标签的 GitHub Release 源及本地 ZIP 或文件夹导入。更新过程保留本机设备标识（`installation.yaml`）与用户词库，失败时自动回滚。
- **键盘样式与布局**支持经典、Gboard Pro 和 Apple 三套皮肤。切换皮肤只改变样式和动效，字母和数字键盘的键位、触控范围及操作保持一致。字母键盘底行默认有七个键，隐藏中英键后仅扩展空格键。表情键图标随按键字号缩放。每套皮肤单独保存配色、模糊、透明度和顶部圆角。
- **经典**沿用 Fcitx5 for Android 的键面和矩形预览框。**Gboard Pro** 提供 Material 3 Expressive、液态玻璃、磨砂玻璃和 Nothing 黑红四种外观。横竖屏可分别设置键盘高度和底部间距。支持系统字体，可按需更新 Unicode 表情清单或下载彩色表情字体。
- 在“键盘外观 → 字体与标注”中开启“使用系统字体”，可导入本地 TTF、OTF 或 TTC 文件。只有系统缺字时才使用补充字体。
- **剪贴板提示**支持粘贴原文，也可按出现顺序提取最多 6 个不同的数字片段，点击即可单独粘贴。敏感内容被遮罩时不显示数字提示。
- **键盘外观**将工具栏尺寸和按钮管理分开。在“候选条”和“预输入框”中分别调整左右留白，预览会同步显示字号和内边距的变化。
- **自绘底栏**的地球键按启用顺序循环切换 Rime 方案和英文直输。长按地球键可以从列表中选择键盘。
- **离线语音输入**采用 SenseVoice-Small INT8，可选高通 QNN HTP 加速或 ONNX Runtime CPU 推理。工具栏和 HyperOS 底栏共用麦克风、确认面板和 [AppleLikeWavesKotlin 实时频谱](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/8f720902b4e3a081d2c2c371e8e1dbb9059d2867/README_ZH.md)。
- **手势与独立语言设置**：字母副键、长按符号和横屏数字布局参考 FuyaoKey v2，支持常用上划输入、选中文本下划复制与粘贴、空格滑动移光标及快捷选词。界面语言跟随 Android 应用语言设置，不与当前 Rime 输入方案绑定。
- **振动反馈与远程输入兼容**：自动选择 HyperOS 键盘预设或 Android 触感，可单独设置按下和长按强度。远程桌面输入兼容模式默认适配 UU 远程。
- **跨设备词库备份与合并**：支持通过 `.fuyaokeyboardbackup` 归档与桌面端 Rime 同步目录双向合并用户词库，合并前自动备份本地词库并在异常时恢复。

## 环境要求

- **运行设备**：Android 17（API 37）及以上，`arm64-v8a` 架构。
- **构建工具**：Android SDK 37.2、Build Tools 37.0.0、NDK `28.2.13676358`、CMake `3.31.6`。仓库自带 Gradle Wrapper（Gradle 9.9.3）及预编译原生静态库，无需初始化 Git 子模块。

## 构建与快速开始

### 本地构建

频谱组件作为独立仓库维护。首次检出时，在键盘仓库根目录执行以下命令，将组件放到同级目录。已有该仓库时，直接使用当前检出即可。

```sh
git clone https://github.com/skyrocketingHong/AppleLikeWavesKotlin.git ../AppleLikeWavesKotlin
```

标准版的包名为 `ing.fuyaoskyrocket.keyboard`。HyperOS 版使用小米版百度输入法的包名 `com.baidu.input_mi`。如果设备已预装同包名输入法，请使用标准版。

```sh
./gradlew :app:assembleFuyaoRelease :app:assembleMiuiRelease
```

以上命令构建两种应用标识下可用的 Release 包。新检出目录默认生成支持 CPU 的精简包。如需高通加速或通用模型包，先按下文准备高通组件。产物位于 `app/build/outputs/apk/<变体>/release/`，变体名分别为 `fuyaoLite`、`fuyaoUniversal`、`miuiLite` 和 `miuiUniversal`。只构建标准版精简包时，可单独执行 `:app:assembleFuyaoLiteRelease` 任务。

如需使用自己的证书签名，将 `signing.properties.example` 复制为 `signing.properties` 并填写签名配置。未配置签名时，本地 Release 使用开发证书。

### 发布流程

仅推送 `vY.M.P` 版本标签时触发 [Release 工作流](.github/workflows/ci.yml)。普通提交和 PR 不触发 CI。维护者先在两份更新日志中添加对应显示版本的二级标题，例如 `## 27.0`。源代码提交并推送后，在同一提交上用原证书构建四个 Release 包。设置 `ANDROID_HOME`，使用 Python 3.11 及以上版本和已登录的 GitHub CLI 执行 `python3 tools/release.py draft`。脚本校验四个 APK，生成下载表和 `SHA256SUMS`，上传草稿并核对远端摘要。

草稿核验通过后，将脚本提示的标签推送到同一提交，例如 `v27.0.0`。CI 运行两套 JVM 测试并重建四种变体。发布任务从草稿下载本机签名的 APK，复核证书、提交、包名、版本、组件及摘要后公开 Release。验证失败时草稿保持未发布，先核对标签、签名和附件，勿覆盖已发布的标签。

### 首次使用

1. 安装 APK 后打开 **Fuyao Keyboard**。在“下载输入方案”页面的“仓库”栏填写 `fuyaorime`，也可以粘贴 [FuyaoRime 的仓库地址](https://github.com/skyrocketingHong/FuyaoRime)。无需填写资源名称模式，代理前缀可留空。
2. 点击“下载并安装”，确认来源。应用下载完整包，校验文件并部署。至少有一套可用方案启用后，才能进入下一步。下载失败可在原页面重试。
3. 按引导在系统输入法设置中启用并切换到 **Fuyao Keyboard**。已有可用方案时无需重新下载。后续可在 **Rime → 检查更新** 中更新配置、添加其他 GitHub 来源或导入本地文件。

本机 Rime 用户配置存放在 `Android/data/<包名>/files/data/rime`。

## 按键反馈

在“输入与手势”中打开“按键反馈”。新安装默认跟随系统开关，振动方式为“自动”。键盘先请求 HyperOS 系统键盘预设，未受理时依次尝试 Android 系统触感、设备支持的预定义效果和短脉冲。松开和重复按键时的振动默认关闭。

支持自定义强度的 HyperOS 设备可分别调整按下和长按强度，默认均为 50%。设为 0% 会关闭对应反馈。自定义请求未受理时，键盘先尝试同一预设的系统强度。Android 自定义模式可调时长，在支持振幅控制的设备上还可调整强度。旧版保存的 Android 和 HyperOS 方式分别对应 Android 自定义和 HyperOS RichTap。

RichTap 需手动选择，提供轻快、柔和、清脆和自定义手感。设备无法为 RichTap 指定触控用途时，键盘会改用 HyperOS 系统预设，再按自动模式的顺序回退。在“高级微调”中可查看试振与上次按键的接口回执和降级原因。实际手感以设备为准。

## 符号

点按 **#+=** 打开无框符号网格。横滑底部分类条，或点退格键旁的箭头，从 38 个分类中直接选择。离线符号库包含标点、数学、单位、音标、多语种字母、音乐、棋牌和部首等。日文假名涵盖平假名、片假名、半角片假名、扩展假名和变体假名。字体缺字时，按键显示 Unicode 码位，点选仍输入原字符。

## 表情字体

在首页打开 **表情和符号 → 在线字体**，下载 [Noto Emoji 单色](https://github.com/google/fonts/tree/main/ofl/notoemoji)、[Google Noto 3D Emoji](https://github.com/googlefonts/noto-emoji/tree/main/3D/fonts) 或 [Apple Color Emoji](https://github.com/samuelngs/apple-emoji-ttf/releases/latest)。下载完成后在“表情样式”中选择，五个样例固定单行预览。未下载时使用系统字体。

已下载的字体和 [Unicode 表情清单](https://www.unicode.org/Public/emoji/latest/emoji-test.txt) 均可在该页检查更新。Google 字体以默认分支上目标文件的最新提交为准，Apple 字体取最新正式发布。更新前会显示版本和大小，内容未变时跳过字体下载。校验或加载失败时继续使用原资源。恢复内置清单会保留字体，删除当前字体会切回系统默认。

字体保存在应用私有目录，搜索和输入离线运行。切换样式只改变键盘内的显示，发送的 Unicode 字符保持不变。Apple 字体来自第三方转换项目，使用前请核对 Apple 的许可条款。

## 本地离线语音输入

在“输入与手势”中选择空格长按行为“按住说话，松开上屏”。准备模型并授予麦克风权限后，按住空格说话，松开时提交整段。选择“语音输入 → 上屏方式 → 实时听写”后，点麦克风即可边说边打字。工具栏显示频谱和临时识别结果，每段语音处理完成后自动上屏。打字、展开候选面板和选词时听写会继续。正在组词或选中文字时，键盘会暂存处理好的语段，等组词结束、选区收起后自动插入。点停止会处理最后一段，取消或收起键盘会丢弃尚未上屏的内容。

从设置首页打开**语音输入**，选择识别语言、上屏方式和推理设备，再进入**模型管理**查看所需的下载内容。按键行为、快捷操作和按键反馈集中在**输入与手势**中，**键盘外观**只调整外观。

同一应用标识下，精简包和通用模型包的包名相同，选择其中一种安装即可。**精简包**不含语音模型。首次准备 NPU 时，应用按芯片型号下载[官方 10 秒 HTP 模型](https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models-qnn-binary)，校验归档后只提取 `model.bin`，确认 QNN 能打开后再启用。已配置的型号为 SM8350、SM8450、SM8475、SM8550、SM8650、SM8750 和 SM8850。**通用模型包**在签名 APK 中提供 `libmodel.so`，首次准备时由设备编译，重新加载成功后再切换缓存。

两种包都按需下载词表和 Silero VAD。CPU 识别使用独立的[固定版本 INT8 ONNX 模型](https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/tree/2365baeacb507f821a0c8120fcee3d484dba7a07)，大小为 239,233,841 字节。首次联网准备完成后，即可离线听写。

首次使用时授予麦克风权限，返回后再次点击。模型和权限就绪后，点工具栏麦克风或 HyperOS 底栏的“语音输入”即可开始录音。可自动识别普通话、粤语、英语、日语和韩语。离线模型定期重识别当前语段，生成临时文字。停止后可核对并确认，也可开启停止后自动上屏。取消会丢弃未确认文字。密码框与隐私输入框禁用语音。

自动模式优先使用 HTP，切换到 CPU 时记录原因。需要断网回退时，提前下载 CPU 模型。强制 NPU 时会报告错误。模型数据、编译缓存和最近 20 次匿名指标存放在应用私有的免备份目录。默认空闲 60 秒释放模型，保留缓存。精简包可以删除并重新下载 NPU 模型，通用模型包可以清除缓存或重新编译。两种包都可单独删除 CPU 模型。

从“开发者”进入“语音识别诊断”或“HyperOS 诊断”。前者显示初始化、执行回执、耗时、实时率、推理进程内存与频谱性能，后者显示键盘材质、底栏和手势区信息。只有 HTP 后端成功返回 `graphExecute` 才记录 NPU 已执行。可使用内置的肯尼迪公开演讲片段做离线对照。在“键盘外观”中，“频谱”调整语音面板，“听写频谱”调整键盘内听写。两者都可以关闭 [Voice Glow](https://libraries.dev/voice) 彩色效果，改用键盘文字颜色，也可以启用 0.5 dp 的细胶囊。点击“测试麦克风”后，拖动滑杆即可预览样式和声音响应。离开频谱页会停止录音，整个预览过程无需加载识别器。录音只在内存中处理，应用不上传音频或识别文字。

一个 AudioRecord 按实际 48 或 16 kHz 采样率向频谱供数。识别分支将 48 kHz 音频低通滤波并抽取至 16 kHz，使用 Silero VAD 分段。长句每 9.6 秒切分一次，保留 640 ms 重叠。原生 View 和可选 Compose 接口共用 Kotlin 频谱算法和弹簧求解器，详见 [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/8f720902b4e3a081d2c2c371e8e1dbb9059d2867/README_ZH.md)。

### 构建带高通加速的安装包

新检出目录可执行 `bash voice-native/fetch-qnn.sh` 下载下方指定的 SDK 和通用模型，校验后暂存到 `app/voice-pack/`。脚本会删除临时下载文件，已有暂存目录时停止。如已在本地准备好组件，可使用下方手动流程。

新检出目录内置 CPU 运行时，无需专有组件即可构建。要生成支持 NPU 的 APK，按 AI Stack License 使用 [QAIRT 2.40.0.251030](https://k2-fsa.github.io/sherpa/onnx/qnn/download-qnn.html)，并解压[官方通用 Android 模型](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models-qnn/sherpa-onnx-qnn-10-seconds-sense-voice-zh-en-ja-ko-yue-2024-07-17-int8-android-aarch64.tar.bz2)。将 `QNN_SDK_ROOT` 指向 SDK 版本目录，`SENSEVOICE_DIR` 指向模型解压目录。使用 Python 3.11 及以上版本执行以下命令。

只构建精简包时，无需下载通用模型，直接执行不带参数的 `python3 voice-native/stage-qnn.py` 即可。需要同时构建两种包时，执行以下命令。

```sh
python3 voice-native/stage-qnn.py "$SENSEVOICE_DIR/libmodel.so"
./gradlew :app:assembleFuyaoRelease :app:assembleMiuiRelease
```

脚本逐文件校验 SHA-256，匹配后生成被 Git 忽略的 `app/voice-pack/`。校验失败时检查[固定清单](voice-native/qnn.sha256)对应的 SDK 与模型版本。更换组件或恢复纯 CPU 构建时先移走该目录。高通 SDK 不单独分发。复现语音 JNI 时设置 `ANDROID_NDK`，确保 PATH 可找到 CMake、Ninja，执行 `bash voice-native/rebuild.sh`。脚本只替换 `app/src/main/jniLibs/arm64-v8a/` 内的两个语音库。保留自编译版本时先备份这两个文件。

## Rime 词库备份与恢复

跨设备同步用户词库时，可以通过 `.fuyaokeyboardbackup` 压缩包在手机与电脑端 Rime 之间双向合并词频：

1. **命名本机设备**：打开设置首页的 **Rime 词库备份**，为手机填写一个区别于其他设备的名称（例如“我的手机”），保存后会写入本机 `installation.yaml` 的 `installation_id`。
2. **打包电脑端同步目录**：在电脑端 Rime 执行“同步用户资料”，将同步目录里的一个或多个设备文件夹直接打包为 ZIP（确保设备文件夹位于压缩包顶层，如 `电脑 A/fuyao_rime.userdb.txt`），再把扩展名改为 `.fuyaokeyboardbackup`。
3. **在手机上合并词库**：从文件管理器打开该备份包，或在 **Rime 词库备份** 中点击 **打开备份文件**，核对文件名和本机名称后点击 **合并并分享**。应用会校验归档并将各设备的 `*.userdb.txt` 快照合并入本机词库，同时保留本机方案、配置和设备标识。
4. **回传并同步到电脑**：合并完成后，应用会打包本机最新的同步快照并调起系统分享。把文件传回电脑，解压到 Rime 同步目录使手机文件夹与电脑文件夹并列，再在电脑端执行一次“同步用户资料”，即可完成双向合并。

如需单独导出当前手机词库，可直接点击 **备份并分享**。应用在合并前会自动备份受影响的本地词库，遇到失败或进程中断时可自动回滚恢复。

## 技术栈与架构

- **应用与界面**使用 Kotlin 2.4，面向 Android 17（API 37）。设置与首次引导采用 Jetpack Compose 和 [Miuix 0.9.5-rc06](https://github.com/compose-miuix-ui/miuix/tree/v0.9.5-rc06)。三种按键样式共用工具栏、候选栏和各功能面板。可在“输入与手势”的“按键反馈”中关闭“按键弹出气泡”。透明键盘在同一背景层叠加局部模糊、雾面渐变和原创 AGSL 边缘效果，仅在输入法窗口可绘制的范围内延伸至 HyperOS 底栏。
- **输入引擎**：单原生库 `libfuyao-rime.so`（C++17 与 JNI），静态链接预编译的 [librime](https://github.com/rime/librime) 1.16.1 及 Lua、OpenCC、LevelDB、marisa、yaml-cpp、glog。按键、候选、部署与同步请求由 Kotlin 层串行调度。
- **厂商适配**：通过反射按需接入 HyperOS 底栏配色、系统键盘触感和 RichTap。厂商接口不可用时回退到 Android 公开接口。

## 项目结构

```text
app/src/main/java/ing/fuyaoskyrocket/keyboard/
├── core/           Rime 引擎抽象、事件模型与生命周期管理
├── daemon/         串行化的 Rime 运行时守护与连接调度
├── input/          输入法服务（KeyboardService）、键盘视图、手势与远程输入适配
├── rime/           Rime 原生桥接、方案管理、在线更新与词库备份
├── data/           主题配色、剪贴板、表情清单、振动反馈与偏好存储
├── hyperos/        HyperOS 底栏、系统触感与 RichTap 适配
└── ui/             Compose 与 Miuix 设置页面、实时预览及引导流程
app/src/main/cpp/
├── rimejni/        librime JNI 桥接与原生日志接入
├── prebuilt/       预编译 librime 及第三方静态库
└── rime/           Rime 通用配置与 Prelude 标点、符号和按键规则
../AppleLikeWavesKotlin/  独立 Kotlin 频谱分析器、胶囊 View 和 Compose 接口
voice-native/       sherpa-onnx JNI 源码、构建与 QAIRT 打包工具
app/src/voice/      离线诊断片段与许可声明
skins/              共用几何与经典、Gboard Pro、Apple 三个独立渲染模块
build-logic/        Gradle 约定插件与版本管理
codegen/            KSP 键码映射代码生成
docs/PLAN.md        调研结论、实施方案与验收记录
```

## 上游项目与致谢

- [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android)（基线提交 `0f4ef1d5`）与 [fcitx5-android/prebuilt](https://github.com/fcitx5-android/prebuilt/tree/3f987c60ae1485a7b2a2cf7db301726af4700f29)：提供安卓输入法前端基础及预编译原生依赖。
- [librime](https://github.com/rime/librime)：核心中文输入引擎。
- [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime)：提供在线配置更新源与 FuyaoKey v2 布局参考。
- [Miuix](https://github.com/compose-miuix-ui/miuix/tree/v0.9.5-rc06)：提供设置页组件与玻璃顶栏。
- [Noto Emoji](https://github.com/google/fonts/tree/main/ofl/notoemoji)：提供可选单色表情样式字体。
- Arafath Rahman 的 [Gboard Pro `3e352b84`](https://github.com/smartworldarafath/Gboard_Pro/tree/3e352b84eda5d5f50a05cea1da43af9150837db1)（[GPL-3.0](https://github.com/smartworldarafath/Gboard_Pro/blob/3e352b84eda5d5f50a05cea1da43af9150837db1/LICENSE)）提供配色、键帽和工具栏动效参数。[提取脚本](tools/extract-gboard-pro.py) 校验五个源文件并生成 Kotlin 参数表。应用自行绘制皮肤，无需安装或修改 Gboard。
- Gboard 18.8.3 提供基础图标和兼容配色参考。[GKME RichTap 文档](https://github.com/RobertPiers/gkme-controller-mouse/blob/main/docs/richtap-hd-vibration.md)介绍可选的 HyperOS 振动接口。

更多设计决策和实现细节见[实施方案](docs/PLAN.md)，其他第三方组件许可可在应用内 **关于 → 项目与资源** 查看。

[Apache Commons Compress](https://commons.apache.org/proper/commons-compress/)（Apache-2.0）用于读取官方 tar.bz2 归档。语音依赖包括 [sherpa-onnx 2.0.3](https://github.com/k2-fsa/sherpa-onnx/tree/v2.0.3)（Apache-2.0）、[ONNX Runtime 1.28.2](https://github.com/microsoft/onnxruntime/tree/v1.28.2) 与 [Silero VAD](https://github.com/snakers4/silero-vad)（MIT）、[SenseVoice-Small](https://huggingface.co/FunAudioLLM/SenseVoiceSmall)（FunASR 模型开源协议 1.1）及可选的高通 QAIRT（AI Stack License）。[随包声明](app/src/voice/assets/voice/licenses/)包含录音来源。[AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/8f720902b4e3a081d2c2c371e8e1dbb9059d2867/LICENSE) 按 MIT 许可移植自 [apple-like-waves](https://github.com/kmgcc/apple-like-waves)。

## 许可证

本项目基于 [GNU 宽通用公共许可证第 2.1 版或更新版本（LGPL-2.1-or-later）](LICENSE) 开源。

## AI 辅助开发

本项目在开发过程中使用生成式 AI 协助编码。

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
