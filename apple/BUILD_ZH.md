[English](BUILD.md) | 简体中文

# Apple 版构建与验收

iPhone 和 iPad 共用 FuyaoKeyboard 与 FuyaoKeyboardExtension。Mac 上的 FuyaoKeyboardMac 负责设置，FuyaoInputMethod 作为独立输入源。四个目标使用 [Swift 共享核心](Package.swift)。平台范围与验收要求见[建设方案](PLAN_ZH.md)，签名环境和触发条件见[自动构建](CI_ZH.md)。

## 无签名编译

在 Apple Silicon Mac 上选择 Xcode 27.2（27B52），使用 Swift 6.4、27.2 SDK 和 Python 3.11 或更高版本。最低部署版本为 iOS、iPadOS 和 macOS 27.0。多版本 Xcode 可按当前终端设置 DEVELOPER_DIR。脚本不会修改全局 Xcode 选择。

从仓库根目录运行以下命令。第一条准备原生依赖、检查共享数据和版本规则并运行 Swift 测试。第二条编译 iPhoneOS、iPhoneSimulator 和 Mac 的 arm64 目标，检查主应用、嵌套扩展和输入法。

~~~sh
bash apple/scripts/test.sh
bash apple/scripts/build.sh all
~~~

首次构建需联网获取已锁定的依赖。工具链、依赖摘要、测试或包内字段不匹配时，脚本会报错退出。单平台可将 all 换为 ios、simulator 或 macos。默认使用 Debug（Beta），在构建命令前设置 FUYAO_BUILD_PHASE=release 可验证 Release。两种检查均不签名、不占用分发编号，不启动模拟器或设备。成功时每个包输出一条 JSON 记录，signatureVerified 为 false。核验记录在仓库根目录的 build/apple/unsigned/ 下。

准备依赖后可打开 [FuyaoKeyboard.xcodeproj](FuyaoKeyboard.xcodeproj)。Xcode 直接构建使用本地检查生成的版本预览。共享 Scheme 支持独立编译输入法、设置应用和扩展。安装到移动设备时需要为主应用和扩展配置相同团队、匹配的开发描述文件、App Group 和钥匙串访问组。个人设置可放在已忽略的 Config/Local.xcconfig，切勿提交签名资料。

## 方案、模型与数据

初次使用在“输入方案”中选取本地可信 ZIP 或下载 FuyaoRime。导入后在暂存目录部署，成功后切换到新快照。可编辑 YAML 并恢复上一版。只运行随应用提供的脚本。九键需要在方案列表启用 t9。未安装方案时可直接输入英文。听写使用系统入口，不申请麦克风权限。

“文字预测”可选传统、本地小模型或 Apple Intelligence。本地小模型使用独立 FuyaoKeyboardLM 工程的 format 4 导出包。使用隔离的 Python 环境和该工程的 pipeline、apple 可选依赖。在其根目录运行下列命令，五个变量依次指向主干检查点、对齐权重、特征目录、分词目录和未使用过的输出目录。

~~~sh
python -m fuyao_keyboard_lm.export.coreml "$CHECKPOINT" "$ALIGNMENT" "$FEATURES" "$TOKENS" "$OUTPUT"
~~~

检查点和输出应在该工程的 artifacts/ 下，特征和分词目录应在 data/ 下。工具检查权重与词表的对应关系，验证主干增量推理、重排和后继预测。校验成功后可在设置中导入生成的 KeyboardCoreML.zip。Android ONNX 包与 Apple 包格式不同。真实权重、词典、语料和模型包不提交到键盘仓库。

默认测试仅使用合成数据。可将 FUYAO_TEST_RIME 和 FUYAO_TEST_MODEL 设为完整 FuyaoRime ZIP 和 KeyboardCoreML.zip 的绝对路径，再执行测试脚本。完整回放在临时副本中启用九键，分别验证全拼、小鹤双拼和九键的首选、提交与取消，退出时删除测试目录。模型测试检查实际导入、重排、联想和坏包回滚。未提供对应文件时跳过该项。

个人学习默认关闭。需要生成或恢复 Rime 词库时，在“个人学习”中请求同步，下次进入获准学习的输入会话时处理。管理应用只交换同步快照，不打开运行中的数据库。加密 .fkb 可迁移剪贴板、常用语、Rime 快照、学习记录和个人词库，也可恢复单独的上下文关联。恢复前核对分类和跳过项目。剪贴板恢复会替换现有历史。设备校准、密钥、Android 专属设置和模型不直接迁移。目录与 HTTPS WebDAV 同步处理学习数据和可选词库快照。后台调度时间由系统决定。

## 签名与分发

产品版本和发布基线分别来自 [Versions.kt](../Android/build-logic/convention/src/main/kotlin/Versions.kt) 与 [build-baseline.properties](../Android/build-baseline.properties)。Apple 的本地持久计数位于 apple/.build-counter，不能用清理构建目录的方式重置。签名构建通过 [reserve-build-number.py](scripts/reserve-build-number.py) 统一预留一次，再由 Xcode 在签名前写入四个目标。同一批次的数字构建号与展示号一致。正式发布后按核验过的发布回执更新基线。

显式设置 FUYAO_SIGN=1 后，构建脚本才会签名归档。需要 DEVELOPMENT_TEAM，移动端需要 FUYAO_IOS_IDENTITY、IOS_PROFILE、EXTENSION_PROFILE，Mac 需要 FUYAO_MAC_IDENTITY、FUYAO_INSTALLER_IDENTITY、MAC_PROFILE、IME_PROFILE。使用已配置的签名身份和匹配的描述文件。归档、符号和核验记录位于 build/apple/ 下对应的渠道、平台和编号目录。检查记录中的提交、签名、架构、版本、应用组及 SHA-256。签名后不修改包内文件。

### Mac 单包安装

构建目标为 `macos` 或 `all` 时，构建脚本默认调用[安装包脚本](scripts/package-macos.sh)，把同一批次的设置应用和输入法装进一个适用于 Apple Silicon、macOS 27 及以上版本的 PKG。设置应用安装到 `/Applications/`，输入法安装到 `/Library/Input Methods/`。Beta 的两个应用文件名都带有 ` Beta` 后缀，与正式版分开安装。升级时核对标识和版本，保留沙盒及共享数据。安装包不运行后台脚本。打开设置应用的“开始使用”时，如果系统还未识别输入法，应用会校验配套输入法的签名团队、标识和构建号，再为当前用户注册。手动安装仍可选取输入法应用。用户在系统设置的“键盘”中添加输入源，再按需部署自己的输入方案。

签名构建使用同一团队的 Developer ID Application 和 Developer ID Installer 身份。执行 `FUYAO_SIGN=1 bash apple/scripts/build.sh macos` 后，在 `build/apple/<渠道>/macos/<编号>/` 取一个 PKG 即可。另存的 Xcode 归档、符号及验证记录用于追溯。构建会检查安装包签名，拆包对比完整内容，并再次核验两个应用。脚本不安装、不提交公证。对外分发前还需核查公证、票据以及脚本和素材许可。

无签名检查也会组装并拆检 `build/apple/unsigned/<渠道>/macos/*-unsigned.pkg`。这份可重新生成的文件仅用于检查结构，不能用于安装验收或分发。签名流程缺少身份或验证失败时会停止。

## 依赖与清理

[原生构建](Native/build.py)按[依赖锁](Native/Dependencies.lock)校验上游 librime 1.18 静态制品、源码、插件和许可，替换受限 Lua 组件和资源路径解析器，并输出三种 arm64 切片。OpenCC 和许可随 RimeKit 资源包交付。所选 rime-ice 和 FuyaoRime 脚本保留 GPL-3.0 许可。ZIPFoundation 使用 [MIT 许可](Notices/ZIPFoundation.txt)。键面与符号表从 Android 源数据生成，修改源数据后在仓库根目录运行 python3 shared/generate-keyboard-catalog.py，再以 --check 核对。

清理时只移除不再需要的临时编译产物，保留签名归档、计数、个人配置和用户数据。删除原生缓存后重新运行测试脚本。设置首启、完全访问开关、触控、VoiceOver、听写、Apple Intelligence、输入法激活、多屏定位、真实 WebDAV、扩展内存峰值及升级兼容性需在对应系统上另行验收。
