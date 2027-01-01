# FuyaoKeyboard 项目约定

Apple 工程先读[平台方案](apple/PLAN_ZH.md)。Android 专项构建和界面规则仅适用于 `android/`。

Android 工程按下列主题先读[专项约定](agent-guides/topics.md)相关二级节，含调用方、测试和构包。APK、CI、变体同时查语音、MIUI 与 Rime。语音识别仅在非导出的 `:inference` 进程按需加载，禁止在键盘进程初始化。保留隐私遮罩和输入串行化。
- 原生接口、输入方案、Rime 部署与备份
- 键盘布局、皮肤、候选、工具栏、预览及静态分析
- 表情、符号、字体与索引
- 听写、语音包、波形与构建维度
- 应用设置、导航、引导与系统入口
- HyperOS、MIUI、Dock、振动与输入法接入

- 查阅当前实现、[构建与签名](docs/BUILD_ZH.md)和[使用指南](docs/GUIDE_ZH.md)。只维护稳定的项目约定，不保留 AI 执行日志和续做提示词。
- 根目录 `AGENTS.md` 随项目源码纳入 Git 管理。项目规则使用仓库相对路径，不写入个人目录、凭据或本机专用设置。`.idea/`、`.vscode/`、本地 SDK 和签名配置不入库，保留 `android/signing.properties.example`。
- 仅供参考、无需参与构建的源码、调研材料和历史归档统一放在根目录 `reference/`，由 `.gitignore` 排除。新检出目录没有本地参考资料时，以源码与提取工具固定的输入为准，不把缺失材料列为构建依赖。

## 版本号与升级规则

- 核对最近正式发布、当前批次、指定目标、冻结与项目特例。声明公开 API，按 [SemVer 2.0.0](https://semver.org/) 校验 `Y.M.P[-预发布][+元数据]`，首段改用年度，首个稳定版确立公开 API。沿用传统 SemVer 的项目以 0.y.z 为初期开发，1.0.0 确立公开 API。新建或获准换年按目标发布日期取 Y，1–5 月取当年末两位，6–12 月取次年末两位。既有 Y 仅明确换年或指定目标才改，换年清零 M、P。破坏兼容须说明影响与迁移方案，确认新年度或保持兼容，不得降作 M/P。
- 三段非负十进制，不补零、不进位。后缀由非空标识以点分隔，仅含 ASCII 字母、数字、连字符，纯数字预发布段禁前导零。三段逐项按数值比较，同版本预发布低于正式，预发布逐段比较，数字按值且低于非数字，其余按 ASCII，同前缀段多者高，忽略元数据。仅无后缀的展示值逐级省略末尾零段，至少保留 Y。已发布内容不可覆盖。
- 按成熟度、累计未发布行为变化、架构与数据兼容性、影响、风险及验证定级，不按数量或标签。每批只升最高一级一次。兼容新增或弃用公开功能升 M，重大内部改进可提议升 M。先给可审查变更、前后版本、依据与影响，获准才 M+1、P 清零。已授权不重问，待批继续授权工作，保持原版，禁改升 P。仅兼容修复在发版或获准升版时自动 P+1。提交、构建、重试及非产品改动不触发升版。
- 未获准升版只推进构建。按最近正式回执 T、序号 r，第 k 批 n=r+k−1，同批一次。Beta 固定 T 拼接 9 和 n。新正式版字母按目标 M 从 0 起取 A…Z、AA…，同年禁倒退。升 P 用 max(r+1,n)，纠正历史字母不重置序号。升 M 或换年用 k，换年数字加一回 A。历史回执不可改。
- 按渠道识别标记，不凭数字含 9 判断。Beta 用独立包名后缀 `.beta` 和应用名后缀 ` Beta`，仅替换 Debug 对外名称，保留调试能力、诊断与签名隔离。末版 Beta 和正式版使用同一份业务源码，正式版关闭调试。Android versionCode 后缀对应构建号数字部分（含 Beta 标记 9），同包递增，跨包不强求递增。
- 用项目权威工具同步清单、锁与派生文件，核对新发布标题、日志、提交与标签。项目特例优先，自动化冲突先说明。协议、API、数据、内容与依赖版本独立。交代前后版本或未改、依据与验证。
- 产品版本取自 `android/build-logic/convention/src/main/kotlin/Versions.kt`。共享 APK 插件按 `android/build-baseline.properties` 和本地计数分配构建号。按[打包规则](docs/BUILD_ZH.md)核验 FuyaoUI 插件与 `android/tools/release.py`，标签前检查正式基线，发布后仅凭正式回执同步。

## 项目档案

- 从 Git 根目录的 `android/` 执行 Gradle、原生构建和打包工具。其 `settings.gradle.kts` 声明 `FuyaoKeyboard`，包含 `app`、`codegen`、`skins` 下的 Android 库和组合构建 `build-logic`。界面及频谱通过 [FuyaoUI 本地 Maven 制品](docs/BUILD_ZH.md)接入。
- 定位：基于 fcitx5-android 派生。输入方案按稳定 ID 混排原生和 Rime 引擎。新输入能力放在原生引擎，基础解码不依赖 Rime 或模型。Rime 默认使用方案原序，仅按方案授权重排原候选与上屏后预测。
- 本地构建命名：项目名 `FuyaoKeyboard`，应用名 `Fuyao Keyboard`，默认包名 `ing.fuyaoskyrocket.keyboard`，代码命名空间为 `ing.fuyaoskyrocket.keyboard`。Android 使用包名和服务类名保存输入法选择，保留原服务类作为兼容入口，逻辑放在 `input/KeyboardService.kt`。
- 上游：`https://github.com/fcitx5-android/fcitx5-android`，基线提交 `0f4ef1d5`。
- 最低系统和目标系统为 Android 17（API 37）。Miuix 0.9.5-rc06 要求编译平台 37.2。

## Android 关键约束

- 保留上游来源、许可证和版权声明。上游原始历史在本地归档，主分支保留 FuyaoKeyboard 项目开发记录。
- 应用图标由各变体的 `app_icon` 和 `app_icon_round` 别名指向主资源集的 `ic_launcher` 和 `ic_launcher_round`，输入法子类型直接引用 `ic_launcher`。更换图标时同步核对日夜底色、单色层、双语 README 引用的 `docs/icon_*_512.png` 和商店图 `android/store/play_store_512.png`。
- 界面语言使用 Android 的应用语言设置。输入语言列表取已启用且资源可用的输入方案和英文直输。按 profileId 保存语言、键位与模型，保留 Rime schemaId 供引擎选择。不同方案不新增 Android 输入法服务。字母副键、上下划、长按符号及横屏数字布局参考 FuyaoRime 的 FuyaoKey v2。
- 新增、修改或审查 Android 页面、滚动容器、导航栏、固定工具栏或输入框时，主动调用 `edge-to-edge` 技能。检查窗口延伸、完整滚动视口、系统栏与输入法（IME）避让及内容裁切。安全区留白优先放在 `verticalScroll` 内侧或列表的 `contentPadding` 中，避免缩小视口。公共布局问题优先在公共组件中修复。
- 设置与公共子页共用 `FuyaoNavHost` 和 `SettingsPages`。用 `fuyaoPage` 注册类型化路由，按当前条目读取参数和持有标题。
- 剪贴板敏感条目按偏好遮罩，始终跳过离线分词。原文和所选片段均经输入队列提交，清除提示不修改系统剪贴板与历史记录。置顶沿用剪贴板数据库，常用语单独存放在私有免备份目录，禁止将敏感条目保存为常用语。菜单颜色兼容主题颜色状态列表。
- 仅注册原主键盘的 `InputMethodService`。工具栏麦克风和 HyperOS 底栏的 `miui.intent.action.START_IME_VOICE_INPUT` 在当前输入法内共用语音入口，按上屏方式打开面板或在键盘内听写，不注册独立语音输入法，不切换输入法或 Rime 子类型。底栏广播使用随主服务注册、注销的非导出接收器，校验目标包名。切换键盘对应中英切换，切换语言打开方案列表。密码框和隐私输入框不打开语音面板。
- 不引入项目已有依赖能够覆盖的第三方库；网络请求用 `HttpURLConnection`，JSON 用 `kotlinx-serialization`。
- Gradle 仅保留 release 和 debug（Beta）。Beta 保留原生调试、BETA 角标与异常报告。正式版关闭调试并排除诊断库。签名配置仅存于受保护的本机文件和仓库加密 Secrets。先运行 `:app:testFuyaoReleaseUnitTest` 和 `git diff --check`。小米精简版同时检查 `:app:assembleMiuiLiteDebug` 和 `:app:assembleMiuiLiteRelease`。
- 本地打包 Beta（Gradle 的 debug 变体）时，在同一次 Gradle 调用中构建对应变体的签名 Beta 和 Release，分别核验签名。测试打包不升产品版本、不发布。推送到 `main`、`beta`、`beta/**` 或推送 `vY.M.P-beta…` 标签时，GitHub Actions 仅打包可调试的签名 Beta，产物保存在 Actions，不创建 Release。只有正式版本标签 `vY.M.P` 进入发布流程。 发布前校验签名 Release 与签名 Beta 的独立证书、包名、源码提交、构建号、ABI 和已复核的草稿摘要。
- CI 使用固定提交的 FuyaoUI 构建本地 Maven 制品，独立检出的 AppleLikeWavesKotlin 只运行上游测试，使用 `android/voice-native/fetch-qnn.sh` 准备校验过的组件。两种身份和两种模型交付方式各自生成四种 ABI 及通用包。Ubuntu 构建与发布任务直接调用 `$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager`，避免依赖 runner 的 `PATH`。仅发布经复核的草稿 APK 和 `SHA256SUMS`，不发布临时签名或未签名产物。
- 剪贴板数据库在应用启动时打开，Room 构造工厂直接引用 KSP 生成的 `ClipboardDatabase_Impl`。KSP 2.3.13 增量构建曾漏生成部分变体的数据库实现。调整 KSP、Room 或构建维度时，分别核对各变体的实现类、迁移代码和最终 APK，不能只用标准精简版单测判断其他变体。
- 编译通过不代表真机行为已验证。HyperOS 相关行为用 `STATIC_DONE`、`DEVICE_PENDING`、`UNVERIFIED` 标注，视觉效果和实际输入由人工验收。
- 按可独立审查的小功能或修复分批开发。每批完成必要验证后立即提交，再开始下一批。使用实际提交时间，不积压到最后集中提交。已获推送授权时逐批推送，默认不推送。创建 Release 和上传安装包分别按授权范围执行。

Public-safe rules only: relative paths, sanitized examples. Keep personal settings, credentials, device IDs, internal endpoints and ops notes out. Check diff and references before commit. Preserve safety checks.
