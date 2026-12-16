# FuyaoKeyboard 项目约定

按下列主题先读[专项约定](agent-guides/topics.md)相关二级节，含调用方、测试和构包。APK、CI、变体同时查语音、MIUI 与 Rime。语音识别仅在非导出的 `:inference` 进程按需加载，禁止在键盘进程初始化。保留隐私遮罩和输入串行化。
- 原生接口、输入方案、Rime 部署与备份
- 键盘布局、皮肤、候选、工具栏、预览及静态分析
- 表情、符号、字体与索引
- 听写、语音包、波形与构建维度
- 应用设置、导航、引导与系统入口
- HyperOS、MIUI、Dock、振动与输入法接入

- 修改前查 `docs/PLAN.md` 的结论、阶段计划、交付要求及第八节当前状态和待验项，研究与历史按关联主题补读，依阶段顺序推进。
- 任务结束：若本次任务产生了新的稳定约定或可复用经验，写回本文件；`docs/PLAN.md` 第八节的状态台账同步更新。
- 根目录 `AGENTS.md` 随项目源码纳入 Git 管理。项目规则使用仓库相对路径，不写入个人目录、凭据或本机专用设置。`.idea/`、`.vscode/`、本地 SDK 和签名配置不入库，保留 `signing.properties.example`。
- 仅供参考、无需参与构建的源码、调研材料和历史归档统一放在根目录 `reference/`，由 `.gitignore` 排除。新检出目录没有本地参考资料时，以 `docs/PLAN.md` 中已记录的结论为准，不把缺失材料列为构建依赖。

## 版本号与升级规则

- 本项目仅在用户明确要求升级版本或指定目标版本时改号。开发、修复、验证、提交和推送均保持当前版本。此规定优先于上级目录的自动补丁递增规则。

Verify baseline, batch & repo exceptions. Explicit target wins. Unpadded decimal Y.M.P. New Y=(target year+1)%100. Existing Y changes only by explicit annual/target request. Annual +1 resets M,P. Judge maturity, cumulative unreleased behavior, architecture/data compatibility, impact, risk & checks, never counts/labels.
M: present reviewable changes, old/new, basis & impact. Ask unless preapproved. Only with approval M+1,P=0. Pending: continue authorized work without bump or patch substitution. Small deliverable fix: P+1 only when upgrade explicitly requested. Highest bump once/batch, higher fields unchanged, 9→10. No bumps for builds, retries, commits or non-product changes.
Sync manifests/locks via canonical tools. Flag conflicting automation, never bypass approval. Keep build counters/trains, versionCode, protocol/API, content and dependency versions independent. Align new release titles/commits/logs and tags. Display may omit only zero P. Preserve history. Report before/after or unchanged, authority/rationale & verification.
- 首个本地构建版本为 `27.0.0`（对外 27.0）。版本权威源为 `build-logic/convention/src/main/kotlin/Versions.kt`。

## 项目档案

- 以包含 `settings.gradle.kts` 且项目名为 `FuyaoKeyboard` 的 Git 根目录为工作目录。当前构建包含 `app`、`codegen`、`skins` 下的 Android 库和组合构建 `build-logic`。界面及频谱通过 [FuyaoUI 本地 Maven 制品](docs/BUILD_ZH.md)接入。
- 定位：自用安卓输入法，只保留 Rime 一个输入引擎，基于 fcitx5-android 派生，支持方案管理与配置更新，按键样式和透明背景独立设置。
- 本地构建命名：项目名 `FuyaoKeyboard`，应用名 `Fuyao Keyboard`，默认包名 `ing.fuyaoskyrocket.keyboard`，代码命名空间为 `ing.fuyaoskyrocket.keyboard`。Android 使用包名和服务类名保存输入法选择，保留原服务类作为兼容入口，逻辑放在 `input/KeyboardService.kt`。
- 上游：`https://github.com/fcitx5-android/fcitx5-android`，基线提交 `0f4ef1d5`。
- 最低系统和目标系统为 Android 17（API 37）。Miuix 0.9.5-rc06 要求编译平台 37.2。

## 关键约束

- 保留上游来源、许可证和版权声明。上游原始历史在本地归档，主分支保留 FuyaoKeyboard 项目开发记录。
- 应用图标由各变体的 `app_icon` 和 `app_icon_round` 别名指向主资源集的 `ic_launcher` 和 `ic_launcher_round`，输入法子类型直接引用 `ic_launcher`。更换图标时同步核对日夜底色、单色层、双语 README 引用的 `docs/icon_*_512.png` 和商店图 `store/play_store_512.png`。
- 界面语言使用 Android 的应用语言设置。输入语言列表取已启用的 Rime 方案和英文直输，按方案 ID 关联输入语言与键位，优先使用方案详情的手动选择。不同方案不新增 Android 输入法服务。字母副键、上下划、长按符号及横屏数字布局参考 FuyaoRime 的 FuyaoKey v2。
- 新增、修改或审查 Android 页面、滚动容器、导航栏、固定工具栏或输入框时，主动调用 `edge-to-edge` 技能。检查窗口延伸、完整滚动视口、系统栏与输入法（IME）避让及内容裁切。安全区留白优先放在 `verticalScroll` 内侧或列表的 `contentPadding` 中，避免缩小视口。公共布局问题优先在公共组件中修复。
- `ComposeFragment` 在 `ComposeView` 的接收者作用域内显式调用 Fragment 的 `Content()`，避免同名方法递归。
- 剪贴板遮罩生效时，先屏蔽敏感内容再处理数字提示。原文和数字均经输入队列提交，清除提示不修改系统剪贴板与历史记录。置顶沿用剪贴板数据库，常用语单独存放在私有免备份目录，禁止将敏感条目保存为常用语。菜单颜色兼容主题颜色状态列表。
- 仅注册原主键盘的 `InputMethodService`。工具栏麦克风和 HyperOS 底栏的 `miui.intent.action.START_IME_VOICE_INPUT` 在当前输入法内共用语音入口，按上屏方式打开面板或在键盘内听写，不注册独立语音输入法，不切换输入法或 Rime 子类型。底栏广播使用随主服务注册、注销的非导出接收器，校验目标包名。切换键盘对应中英切换，切换语言打开方案列表。密码框和隐私输入框不打开语音面板。
- 不引入项目已有依赖能够覆盖的第三方库；网络请求用 `HttpURLConnection`，JSON 用 `kotlinx-serialization`。
- 构建变体固定为 release、releaseUnsigned、debug、debugUnsigned；真实签名只放被忽略的 `signing.properties`。默认只执行 Release 构建和 `git diff --check`。共享 JVM 单测入口 `:app:testFuyaoReleaseUnitTest` 对应 `fuyaoLiteRelease`。小米精简版另用 `:app:assembleMiuiLiteRelease` 构建和校验，核对 APK 包名及同目录 `build-metadata.json` 的源码提交。无需构建或安装 Debug APK。
- 仅推送与 `Versions.kt` 一致的 `vY.M.P` 发布标签时运行 CI，普通提交、PR 和分支推送不触发。先准备双语更新日志并在同一提交用原开发证书签署四种 Release，执行 `python3 tools/release.py draft` 校验并上传草稿，核对后再推送标签。私钥保留在本机。
- CI 使用固定提交的 FuyaoUI 构建本地 Maven 制品，独立检出的 AppleLikeWavesKotlin 只运行上游测试，使用 `voice-native/fetch-qnn.sh` 准备校验过的组件并显式构建四包。Ubuntu 构建与发布任务直接调用 `$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager`，避免依赖 runner 的 `PATH`。仅发布经复核的草稿 APK 和 `SHA256SUMS`，不发布 CI 临时签名的构建产物。
- 剪贴板数据库在应用启动时打开，Room 构造工厂直接引用 KSP 生成的 `ClipboardDatabase_Impl`。KSP 2.3.13 增量构建曾漏生成部分变体的数据库实现。调整 KSP、Room 或构建维度时，分别核对各变体的实现类、迁移代码和最终 APK，不能只用标准精简版单测判断其他变体。
- 编译通过不代表真机行为已验证。HyperOS 相关行为用 `STATIC_DONE`、`DEVICE_PENDING`、`UNVERIFIED` 标注，视觉效果和实际输入由人工验收。
- 按可独立审查的小功能或修复分批开发。每批完成必要验证后立即提交，再开始下一批。使用实际提交时间，不积压到最后集中提交。已获推送授权时逐批推送，默认不推送。创建 Release 和上传安装包分别按授权范围执行。

Public-safe rules only: relative paths, sanitized examples. Keep personal settings, credentials, device IDs, internal endpoints and ops notes out. Check diff and references before commit. Preserve safety checks.
