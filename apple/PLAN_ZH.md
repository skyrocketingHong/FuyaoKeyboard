[English](PLAN.md) | 简体中文

# FuyaoKeyboard Apple 版建设方案

**目标是交付两个原生版本。** iPhone 和 iPad 共用一个 iOS/iPadOS 应用及键盘扩展，Mac 使用独立的设置应用和系统输入法。两端共享 Swift 输入核心，保留 Rime、增强符号和个人词库。移动端保留 iOS 27 和 iPadOS 27 的系统键盘风格，Mac 支持自定义候选窗口皮肤。两个平台默认使用系统听写。

本文定义拟建工程与验收条件。客户端、签名脚本和自动构建入口见[构建与验收](BUILD_ZH.md)。功能范围以 [Android 使用指南](../docs/GUIDE_ZH.md) 和实际输入行为为基准，平台差异见下文。

## 1. 工程与依赖

建议起步使用 Xcode 27.2、Swift 6、iOS/iPadOS 27.0 和 macOS 27.0，优先覆盖 arm64 真机、Apple Silicon 模拟器和 Mac。最低系统、设备范围与应用标识在创建工程时核定。

| 拟建目标 | 仓库相对路径 | 职责 |
|---|---|---|
| FuyaoKeyboard | `apple/iOS/App/`、`apple/iOS/Settings/` | SwiftUI 首次引导、设置、下载、部署、备份和诊断 |
| FuyaoKeyboardExtension | `apple/iOS/KeyboardExtension/`、`apple/iOS/KeyboardUI/` | UIKit 键盘、触控、预编辑、候选和工具栏 |
| FuyaoKeyboardMac | `apple/macOS/App/`、`apple/macOS/Settings/` | SwiftUI 设置、资源管理和输入源启用引导 |
| FuyaoInputMethod | `apple/macOS/InputMethod/`、`apple/macOS/CandidatePanel/` | InputMethodKit 会话、AppKit 候选和工具面板 |
| Mac 输入源 | `apple/macOS/InputSources/` | 系统输入源、应用规则与菜单图标。输入法进程执行切换，设置应用维护规则和预览。 |
| Mac 候选界面 | `apple/macOS/CandidateUI/` | 设置预览与输入法共用候选排版、字体回退和皮肤参数 |
| 共享核心 | `apple/Package.swift`、`apple/Sources/` | 从 KeyboardCore 和 RimeKit 开始，按实际依赖划分预测、学习、剪贴板、符号、备份、同步、偏好和诊断 |
| 原生库 | `apple/Native/` | 锁定源码版本、摘要和许可，构建真机、模拟器和 Mac 各自的 XCFramework |
| 构建与测试 | `apple/FuyaoKeyboard.xcodeproj`、`apple/Config/`、`apple/scripts/`、`apple/Tests/` | 共享 Scheme、分渠道权限、本地与 CI 共用的测试、打包和验签入口 |

业务代码和界面优先用 Swift。通过 C 模块直接调用 librime 的 `rime_get_api`，保留上游 C++ 引擎及方案必需的 OpenCC、Lua、LevelDB 等组件。只有 Swift 互操作无法覆盖的接口才增加最小的 Objective-C 或 Objective-C++ 桥接。校验扩展安全 API 和原生插件注册，保留上游许可。

Android 工程位于 `Android/`。从 `Android/app/src/main/java/ing/fuyaoskyrocket/keyboard/` 下的 `input/keyboard/`、`input/picker/`、`lm/` 和 `data/` 提取跨端行为样本，先固定现有测试结果，再将共用的符号映射、索引、协议与合成样本逐项移至 `shared/`。同一数据只维护一份源，Android 与 Apple 分别生成或读取，Android 回归通过后再替换旧表。Android 的皮肤、JNI、Compose、FuyaoUI、QNN 和厂商接口留在原平台。

## 2. 一次输入如何完成

```mermaid
flowchart TD
    A["软键盘或实体键盘"] --> B["检查会话与隐私权限"]
    B --> C["串行处理按键和 Rime 组字"]
    C --> D["立即展示原始候选"]
    D --> E{"选定模型"}
    E -->|传统| F["保留原始候选"]
    E -->|本地小模型| G["Core ML"]
    E -->|Apple Intelligence| H["Foundation Models 端侧模型"]
    H -->|不可用| G
    G -->|不可用| F
    H --> I["校验结果和会话编号"]
    G --> I
    I -->|仍然有效| J["展示重排或联想"]
    F --> K["用户确认后串行上屏"]
    J --> K
    K --> L["分别判断能否学习和继续联想"]
```

一个进程内串行调用 Rime，每个输入会话持有独立的组字、候选和预测状态。按键、选词、符号和粘贴共用提交队列。保留 Rime 绝对索引，Mac 数字键按候选窗口的显示顺序选词。切换输入框、方案或模型，重新部署或收紧权限时，取消旧任务并丢弃迟到结果。预测失败仅重试推理，不能重复上屏或学习。

### 文字预测

| 模式 | 行为与回退 |
|---|---|
| 传统模型 | 直接使用当前 Rime 方案、词典、语法与用户词频，随时可用 |
| 本地小模型 | 智能输入和默认的混合增强共用 FuyaoKeyboardLM 做候选重排、长句优化、拼写纠错、下一词预测和短句补全。资源缺失、方案不匹配或内存紧张时保留 Rime 结果 |
| Apple Intelligence | 使用 [Foundation Models](https://developer.apple.com/documentation/foundationmodels) 的 `SystemLanguageModel.default` 和 `LanguageModelSession`，停顿后辅助排序，上屏后给出可选联想。失败时仅在本地小模型可用且获准时回退，否则沿用 Rime |

Apple 提供通用端侧生成模型，未公开 QuickType 的完整预测接口或个人词库。运行时检查 [模型可用性](https://developer.apple.com/documentation/foundationmodels/detecting-available-apple-foundation-models)、语言和实际进程调用结果。限制上下文、耗时和候选数，同一会话一次仅保留一个有效请求。重排只接受当前候选标识，补全须由用户确认。禁用云端推理。分别在真实键盘扩展和 Mac 输入法中验证，设置页同时显示首选模式、实际模式与回退原因。

本地小模型在独立的 FuyaoKeyboardLM 项目中增加 `fuyao_keyboard_lm/export/coreml.py`，从同一权重和词表导出主干、联合排序及后继预测，连同词表、音节、代价表、清单和校验结果交付。对照参考输出检查增量推理、首选一致率、短句补全和量化误差。Format 4 约 2,809 万参数，仅 INT8 权重估算约 26.8 MiB。用完整词库和键盘实测冷启动、首候选、预测 P50/P95、峰值内存及连续输入稳定性，再决定量化和轻量规格。模型在管理应用内校验、试运行，保留上一版。V7 预览版使用 Format 6，导入条件见[模型兼容性](BUILD_ZH.md#core-ml-模型兼容性)。文字预测与语音识别相互独立。

## 3. iPhone 与 iPad 键盘

[UIInputViewController](https://developer.apple.com/documentation/uikit/uiinputviewcontroller) 承载键盘。通过 `UITextDocumentProxy` 处理预编辑、选区、光标与提交，宿主不支持行内预编辑时在键盘内显示组字。根据输入类型适配数字、邮箱、网址、自动大写和回车键。保留系统切换键及长按列表，系统已提供的地球键和听写键不重复绘制。安全输入、部分电话键盘或禁用第三方键盘的应用由系统接管。

逐项对照 iOS 27 的键序、键帽圆角、行高、留白、系统字重、背景材质、Shift 状态、长按菜单、气泡、声音和触感。采用系统字体、SF Symbols 和公开材质，保留扶摇候选及增强功能。所有弹层限制在扩展边界内。设置预览与实际键盘共享布局和渲染。验收包括明暗模式、横竖屏、多点快速输入、VoiceOver、增强对比度、降低透明度和减弱动态效果。

| 形态 | 布局与验收 |
|---|---|
| iPhone | 分别适配横竖屏，保留数字、符号、表情、逗号、空格、中英及回车入口。隐藏中英键后扩展空格 |
| iPad Pro 全尺寸 | 宽屏提供独立数字行、Tab、Shift、退格、回车和常用标点，候选栏利用整行宽度，随窗口缩放重排 |
| iPad 左右分隔 | 在同一输入视图内划分左右拇指键区，调整中间距离和键区宽度，两侧均可操作空格。中间仍占窗口，不能保证触摸穿透 |
| iPad 悬浮 | 系统决定窗口宽度、位置和移动，扩展自动切换紧凑布局。验证悬浮、停靠、分屏往返时组字、Shift 和手势状态连续 |

依据 [Apple 键盘布局规范](https://developer.apple.com/documentation/uikit/configuring-a-custom-keyboard-interface) 和 [iPad 分离与悬浮说明](https://support.apple.com/en-us/102513)，大屏和左右分隔可在扩展内切换，悬浮由系统控制。

### 符号与手势验收清单

- 逐键对照 `KeyboardLayouts.kt`、`FuyaoKeySwipe.kt` 和 `SwipeSymbolDirection.kt`。保留丰富符号、上划、下划和关闭四档。符号标注独立开关，丰富模式上下双标，普通模式保留适用的右上和底部位置。副标字号、普通与丰富模式划动距离分别调整。
- 保留长按映射与延迟、按键气泡、空格滑动移光标与快捷选词、中英键行为、Shift 划动 Tab、C/V 下划复制粘贴。受限时提供系统允许的操作。区分交给 Rime 的键和原字符直输，核验中文标点、英文半角、数字上划中文大写、下划全角、横屏数字区及回车不重复提交。
- 保留 38 类离线符号、表情、颜文字、最近使用、搜索、肤色、不支持字符过滤、字体补字、字号、格宽、行数和 Unicode 清单更新。按完整字符簇提交，缺字占位不写入正文。表情搜索使用独立会话。仅分发获授权的字体和图稿。
- 保留预输入编辑、候选展开、分页、单字、部首、笔画与表情筛选。工具栏按稳定功能标识排序，方案开关按选项名绑定。手指已按下时避免预测重排改变目标。

## 4. macOS 输入法与原生设置

使用 [InputMethodKit](https://developer.apple.com/documentation/inputmethodkit)。一个 `IMKServer` 管理各客户端的 `IMKInputController`，通过 `setMarkedText` 预编辑，`insertText` 确认上屏。使用不抢焦点的 AppKit 面板显示候选。按组字内的 UTF-16 偏移获取光标所在行，同一行对齐组字起点，换行或切屏时以新的插入点为起点。优先显示在文字下方，空间不足时上移或缩小可见区域。验证全屏、多屏、缩放和屏幕边缘定位。

默认紧凑横排，也支持分页横排和纵向排列。横排和展开列表共用每行候选数，按实际字宽排版。长词向右伸展，展开与收起时窗口等宽。淡入淡出和尺寸变化共用显示时钟，可在过渡中途改变方向。组字时支持方向键、翻页、鼠标和右键操作。上屏后只显示首个联想词，单按空格确认，其他操作取消联想。候选窗口与设置预览共用尺寸、字体顺序和绘制代码。浅色和深色分别配色，缺字按已安装字体顺序回退，最后使用系统字体。

输入法菜单提供方案、中英状态、模型、设置和快捷面板。用可配置的组合键或符号面板承接触屏操作，避开系统快捷键，不依赖全局键盘监听。支持逐应用记忆输入状态，切换窗口时隔离上下文。输入源注册与用户启用分开，个人安装可用 `~/Library/Input Methods/`，全机安装使用 `/Library/Input Methods/`。与鼠须管共用同步根目录，按安装标识交换词库快照。手动同步时可用设备名称设置本机安装标识。禁止共写活跃数据库。可在同一设备目录附加加密的个人学习记录和排序模型。

按应用切换和输入源提示参考 [Input Source Pro 的交互](https://github.com/runjuu/InputSourcePro/tree/9f83badd50526eb3ad43d6a6c52bb270def7bffc)，用 NSWorkspace、公开的 Text Input Sources 接口和 AppKit 实现。输入法进程只响应应用及输入源变更，切换前复核前台进程和安全输入状态，切换后回读实际输入源。切换规则不采集按键、宿主文本或浏览器地址。常驻图标和提示默认关闭。

设置采用 SwiftUI。iPhone 用 `NavigationStack` 和 `Form`，iPad 用 `NavigationSplitView`，Mac 用原生 `Settings` 场景。Mac 参照 Android 的设置分组，使用原生控件。“输入与模型”中的“输入模型”集中管理输入模式、万象、自研模型、动态词库和个人学习。“键盘”中的“键盘外观”负责皮肤与预览，“输入与快捷键”负责输入行为。iPhone 和 iPad 保留“布局与手势”“文字预测”和“个人学习”入口。

## 5. 听写、数据与隐私

**两个平台优先使用系统听写。** iOS/iPadOS 保留系统可用的听写入口，Mac 沿用系统听写快捷键。扩展不能直接访问麦克风，完全访问也不会授予录音权限。系统听写遵循系统语言、网络和隐私设置。首版无需下载语音模型、录音授权或独立语音服务。

只有系统听写不能覆盖明确的离线或语言需求时，才评估 SenseVoice-Small、Core ML 或已有 ONNX 模型。独立录音、按住说话、实时听写、确认面板和频谱均为可选扩展，仅在获准的 Mac 进程或用户独立打开的移动主应用内实现。不得从键盘强行拉起应用。可选语音不影响三档文字预测，也不阻塞交付。

- **方案与更新。** 保留全拼、双拼、九键、五笔、简繁、粤语、日语和英文直输等已安装方案的编码。支持排序、语言覆盖、YAML 编辑、可信本地导入和 FuyaoRime 全量或增量更新。首次由用户选源，无方案时保留基础直输。先恢复未完成事务，在暂存区部署验证后原子切换，保留安装标识、补丁和用户词库。分发版随包审核必要脚本，在线更新限配置与数据，遵守 [App Store 审核规范](https://developer.apple.com/app-store/review/guidelines/) 2.5.2、4.4.1 和 5.2.5。
- **共享数据。** 按 [完全访问规则](https://developer.apple.com/documentation/uikit/configuring-open-access-for-a-custom-keyboard)，未授权时扩展只读 App Group 的设置、已部署词库和模型，在自身沙盒维护可写数据。授权后可写回经校验的快照，撤回权限后恢复只读。联网、重型部署与训练由管理应用负责，离线和无完全访问均须能打字。
- **学习与剪贴板。** 预测与学习单独授权，学习默认关闭。敏感输入禁用，搜索和远程兼容场景不读宿主前文。仅在确认上屏后学习，无法确认时跳过。支持短语记忆、上下文关联、个人召回、误触统计、历史索引、增量训练和版本回滚。移动端主动粘贴，Mac 遵循 NSPasteboard 权限。保留历史、置顶、编辑、离线分词、多选与常用语。敏感内容遮罩，禁止分词和转存常用语。诊断不记录原文、候选、录音或逐键轨迹。
- **备份与同步。** 对照 Android 的加密 `.fkb`、`.fuyaokeyboardbackup` 和 WebDAV 协议做双向测试。支持用户授权目录、条件写入、来源去重、删除标记和后台调度。先验证归档，再预览可迁移分类，跳过平台专属资源并说明原因。写入后回读，失败回滚。凭据存 Keychain，按键校准和设备密钥不跨设备迁移。

## 6. 构建、签名与 CI

现有 [Android 工作流](../.github/workflows/ci.yml) 独立运行。拟新增 `.github/workflows/apple.yml` 和 `.github/workflows/apple-release.yml`。优先使用 [xcode-27 ARM64 镜像](https://github.com/actions/runner-images/blob/main/images/macos/xcode-27-arm64-Readme.md)，按版本解析 `DEVELOPER_DIR`，检查 Xcode、SDK 和原生依赖摘要。禁止静默切换工具链。

| 触发 | 拟执行操作 |
|---|---|
| Apple、共享资源、版本源或工作流相关 PR | 无签名编译四个目标，运行 Swift、布局、Rime、协议及隐私测试，不读取签名密钥 |
| `main`、`beta`、`beta/**` 相关推送及 `vY.M.P-beta…` 标签 | 可信构建签名 Beta，核验后留在 Actions Artifacts |
| 正式 `vY.M.P` 标签 | 忽略路径过滤，校验版本、提交和完整测试，归档并验签。上传、发布与公证分别授权 |
| 手动 | 选择平台和渠道，默认仅构建验证，不自动发布 |

产品版本读取 `Android/build-logic/convention/src/main/kotlin/Versions.kt`，核对 `Android/build-baseline.properties`。Apple 独立持久计数，同批仅预约一次，签名前写入 `CFBundleShortVersionString`、数字 `CFBundleVersion` 和展示号 `FuyaoBuildTrain`。主应用与扩展一致。正式基线只依据发布回执推进。

建议移动端主标识为 `ing.fuyaoskyrocket.keyboard`，扩展追加 `.extension`。Mac 管理应用和输入法分别追加 `.mac` 与 `.mac.inputmethod.Fuyao`。Beta 主标识追加 `.beta`，其扩展使用对应主标识前缀。隔离 App Group、Keychain 和签名配置。用受保护环境与临时钥匙串，核验架构、嵌套签名、授权、渠道、版本和 SHA-256，清理凭据。

`build/apple/` 按渠道和平台保存归档、符号、清单和校验结果。移动端自测使用已注册设备签名，TestFlight 和 App Store 走分发签名。Mac 对外分发按 [Apple 打包规范](https://developer.apple.com/documentation/xcode/packaging-mac-software-for-distribution) 和 [公证要求](https://developer.apple.com/documentation/security/notarizing-macos-software-before-distribution) 检查 Developer ID、加固运行时、PKG 及票据。Apple 产物与 Android 发布草稿分开。

在 `apple/scripts/` 统一提供以下入口。工程建立时先让本地和 CI 调用同一批脚本，签名步骤只在可信作业执行。

| 拟建脚本 | 输入和验收 |
|---|---|
| `build-native.sh` | 按 `apple/Native/Dependencies.lock` 校验源码和许可证，分别构建 iPhoneOS、iPhoneSimulator 与 macOS 切片，验证 librime、Lua、OpenCC 和 Rime 插件 |
| `test.sh` | 运行 Swift 单测、合成方案回放和跨端兼容测试。对照 Android 的 `FuyaoKeySwipeTest`、`PickerGridTest` 和 `CandidateFilterTest` 逐项核对动作、字符簇和选词索引 |
| `build.sh`、`reserve-build-number.py` | 使用锁和持久计数为同批目标预留一次编号。分别构建 iOS 主应用及扩展、Mac 管理应用及输入法，编译检查不占用分发编号 |
| `package-macos.sh`、`verify-artifacts.sh` | 生成 Mac 安装包，并分别检查移动应用、嵌套扩展和 Mac 产物。签名后禁止改写包内文件 |

## 7. 分批交付与验收

| 批次 | 可验收成果 |
|---|---|
| 1. 基础输入 | 四个目标可编译，Swift 能创建 Rime 会话，用合成方案完成中文组字、选词、撤销和英文直输。CI 可复现 |
| 2. 平台可行性 | 真机验证完整 FuyaoRime 词库、Core ML、Apple 模型、完全访问开关、内存压力及回退。记录机型类别、系统、延迟与峰值，数据脱敏 |
| 3. iPhone | 原生键面、全部符号开关、触控、候选与预览通过逐键对照和人工验收 |
| 4. iPad | 全尺寸、左右分隔及系统悬浮在横竖屏和多窗口下保持可输入 |
| 5. Mac | 原生菜单、快捷键、候选定位和应用切换通过客户端兼容验证 |
| 6. 管理与工具 | 原生设置、方案部署、表情搜索、剪贴板、常用语、系统听写与隐私限制可验证 |
| 7. 预测与学习 | 三档切换、语言限制、过期请求取消和本地学习回滚通过。不可用能力有明确原因 |
| 8. 跨设备数据 | Android 与 Apple 备份双向恢复，模拟并发写入、授权撤回、损坏归档和中途退出后数据可恢复 |
| 9. 分发 | 独立核验签名、安装、升级、输入源启用和设备体验，按授权分发 |

CI 只用合成数据和测试模型。视觉、系统听写、真实模型调用、内存上限和第三方宿主输入行为需要单独的设备验收。
