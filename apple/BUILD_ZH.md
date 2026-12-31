[English](BUILD.md) | 简体中文

# Apple 版构建与验收

iPhone 和 iPad 共用 FuyaoKeyboard 与 FuyaoKeyboardExtension。Mac 上的 FuyaoKeyboardMac 负责设置，FuyaoInputMethod 作为独立输入源。四个目标使用 [Swift 共享核心](Package.swift)。平台范围与验收要求见[建设方案](PLAN_ZH.md)，签名环境和触发条件见[自动构建](CI_ZH.md)。

## 无签名编译

在 Apple Silicon Mac 上选择 Xcode 27.2（27B52），使用 Swift 6.4、27.2 SDK 和 Python 3.11 或更高版本。最低部署版本为 iOS、iPadOS 和 macOS 27.0。多版本 Xcode 可按当前终端设置 DEVELOPER_DIR。脚本不会修改全局 Xcode 选择。

从仓库根目录运行以下命令。第一条准备原生依赖、检查共享数据和版本规则并运行 Swift 测试。第二条编译 iPhoneOS、iPhoneSimulator 和 Mac 的 arm64 目标，检查主应用、嵌套扩展和输入法。

~~~sh
bash apple/scripts/test.sh
FUYAO_SIGN=0 bash apple/scripts/build.sh all
~~~

FuyaoKeyboard 和 FuyaoKeyboardMac 已为共用的 SwiftUI 设置界面接入 [SF Giant](https://github.com/edwardsanchez/sf-giant)。首次用命令行编译应用前，请在 Xcode 中打开 [FuyaoKeyboard.xcodeproj](FuyaoKeyboard.xcodeproj)，构建任一主应用，按提示审核 `SFGiantBaker` 插件。确认信任后，命令行构建才能通过插件验证。两个应用都要保留 `Settings/Assets.xcassets`，以便 Xcode 编译插件生成的图标。

首次构建需联网获取已锁定的依赖。工具链、依赖摘要、测试或包内字段不匹配时，脚本会报错退出。单平台可将 all 换为 ios、simulator 或 macos。默认使用 Debug（Beta），在构建命令前设置 FUYAO_BUILD_PHASE=release 可验证 Release。两种检查均不签名、不占用分发编号，不启动模拟器或设备。成功时每个包输出一条 JSON 记录，signatureVerified 为 false。核验记录在仓库根目录的 build/apple/unsigned/ 下。

准备依赖后可打开 [FuyaoKeyboard.xcodeproj](FuyaoKeyboard.xcodeproj)。Xcode 直接构建使用本地检查生成的版本预览。共享 Scheme 支持独立编译输入法、设置应用和扩展。安装到移动设备时需要为主应用和扩展配置相同团队、匹配的开发描述文件、App Group 和钥匙串访问组。个人设置可放在已忽略的 Config/Local.xcconfig，切勿提交签名资料。

## 方案、模型与数据

### 滑动删除

在“布局与手势”中可试用退格键刻度尺。向键盘内部滑动扩大范围，回滑缩小，回到起点取消，松手确认。默认按词删除，关闭“按词滑动删除”后逐个字符删除。静止长按可连删，拖动后从当时的光标处开始预览。已连删的部分不会恢复。

iOS 和 iPadOS 的键盘扩展不能设置第三方输入框的任意选区。预览只在键盘内显示。松手后会核对文稿、选区和光标两侧的文本，逐次退格。输入框拒绝读取或未确认编辑时停止，前面已确认的退格仍然生效。安全输入、远程兼容和已有选区不读取正文做预览。组字、表情搜索和转换草稿只处理各自的临时内容。

### 方案与模型

在“开始使用”的“界面语言”中可选择跟随系统、简体中文或 English。设置窗口即时切换，键盘和输入法菜单在下次打开时读取选择。界面语言不改变 Rime 方案或输入语言。

首次使用时从“开始使用”选择下载 FuyaoRime、导入本地 ZIP、导入本地文件夹或从备份恢复。下载前可核对版本、配置包、可用增量包和万象模型包的压缩大小。文件夹须直接包含 default.yaml，不能包含链接。只导入受支持的配置与词库数据，跳过个人库、安装标识和外部脚本。备份按清单选择词库快照、学习记录、个人词库、常用语与剪贴板历史，方案与模型另行安装。导入后在暂存目录部署，成功后切换到新快照。可编辑 YAML 并恢复上一版。只运行随应用提供的脚本。九键需要在方案列表启用 t9。未安装方案时可直接输入英文。听写使用系统入口，不申请麦克风权限。

新安装默认选择键盘专用版和混合增强。新版专用包可单独离线导入，缺少万象模型时仍能输入。可同时选中专用包和同版万象模型 ZIP，或在“输入方案”中单独导入匹配的模型 ZIP。“下载并启用万象模型”按已装方案版本取回模型。在线更新按模式决定是否下载，匹配的文件通过摘要和大小校验后复用。关闭万象时保留已安装的模型。旧版专用包沿用原有校验要求，完整版已包含万象。切换包类型使用整包，同类型更新才使用匹配基线的增量包。

从“开始使用”打开“选择输入模式与导入自研模型”。传统输入关闭自研预测，可单独启用全拼万象模型。智能输入使用自研预测，关闭万象。混合增强使用全拼万象模型生成候选，再用自研模型重排和联想。Apple Intelligence 仍可单独选择，并保留本地回退开关。缺少自研模型时显示原始 Rime 候选。在“文字预测”中导入 KeyboardCoreML.zip，可查看格式、权重标识和本机占用。点“应用输入模式”后核对全拼万象状态与最近实际预测。Mac 菜单切换如需重新部署，会转到设置应用确认。第三方方案保留原来的语法配置。

“文字预测”中的“智能转换候选”适用于所有输入模式。输入“一点五倍速”或“两百块”，在首选后点选“1.5倍速”或“200块钱”。也可以选中文字或保留完整组字，打开“转换工具”编辑并选择结果。iPhone 和 iPad 使用工具栏或组字栏按钮，Mac 使用快捷面板或 ⌃⌥T，可在“候选与快捷键”中修改。工具内可以直接输入算式、U+ 编码或拆字拼音。清空输入可选日期、时间戳和 UUID。取消时保留原来的组字。

### Core ML 模型兼容性

iPhone、iPad 和 Mac 通过 KeyboardModel 的 rank、predict、correct 和 generate 处理候选排序、联想、纠错和路径生成。兼容旧的 Format 4。V6 使用 Format 5，模型版本和键盘版本相互独立。只要运行时和模型接口兼容，即可在“文字预测”中更换模型包。

Format 5 清单要求运行时 fuyao-gqa-v1、v6 排序器、ranking、prediction、correction、generation 和 abbreviation 五项能力。导入会检查文件摘要、架构、16 个候选槽、64 个词元的运行窗口、Decoder、Joint、Future 三张图的输入输出，并在切换前试运行。导入失败时保留原包。

V6.1 使用 Format 6、运行时 fuyao-gqa-v2 和 v61 排序器，增加 lattice 能力。支持 6、12 或 16 层主干，导入时核对层数、前馈层尺寸、参数量和实际缓存形状。ZIP 和解压后总大小分别不得超过 160 MiB。search.bin 存放两张词边界向量表，搜索时结合前文给拼音路径打分，并分别为全拼和简拼保留名额。小鹤双拼和九键仅在读音路径唯一或由原生候选消歧时参与拼音扩展，其他情况保留原编码。键盘在同一输入框内复用未改变的拼音前缀和前文缓存，切换方案或结束会话即清除。设备过热或开启低电量模式时缩小搜索范围。

V7 实验包 `7.0.0-preview.1` 使用六层 Format 6。请在“文字预测”中导入 `KeyboardCoreML.zip`。本版键盘完成模型校验后即可启用增强搜索，动态词库可单独安装。简拼优先保留完整词语，九键无法直接确定读音时会用前八个原生候选检查分词及逐字读音。多种解释仍有冲突时保留原编码。预览包供本地试用，完整输入效果尚待验收。

在“文字预测”中点“导入模型或动态词库…”，可单独导入发布者签名的 knowledge.zip。管理应用验签、检查版本与读音，再原子切换。选择“恢复上一版动态词库”可回滚。扩展只读映射词库，个人数据保持独立。搭配 Format 6 后支持缩写单字组句以及 USB3.0接口、5G网络等混输候选。完整对齐的简拼须有足够上下文和模型证据才能成为首选。缺音补全与混输新词须点选，个人排序不能推翻已保护的首选。

paths.tsv 每行依次为中文词、空格分隔的逐字拼音和频次，字段以制表符分隔。文件最多 2 MiB、40,000 行。全拼方案可补充整词、连续首字母和全简混合路径，保留原生候选的数字编号。模型拒绝提升时保留原首选。

自研模型由独立的 FuyaoKeyboardLM 工程导出。使用隔离的 Python 环境和该工程的 pipeline、apple 可选依赖。在其根目录运行下列命令，五个变量依次指向主干检查点、对齐权重、特征目录、分词目录和未使用过的输出目录。

~~~sh
python -m fuyao_keyboard_lm.export.coreml "$CHECKPOINT" "$ALIGNMENT" "$FEATURES" "$TOKENS" "$OUTPUT"
~~~

检查点和输出应在该工程的 artifacts/ 下，特征和分词目录应在 data/ 下。工具检查权重与词表的对应关系，验证主干增量推理、重排和后继预测。校验成功后可在设置中导入生成的 KeyboardCoreML.zip。Android ONNX 包与 Apple 包格式不同。真实权重、词典、语料和模型包不提交到键盘仓库。

默认测试仅使用合成数据。可将 FUYAO_TEST_RIME 和 FUYAO_TEST_MODEL 设为完整 FuyaoRime ZIP 和 KeyboardCoreML.zip 的绝对路径，再执行测试脚本。回放专用版时，FUYAO_TEST_RIME 指向专用 ZIP，新版专用包可单独回放。双包回放时另将 FUYAO_TEST_RIME_MODEL 设为同版万象模型 ZIP 的绝对路径。将 FUYAO_TEST_OPTIONAL_RIME 指向可选万象的专用 ZIP，并提供同版模型，可检查补装、启停、回滚和编译后的语法设置。两个新版包都检查七种双拼的金额转换、全拼和九键的倍速转换，以及跨方案拆字。完整回放在临时副本中启用九键，分别验证全拼、小鹤双拼和九键的首选、提交与取消，退出时删除测试目录。模型测试检查实际导入、重排、联想和坏包回滚。未提供对应文件时跳过该项。使用含测试词条的 V6 包时，同时设置 FUYAO_TEST_V6_PATHS=1、FUYAO_TEST_MODEL 和 FUYAO_TEST_RIME 可回放 jwyqcf、fyjp 和 xa。该检查只验证模型与输入法的调用、选词和提交。

在 Apple Intelligence 模式下，键盘暂停记录个人短语、选词排序和纠错，也暂停写入 Rime 个人词库。即使本次预测回退到本地模型，也保持只读。切换到其他模式后按原设置恢复学习。旧版记录无法区分预测来源，升级后重新统计可训练样本。原记录和可回滚的模型仍保留，新训练不继承来源不明的样本或权重。

普通上屏的默认首选仅用于保护原排序，明确改选才写入比较样本。时间权重按 45 天指数衰减。累计至少 500 个有效改选且训练侧有至少 400 个含上下文或编码摘要的样本后，可在本机比较 48 输入、8 隐藏单元的排序网络。只有时间留出验证改善时才保留网络。模型与回滚数据保存在本机加密存储中。

个人学习默认关闭。开启个人学习后，“空闲时自动训练”默认打开，也可单独关闭。个人排序至少需要 8 次确认上屏的有效改选，同一个词最多计入 4 次。训练和验证都要覆盖不同词，最近五分之一的样本只用于验证，至少留出 4 次。排序损失改善、前后两段验证表现均未退步且没有明显压低用户反复接受的首选时，才启用新版本。后续自动训练需要新样本，并与上次训练至少间隔 6 小时。仍可手动训练或恢复上一版。

iPhone 和 iPad 由管理应用在空闲时或系统授予的后台处理时段训练，键盘扩展只记录获准学习的选词。Mac 输入法也可在停止打字后于后台训练。低电量模式或设备过热时暂缓自动训练，无须充电或联网。

需要生成或恢复 Rime 词库时，在“个人学习”中请求同步，下次进入获准学习的输入会话时处理。管理应用只交换同步快照，不打开运行中的数据库。加密 .fkb 可迁移剪贴板、常用语、Rime 快照、学习记录和个人词库，也可恢复单独的上下文关联。恢复前核对分类和跳过项目。剪贴板恢复会替换现有历史。设备校准、密钥、Android 专属设置和模型不直接迁移。目录与 HTTPS WebDAV 同步处理学习数据和可选词库快照。后台调度时间由系统决定。

## 外观与内存验收

在“布局与手势”或 Mac 的“候选与快捷键”中切换跟随系统、浅色和深色预览。预览不修改宿主应用的外观，也不读取剪贴板。iPhone 和 iPad 试按字母、上下划、长按并滑动选符号，再在“开始使用”的试输入框里核对实际效果。扩展使用 [系统键盘材质](https://developer.apple.com/documentation/uikit/uiinputview/style/keyboard)，预览使用标准模糊材质。实际背景由系统与宿主共同决定。

| 场景 | 检查重点 |
|---|---|
| iPhone 横竖屏、iPad 全宽、左右分隔、悬浮与分屏 | 切换时组字和大写状态连续，气泡不越过键盘边界。字号放大后仍能切换符号分类和候选筛选方式。 |
| Mac 候选窗口 | 切换横竖排列、编码和注释，在浅色、深色、全屏和多屏边缘检查背景模糊与高亮。用方向键、数字键、空格和鼠标分别验证选词，确认焦点留在原输入框。 |
| 辅助功能 | 用 VoiceOver 核对按键和长按操作。分别启用增强对比度、降低透明度和减弱动态效果，再组合检查。按住候选时，预测不得移动当前目标。 |

在真机上用 Xcode 或 Instruments 观察 `FuyaoKeyboardExtension` 进程，分别记录冷启动、连续组字、切换方案、表情搜索、长文本分词和收起键盘后的占用。用相同样本比较传统、本地和系统模型。只保留脱敏的峰值、耗时和回退状态，避免记录输入正文。设备内存上限会变动，详见 [Apple 的键盘扩展说明](https://developer.apple.com/documentation/uikit/creating-a-custom-keyboard)。

移动端本地模型采用 CPU 推理，按需加载重排和联想网络。运行时在冷启动和解码期间分别检查 24 MiB 与 6 MiB 的剩余空间，使用系统提供的[即时可用内存](https://developer.apple.com/documentation/os/os_proc_available_memory)。这些值是当前实现的预留量。余量不足或收到内存警告时，应保留 Rime 原始候选，能够继续输入且不重复上屏。关闭后重新打开键盘，确认可再次使用模型。

## 签名与分发

产品版本和发布基线分别来自 [Versions.kt](../Android/build-logic/convention/src/main/kotlin/Versions.kt) 与 [build-baseline.properties](../Android/build-baseline.properties)。Apple 的本地持久计数位于 apple/.build-counter，不能用清理构建目录的方式重置。签名构建通过 [reserve-build-number.py](scripts/reserve-build-number.py) 统一预留一次，再由 Xcode 在签名前写入四个目标。同一批次的数字构建号与展示号一致。正式发布后按核验过的发布回执更新基线。

显式设置 FUYAO_SIGN=1 后，构建脚本才会签名归档。需要 DEVELOPMENT_TEAM，移动端需要 FUYAO_IOS_IDENTITY、IOS_PROFILE、EXTENSION_PROFILE，Mac 需要 FUYAO_MAC_IDENTITY、FUYAO_INSTALLER_IDENTITY、MAC_PROFILE、IME_PROFILE。使用已配置的签名身份和匹配的描述文件。归档、符号和核验记录位于 build/apple/ 下对应的渠道、平台和编号目录。检查记录中的提交、签名、架构、版本、应用组及 SHA-256。签名后不修改包内文件。

### Mac 单包安装

构建目标为 `macos` 或 `all` 时，构建脚本默认调用[安装包脚本](scripts/package-macos.sh)，把同一批次的设置应用和输入法装进一个适用于 Apple Silicon、macOS 27 及以上版本的 PKG。设置应用安装为 `/Applications/Fuyao Keyboard.app`，输入法安装到 `/Library/Input Methods/`。Beta 的两个应用文件名都带有 ` Beta` 后缀，与正式版分开安装。[安装前脚本](scripts/preinstall-macos.sh)先核对已有输入法的渠道和标识，支持从 `.mac.inputmethod` 升级到 `.mac.inputmethod.Fuyao`，保留输入源 ID 和方案目录。

如果设置应用仍叫 `FuyaoKeyboardMac.app` 或 `FuyaoKeyboardMac Beta.app`，脚本会核对应用标识、可执行文件和版本，再在原目录改成同渠道的新名称。新旧路径同时存在、旧版构建号更高或路径校验失败时，脚本会中止安装并保留原文件。构建会在临时目录验证旧路径迁移和文件完整性。

打开设置应用的“开始使用”时，如果系统还未识别输入法，应用会校验配套输入法的签名、标识和构建号，再为当前用户注册并回读系统输入源列表。手动安装仍可选取输入法应用。点按“添加到输入源”后，应用依次请求启用输入法和简体中文模式，核对系统已启用列表，保留当前输入源。若系统需要确认，打开“系统设置”的“键盘”，在“输入源”旁点按“编辑”和加号，选择“简体中文”中的“Fuyao Keyboard – 简体”。升级后若列表仍显示旧内容，重新打开系统设置。

签名构建使用同一团队的 Developer ID Application 和 Developer ID Installer 身份。执行 `FUYAO_SIGN=1 bash apple/scripts/build.sh macos` 后，在 `build/apple/<渠道>/macos/<编号>/` 取一个 PKG 即可。另存的 Xcode 归档、符号及验证记录用于追溯。构建会检查安装包签名，拆包对比完整内容，并再次核验两个应用。脚本不安装、不提交公证。对外分发前还需核查公证、票据以及脚本和素材许可。

在本机单独执行 `bash apple/scripts/build.sh macos`，默认生成一个 Beta 测试安装包。覆盖已有的 Release 测试版时，执行 `FUYAO_BUILD_PHASE=release bash apple/scripts/build.sh macos`。从 `build/apple/local/<渠道>/macos/` 取一个 `*-local-unsigned.pkg`。Xcode 为两个应用做本机临时签名，设置应用还会核对输入法的代码签名摘要。安装包本身未签名、未公证，仅用于本机测试。构建不安装应用，也不占用分发编号。

本机测试版没有 App Sandbox 和 App Group 授权。设置应用和输入法使用当前用户“应用程序支持”下同一渠道的目录，Beta 和 Release 各自独立。切换到团队签名版后需在对应的 App Group 中重新导入方案。需要共享钥匙串的功能应在团队签名版验收。

可显式设置 `FUYAO_SIGN=local` 生成上述本机测试包。CI 验证、`all` 和显式设置 `FUYAO_SIGN=0` 的构建仍默认执行无签名检查，组装并拆检 `build/apple/unsigned/<渠道>/macos/*-unsigned.pkg`。这份文件仅用于检查结构，不能用于安装验收或分发。分发签名流程缺少身份或验证失败时会停止。

## 依赖与清理

[原生构建](Native/build.py)按[依赖锁](Native/Dependencies.lock)校验上游 librime 1.18 静态制品、源码、插件和许可，替换受限 Lua 组件和资源路径解析器，并输出三种 arm64 切片。OpenCC 和许可随 RimeKit 资源包交付。所选 rime-ice 和 FuyaoRime 脚本保留 GPL-3.0 许可。ZIPFoundation 使用 [MIT 许可](Notices/ZIPFoundation.txt)。键面与符号表从 Android 源数据生成，修改源数据后在仓库根目录运行 python3 shared/generate-keyboard-catalog.py，再以 --check 核对。

清理时只移除不再需要的临时编译产物，保留签名归档、计数、个人配置和用户数据。删除原生缓存后重新运行测试脚本。设置首启、完全访问开关、触控、VoiceOver、听写、Apple Intelligence、输入法激活、多屏定位、真实 WebDAV、扩展内存峰值及升级兼容性需在对应系统上另行验收。
