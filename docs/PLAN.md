# FuyaoKeyboard 实施方案

状态：P0 至 P7 的实现与本地构建验证见第八节。真机输入、更新和 HyperOS 效果由人工验收。更新日期：2026-12-16。

## 一、结论

1. 安卓前端派生自 fcitx5-android，输入引擎仅使用 librime。首次引导和应用设置通过 FuyaoUI 接入 Compose，键盘皮肤、输入服务与 Rime 方案独立管理。
2. Kotlin 串行调度 JNI，直接链接预编译的 librime 1.16.1。默认标准版和 HyperOS 版的应用标识分别为 `ing.fuyaoskyrocket.keyboard` 和 `com.baidu.input_mi`。
3. 透明键盘通过 Android 17 请求局部模糊，叠加雾面渐变和原创 AGSL 上缘光效。键盘主体与窗口内可绘制的底栏区域共用一层背景。实际效果见第八节的人工验收项。

## 二、需求与落地方式

| 需求 | 落地方式 | 验收口径 |
| --- | --- | --- |
| 只保留 Rime 一个引擎 | 保留 Android 前端，单个 JNI 库直接调用 librime | 首次下载并部署 FuyaoRime 后能正常输入 |
| Rime 方案查看与管理 | 新增 Rime 管理模块：方案列表、方案详情、启用与排序、切换、配置文件浏览与编辑 | 管理页的操作与引擎行为同步 |
| 直接部署与更新 Rime 规则 | 配置源抽象，首批实现 FuyaoRime Release 源，在应用内完成下载、合并和重部署 | 全量安装与增量更新各验证一次 |
| HyperOS 安装兼容与全面屏适配 | `identity` 构建维度使用独立包名。输入法探测底栏并调整窗口边距 | 安装时避开内置输入法的包名冲突。底栏与键盘高度待实机确认 |
| 键盘样式及背景 | 经典、Gboard Pro 和 Apple 共用键位，各自保存配色和背景 | 校验触控位置、输入状态、主题迁移、底栏按钮对比度和预览 |
| Kotlin 与最新 Android 特性，Android 17 以上 | minSdk 和 targetSdk 为 37，compileSdk 为 37.2；设置控件使用 Compose 与 Miuix；跟进 Android 17 行为变化 | Release 构建通过，并在 Android 17 设备上运行 |

## 三、调研结论

### 3.1 fcitx5-android 与 Rime 插件

基线取自 `master` 分支提交 `0f4ef1d`（2026-11-28）。

| 项目 | 结果 |
| --- | --- |
| 许可证 | LGPL-2.1-or-later，349 个源文件带此声明；另有 4 个文件为 GPL-2.0-or-later |
| 工具链 | Gradle 9.9.3、AGP 9.5.3、Kotlin 2.4.21、KSP 2.3.13 |
| SDK | compileSdk 和 targetSdk 为 36，minSdk 为 23 |
| 界面 | View 体系，使用 splitties 视图 DSL、Material Components、Preference 和 Navigation Fragment，未使用 Compose；按键由自定义 `KeyDrawable` 绘制 |
| 模糊 | 应用代码中没有模糊或材质实现 |
| 插件形态 | 独立 APK，只含原生插件库、数据文件和翻译域，没有 Java 或 Kotlin 源码；Rime 插件的描述文件未声明服务 |
| 加载方式 | 主应用读取插件 APK 的 `res/xml/plugin.xml`，合并数据描述，再把各插件的 `nativeLibraryDir` 用冒号拼进 `FCITX_ADDON_DIRS` |
| Rime 插件 | `plugin/rime`，域为 `fcitx5-rime`；fcitx5-rime 子模块提交 `00be19a`；librime 1.12.0 以静态库形式链入 `librime.so`，预编译产物来自 `fcitx5-android/prebuilt` |
| 用户目录 | Rime 用户目录为 `Android/data/<包名>/files/data/rime` |
| 现有管理能力 | 方案菜单、Deploy 和 Synchronize 两个动作，以及插件配置项（如 PreeditMode）和各方案的子配置 |

现有能力只覆盖“勾选方案并部署”。方案详情、配置文件浏览与编辑、在线更新都需要新增代码。

### 3.2 HyperOS 全面屏优化与 HyperOS-IME-Unlock

“全面屏优化”指 MIUI 底栏。开启后，输入法窗口的可用区域延伸到屏幕底部（含导航栏），系统在底部叠加 MIUI 底栏。前提是系统属性 `ro.miui.support_miui_ime_bottom` 为 `1`。

判定在输入法进程内完成。系统的 `InputMethodModuleManager.loadDex` 把 `InputMethodBottomManager` 加载进输入法进程，由 `sIsImeSupport` 和 `isImeSupport()` 决定是否添加底栏。

在 HyperOS 4（Android 17）上核对了系统框架和底栏模块 `com.miui.phrase` 5.7.8。左右底栏功能设为 `voice_input` 时，`InputMethodBottomManager.MiuiVoiceInputListener` 通过当前输入法服务向该输入法包发送 `miui.intent.action.START_IME_VOICE_INPUT`。小爱输入法也在主服务内接收此广播。底栏的“小爱输入”是另一项功能，走助手回调。

系统设置的 `InputMethodFunctionSelectUtils.isSupportedPrivacyInputMode` 按默认输入法包名读取 `ApplicationInfo.metaData`，未判断对象是否为空。为此，应用清单在 `<application>` 下声明布尔值 `miui_privacy_input_supported=false`。这项声明反映当前未接入厂商隐私输入模式的状态，不修改系统开关。

[HyperOS-IME-Unlock](https://github.com/Yizhou147/HyperOS-IME-Unlock)（提交 `05e1d8e`，版本 1.2）是 LSPosed 模块，作用域为输入法应用自身。它写入 `sIsImeSupport` 并让 `isImeSupport()` 恒为 true，另外修复了几类输入法的底栏布局问题。模块对以下包名跳过钩子，视为系统原生支持：`com.iflytek.inputmethod.miui`、`com.sohu.inputmethod.sogou.xiaomi`、`com.baidu.input_mi`、`com.miui.catcherpatch`、`com.xiaomi.type`。测试环境包含 HyperOS 4.0.0.27 Beta（Android 17）。

由此推断，原生支持按包名区分。上游仓库 [issue #30](https://github.com/RC1844/MIUI_IME_Unlock/issues/30) 提供了同类证据：HyperOS 3 测试版上，第三方输入法把包名改成 `com.baidu.input_mi` 后，系统剪贴板白名单放行。底栏白名单是否同样只看包名，仍需在目标设备上验证。

### 3.3 超级小爱输入法 APK

| 项目 | 结果 |
| --- | --- |
| 包名 | `com.xiaomi.type`，应用标签 `Xiaomi Hyper XiaoAi Keyboard` |
| 版本 | `0.2.1571.b691a20a`，versionCode 21571 |
| SDK 与 ABI | compileSdk 和 targetSdk 为 35，仅 arm64-v8a |
| 签名 | `META-INF/PLATFORM.RSA`，证书主体 `CN=MIUI, OU=MIUI, O=Xiaomi`，有效期 2011-12-06 至 2039-04-23 |
| 文件 | 48,024,369 字节，SHA-256 `29ecbed3a153a82ee4eccf18bf7806e3fb12a3a0208a64316a1afd7e67d8c5ff` |
| 清单 | 无 `sharedUserId`；声明了 `<property android:name="android.view.PROPERTY_MIUI_SMOOTH_CORNER_ENABLED" android:value="true">` |
| 组成 | iFlytek 引擎资源（`assets/iflytek-ime`、`internalDicts`）、miuix 界面库、少量 Compose，代码经过混淆 |

**全面屏优化的配合方式。** 小爱输入法通过反射调用系统注入类 `android.inputmethodservice.InputMethodServiceInjector` 的静态方法：

| 方法 | 作用 |
| --- | --- |
| `setHyperMaterialEnabled(boolean)` | 向系统声明高级材质的开关状态 |
| `customizeBottomViewColor(boolean, int, int, int)` | 设置 MIUI 底栏配色 |
| `setMiuiPhraseThemeFollowInputMethod(int)` | 让常用语面板的明暗跟随输入法 |
| `supportSystemClipBoard()`、`showSystemClipBoard(...)`、`dismissSystemCLipBoard()`、`systemCLipBoardIsShowing()` | 系统剪贴板面板 |

窗口侧的处理：底栏生效时导航栏颜色设为透明并关闭对比度保证，用 `setSystemBarsAppearance` 切换导航栏图标的明暗。

**高级材质的实现。** 应用内设置项“高级材质”的说明是“键盘面板半透明模糊效果”，由四部分组成：

1. 材质宿主视图。在窗口装饰视图底层插入一个全尺寸 View，用 `setClipToOutline(true)` 加自定义轮廓实现圆角；悬浮模式下四周留出 `max(40dp, 60dp)` 的边距。
2. 系统模糊。miuix 模糊库通过反射调用 HyperOS 给 `android.view.View` 增加的隐藏方法：`setMiSelfBlur`、`setMiSelfBlurEnhanceFlag`、`setMiViewBlurMode`、`setMiBackgroundBlurMode`、`setMiBackgroundBlurRadius`、`setMiBackgroundBlurType`、`setBackgroundGradientBlurParams`、`setMiBlurWinType`、`setPassWindowBlurEnabled`、`isPassWindowBlurWhitelisted`。材质配置的分组名为 `keyboard`，样式为 `frosted`。
3. 边缘效果。两个 AGSL 着色器 `inner_shadow.agsl` 和 `rect_edge.agsl` 通过 `RenderEffect.createRuntimeShaderEffect` 绘制内阴影和边缘高光。
4. 启用条件。系统属性 `persist.sys.background_blur_supported`、`persist.sys.background_blur_version`（或 `persist.sys.advanced_visual_release`）、`persist.sys.background_blur_status_default`、`persist.sys.bionic_material_supported`；安全设置 `background_blur_enable` 为 1；按应用包名维护的版本、黑名单和强制明暗名单；以及用户在应用内的开关。

联网没有检索到这套接口的公开文档。白名单判定方法 `isPassWindowBlurWhitelisted(String)` 以包名为参数，包名伪装可能同时影响底栏和材质。小爱输入法的代码、着色器和资源是小米的专有内容，本项目只借鉴机制，着色器自行编写。

### 3.4 Android 17 的行为变化

以下各项来自 Android 17 官方“针对 Android 17 及更高版本的行为变化”，只影响 targetSdk 37 的应用：

| 变化 | 对本项目的影响 |
| --- | --- |
| 不能再通过反射修改 `static final` 字段，通过 JNI 修改会崩溃 | 本项目不在进程内改写系统判定，不受影响 |
| `MessageQueue` 改为无锁实现，反射其私有成员的代码可能失效 | P1 排查上游代码是否有此类反射 |
| CJKV 输入法可用 `TextAttribute.Builder.setTextSuggestionSelected()` 标注候选选中 | 后续在候选上屏时接入，改进读屏反馈 |
| 后台音频收紧 | 按键音需要在真机上确认 |
| `System.load()` 加载的原生库必须只读 | 融合后不再动态加载插件原生库，天然满足 |
| sw600dp 及以上设备忽略方向、可调整大小和宽高比限制，且不能豁免 | 设置页面需适配全部方向和窗口尺寸 |
| 新增 `ACCESS_LOCAL_NETWORK` 运行时权限 | 更新器只访问互联网，不涉及局域网 |
| 默认启用证书透明度 | 更新源为 GitHub，满足要求 |
| `setContentCaptureEnabled(false)` 失效，需改用 `FLAG_SECURE` | 日志页等敏感界面按需加 `FLAG_SECURE` |

### 3.5 FuyaoRime 的交付形态与本机环境

FuyaoRime 在 GitHub Releases 提供两种包：全量包 `fuyaorime-YYYYMMDD.zip` 和增量包 `fuyaorime-YYYYMMDD-diff-from-YYYYMMDD.zip`，同日修订带 `-vN` 后缀。应用内目录为 `Android/data/<包名>/files/data/rime`。现有 Android 更新脚本依赖 Termux、Shizuku 和 rish，更新后强制停止输入法，再次启用时自动部署。

脚本的更新规则将原样移植到应用内：

- 用 `fuyaorime-version.txt` 记录本地版本。存在与本地版本匹配的增量包时下载增量包，否则下载全量包；本地版本较新时不降级。
- 保留 `installation.yaml`、`userdb/` 和所有 `*.userdb/`，全量更新覆盖同名配置。
- 增量包按 `INCREMENTAL-README.txt` 中的删除清单移除旧文件。
- 更新后刷新 `default.custom.yaml` 的修改时间，因为 librime 的 `detect_modifications` 只比较用户目录顶层 YAML 的修改时间。

本机构建使用 JDK 25.0.1、Gradle 9.9.3、Android SDK 37.2、Build Tools 37.0.0、NDK 28.2.13676358、CMake 3.31.6。Android SDK 37.2 用于编译，应用要求 Android 17。

### 3.6 Gboard 界面提取

当前的 Gboard Pro 外观以 [smartworldarafath/Gboard_Pro 3e352b84](https://github.com/smartworldarafath/Gboard_Pro/tree/3e352b84eda5d5f50a05cea1da43af9150837db1) 为来源。该项目由 Arafath Rahman 维护，采用 [GPL-3.0](https://github.com/smartworldarafath/Gboard_Pro/blob/3e352b84eda5d5f50a05cea1da43af9150837db1/LICENSE)。`tools/extract-gboard-pro.py` 检查固定版本 5 个源文件的 Git blob 摘要，提取颜色、尺寸、波形和动画时长到 `skins/gboard-pro` 模块内的 `data/theme/GboardProSpec.kt`。应用用本项目的 Kotlin 和 Android 绘制组件消费这些数值，不加载上游补丁、反射挂钩、JAR 或 APK。新检出只需已提交的参数表。

| 来源文件 | 采用内容 |
| --- | --- |
| `GboardM3Helper.java` | 明暗调色、动态色角色、AMOLED 和 Nothing 基色 |
| `GboardKeyboardLiquidGlassRuntime.java` | Liquid Glass、Glassmorphism、Nothing 键面内缩、圆角比例、按压和高光 |
| `GboardExpressiveLookSettings.java` | 默认面板顶部圆角 28 dp |
| `GboardExpressiveLookRuntime.java`、`M3ExpressiveMotion.java` | 工具栏轮廓与反馈参数。主按键按下时位置和缩放保持不变 |

如需复核，在仓库根目录执行 `python3 tools/extract-gboard-pro.py reference/gboard-pro-3e352b84 --check`。参数目录须包含上述提交中原路径的文件。成功时退出码为 0。若摘要不符，先核对提交和文件完整性。省略 `--check` 才会重新写入生成表。

下列 Gboard 18.8.3 资料保留为基础图标、Expressive 普通键帽和兼容配色的参考。行高与槽位权重仅是历史参考值，当前所有皮肤共用本项目的键位和触控几何。

Gboard 18.8.3.1022711984-beta（versionCode 176125046）的界面提取结果保存在本地 `reference/gboard-18.8.3/`，入口是该目录的 `README.md` 和 `preview/index.html`，提取脚本在 `reference/gboard-extract-tools/`。安装包为 `Gboard_18.8.3.1022711984-beta-arm64-v8a_176125046.apks`，含基础包和 xxhdpi 配置分片，基础包的 SHA-256 为 `3334e8dc2c0c6f88d173aeeb2e25304589652356205b3414043dfe6697cc9e97`。

提取内容是七个方面的规格：键盘布局与几何、动画、emoji 与表情键盘、顶部工具栏与候选栏、设置界面、主题与配色、设计令牌与图标。每条结论标注 `EVIDENCED`、`INFERRED` 或未定位。另有一个取齐依赖的 Android 资源包，共 14899 个资源，已通过 `aapt2` 编译和链接。

与 Material 皮肤直接相关的结论：

| 项 | 结论 |
| --- | --- |
| 键盘主体高度 | 手机竖屏 197dp（三行）、221dp（四行）；横屏 158dp、181dp |
| 行高与底行 | 三行各 48dp，底行 45dp；按 762 比 238 分配字母区和底行，行权重 333 |
| 键宽 | 权重分配。第一行 10 键；第二行 9 键，两端各留 1.5 倍键宽；第三行的 shift 和退格为 1.5 倍键宽；底行权重依次为 150、100、100、300、100、100、150 |
| 键间留白 | 没有布局间距，由按键背景内缩形成：左右各 2.5dp，下方 10dp |
| 字体与字号 | 系统族 `sans-serif-medium`；字母键 21dp，功能键 15dp，长按提示 9dp；横屏整体缩放 0.85 |
| 配色 | 样式表用 Material 3 令牌表达，默认主题跟随壁纸动态取色；25 个主题的颜色已解析为 ARGB |
| 动效 | 按键按下只变色；插值器为 M3 标准曲线，时长在 50 至 400 毫秒之间 |

尚未覆盖的部分：平板、折叠屏、分屏与悬浮键盘的数值；候选词、工具栏文字和 emoji 单元格的字号；回车键的动作图标和部分工具栏图标，其文件不在已下载的分片里；页面切换动画；长按弹出列表的布局；主设置页各分组内的具体条目。

早先的调研笔记 `reference/research/gboard-material-spec.md` 和 `gboard-report.md` 记录的基础包校验值 `d1f1f1a3…748e` 有误，以本节的值为准。两份笔记保留原样。

## 四、总体方案

### 4.1 路线选择

项目基于 fcitx5-android 的 `0f4ef1d5` 派生，沿用安卓输入连接、候选和布局基础。代码命名空间为 `ing.fuyaoskyrocket.keyboard`。系统用完整的输入法组件名保存启用状态，原服务类仅保留一个继承 `KeyboardService` 的兼容入口。Room 的历史 schema 随数据库类移至新命名空间，库名、表结构和应用标识保持不变。

### 4.2 模块结构

```mermaid
flowchart TB
    keyboard["键盘、手势和候选"] --> service["KeyboardService 输入队列"]
    service --> engine["RimeEngine 串行调度"]
    settings["配置、更新、词库备份"] --> repo["RimeRepository 维护互斥"]
    repo --> engine
    engine --> bridge["libfuyao-rime.so"]
    bridge --> rime["librime 1.16.1 及静态依赖"]
    rime --> data["用户配置和词库"]
    rime --> assets["通用配置、Prelude 和 OpenCC 数据"]
```

### 4.3 Rime 引擎融合

`app/src/main/cpp/CMakeLists.txt` 编译 JNI 和日志代码，直接静态链接预编译 librime、glog、LevelDB、Lua、marisa、OpenCC、yaml-cpp。保留 Lua、octagram、predict 和 levers 的注册。普通按键在一次 JNI 调用中处理键值并取得提交文本、预编辑和首批候选。状态菜单按需读取方案开关。引擎启动前先恢复未完成的词库合并和配置更新，完成首次部署后再处理排队按键。

原生依赖和共享资源以普通文件跟踪。`prepareRimeAssets` 只打包空方案列表的 `default.yaml`、Prelude 和 OpenCC 数据。`assemble` 验证 JNI、C++ 运行库和共享资源，拒绝包含方案、词典或八股词频表的 APK。上游基线与完整参考资料保留在本地 `reference/`。

| 纳入路径 | 来源与固定提交 |
| --- | --- |
| `app/src/main/cpp/prebuilt` | [fcitx5-android/prebuilt](https://github.com/fcitx5-android/prebuilt/tree/3f987c60ae1485a7b2a2cf7db301726af4700f29)，保留静态库、头文件和 OpenCC 数据 |
| `app/src/main/cpp/rime/rime-prelude` | [rime-prelude](https://github.com/rime/rime-prelude/tree/082425ea0684bca36474415d4a0e8db9b016487e) |

### 4.4 Rime 管理内核

输入法和设置共享 `RimeNative` 与同一个 librime 实例。

| 操作 | 说明 |
| --- | --- |
| 方案列表 | 读取已安装方案的 ID、名称、版本、作者和描述 |
| 当前方案与切换 | 查询当前会话的方案，调用 librime 切换方案 |
| 启用列表 | 读写 `default.custom.yaml` 的 `schema_list`，支持启用、停用和排序 |
| 部署与同步 | 触发全量重部署、同步用户资料；状态以轮询 librime 的维护模式接口和 `rime.log` 为准 |
| 配置读写 | 读写方案与补丁文件，解析 YAML 后暴露为结构化数据 |

原生层直接订阅 librime 部署通知并记录结果。Kotlin 仓库以 `StateFlow` 暴露维护状态、部署结果和日志。

### 4.5 配置源与更新

首次进入应用或系统输入法设置时，先等待中断恢复，再核对 librime 的启用列表和用户目录。没有可用方案时显示“下载输入方案”。来源留空，填写 `fuyaorime`、`skyrocketingHong/FuyaoRime` 或对应 GitHub 地址均使用同一个更新源。其他仓库还需填写包含 `{version}` 的资源名称模式。确认后下载完整包，在维护锁内安装。空目录不要求先运行引擎。至少一套已启用方案在用户目录和 `build/` 中都有非空的同名方案文件，才允许完成安装。出错或取消后留在下载页。

后续配置管理支持三种来源。

- **FuyaoRime Release 源**：解析 `releases/latest` 的版本，按 3.5 节的规则选择增量包或全量包，支持与脚本一致的代理前缀。
- **通用 Release 压缩包源**：给其他 Rime 配置仓库使用。
- **本地导入**：通过系统文件选择器导入压缩包或目录。

网络请求用 `HttpURLConnection`，JSON 解析用项目已有的 `kotlinx-serialization`，不引入新的第三方库。更新流程如下：

```mermaid
sequenceDiagram
    participant U as 用户
    participant UI as 管理页面
    participant D as 更新编排
    participant S as FuyaoRime Release 源
    participant R as Rime 用户目录
    participant E as RimeEngine

    U->>UI: 点击检查更新
    UI->>D: 启动更新
    D->>S: 查询最新 Release
    S-->>D: 版本号与资源清单
    D->>D: 读取本地版本标记，选择增量包或全量包
    D->>S: 下载压缩包
    D->>D: 解压到暂存目录并校验
    D->>R: 备份将被覆盖的文件
    D->>R: 合并文件，保留 installation.yaml 与 userdb
    D->>R: 刷新 default.custom.yaml 修改时间
    D->>E: 首次启动或重新部署
    E-->>D: 部署结果、启用列表和日志
    alt 部署成功且有可用方案
        D->>R: 写入版本标记并提交事务
    else 安装或部署失败
        D->>R: 恢复原文件
    end
    D-->>UI: 安装结果
```

合并失败或部署失败时按备份回滚，部署状态结束后才恢复文件。安装过程中退出时，应用按事务日志在下次启动时恢复原配置并重新部署。个人词库沿用 FuyaoRime 的做法，通过 Rime 同步快照（`.userdb.txt`）恢复。

### 4.6 包名与 HyperOS 全面屏优化

增加构建维度 `identity`：

| 取值 | `applicationId` | 用途 |
| --- | --- | --- |
| `fuyao` | `ing.fuyaoskyrocket.keyboard` | 默认身份 |
| `miui` | `com.baidu.input_mi` | 小米版百度输入法的包名，用于 HyperOS 适配 |

该维度与 `voiceDelivery`（精简包 lite、通用模型包 universal）及 release、releaseUnsigned、debug、debugUnsigned 四种构建类型组合。仅 `miuiLiteRelease` 和 `miuiUniversalRelease` 使用完整的 `com.baidu.input_mi`。设备已预装同包名且签名不同时，Android 会拒绝安装，可使用标准版。各包名对应独立的 Rime 数据目录。

输入法侧需要配合系统的底栏行为：

- 输入法窗口保持 edge-to-edge。
- 导航栏和强制手势区取较大值，扣除窗口下方已有空间。窗口内另有底栏空隙时，将原面板移到输入法窗口内容后方，按键盘在窗口中的实际位置和可绘制高度延伸。键盘布局、系统按钮和手势区域不随背景移动，不另建模糊底条。
- 调用 `customizeBottomViewColor` 让底栏配色跟随键盘，调用 `setMiuiPhraseThemeFollowInputMethod` 同步明暗。

这些调用全部封装在 `HyperOsImeBridge` 中，以反射实现，系统不支持时静默跳过。系统按实际运行的包名判定可用能力。

### 4.7 键盘外观和渲染

“键盘外观”固定显示预览。竖屏上下排列，宽屏左右并排。预览复用键盘的布局、字号、按键和面板参数，读取系统内置壁纸或使用应用内置图，不请求读取个人壁纸的权限。切换标签时分别保存滚动位置。每个滑杆可以点击数值并手动输入，输入不合法时禁止确认。

| 标签 | 内容 |
| --- | --- |
| 主题 | 经典、Gboard Pro 和 Apple 分别保存配色和背景。经典采用 Fcitx5 for Android 键面，可调阴影、描边、涟漪和间距。Gboard Pro 提供 Expressive、Liquid Glass、Glassmorphism 和 Nothing，后两种使用专属配色 |
| 背景 | “透明键盘”控制 Android 17 局部模糊、雾面渐变和上缘光效。顶部圆角独立，支持 0、16、24、32 dp 快选和手动输入 |
| 键帽、字体与标注、表情和符号 | 分别调整当前皮肤的按键外观、主副标字体与显示、选择器的字号和网格 |
| 布局、自绘底栏 | 横竖屏分别设置键盘高度、两侧边距、导航避让和底部边距。底栏独立设置图标大小、左右留白与高度 |
| 工具栏、工具栏按钮 | 尺寸和留白独立于按钮选择、排序及图标切换 |
| 预输入框、候选条、展开面板、候选序号 | 各自预览。候选条与预输入框分别设置左右留白，独立于词项及文本内边距。物理键盘的候选窗口启用后单独显示标签 |
| 频谱、听写频谱 | 语音面板和键盘内听写分别设置显示开关、彩色、细胶囊、自动或手动频段、宽度、间距、高度、增益、起音和门限。点击“测试麦克风”后，在固定预览框显示真实频谱 |

设置首页的“输入与手势”管理触控区域、焦点变化、语言键行为、符号划动、长按、空格手势、工具栏默认状态、密码数字行和候选显示条件。下级“按键反馈”管理气泡、振动和按键音。C 下划复制选区，V 下划粘贴，隐私输入框禁止读取选区。

首页“语音输入”管理听写、上屏、推理设备、分段和内存策略。模型来源、下载、重编译与删除集中在“模型管理”。“开发者”集中提供“语音识别诊断”和“HyperOS 诊断”。语音识别诊断提供设备检测、模型加载测试、固定音频识别、匿名统计及复制。页面使用已有偏好键，保留已保存的数值和选择。

`KeyboardLayouts` 按输入方案、屏幕方向和按键偏好提供键位。字母底行依次为数字、符号、表情、逗号、空格、中英和回车。空格占行宽的 35%，隐藏中英键后扩展到 45%。表情键图标按相邻功能键的字号缩放。`BaseKeyboard` 分配触控槽并绑定输入动作，`KeyFaceView` 在槽内绘制键面。键面留白、字重和形状不参与触控尺寸计算。设置预览复用相同的键盘和绘制组件。

三种按键样式共用顶栏、候选、编辑、剪贴板、选择器和弹层。顶栏高度默认 40 dp，可在 36 至 64 dp 间调整。工具栏和候选条分别控制左右留白。工具栏两端按钮默认各固定占用 44 dp，中间可见按钮均分剩余宽度，每个至少 44 dp，空间不足时只滚动中间区域。输入动效由 `KeyboardMotion` 同时检查应用和系统开关。经典采用 Fcitx5 for Android 的矩形预览框。Gboard Pro 和 Apple 的气泡取键面可见范围，用一条闭合曲线连接底座和预览头，边缘键只调整预览头位置。气泡展开 60 ms，松手后停留 45 ms、回收 70 ms。关闭预览时仍可长按多选。上述交互参数是本项目的实现选择。

仅对连续面板调用一次区域设置接口 `SurfaceView.setBlurRegions`，尺寸改变时更新。透明面板的模糊区域、前景裁切和原创 AGSL 上缘光效采用相同的两段圆弧，底角保持直角。不透明面板保留四次超椭圆轮廓。设备关闭跨窗口模糊时保留底色和可用的边缘光效。预览复用同一面板，使用本地壁纸样本和 `RenderEffect`，不采集其他应用画面。设置页通过 `layerBackdrop` 和 `GlassTopAppBar` 采样同窗口内容。页面滚动视口铺满窗口，正文限宽通过滚动区域内部的左右留白实现。标题和固定预览复用当前页纵向滚动状态。底部操作栏高度包含系统避让，取两者较大值作为末项留白。数值输入使用页内弹窗，页面安全区不包含输入法高度，表单单独避让输入法。

底栏配色单独调用 `customizeBottomViewColor`，可见性判断与配色请求分开。透明键盘只请求清空系统底栏背景，保留主次图标色。诊断页分别记录请求颜色、手势高度、背景延伸高度及模糊提交结果。

“表情和符号”使用 `EmojiLibrary` 管理三套在线字体和 Unicode 清单。设置中手动触发下载或检查更新，输入、搜索和打开面板都不联网。内置表情清单可离线使用，字体默认跟随系统。五个样例固定单行显示，挥手样例跟随默认肤色。键盘设置的字母和数字预览仅为表情槽位应用表情字体。[Google 的系统说明](https://support.google.com/android/answer/18200796?hl=en)介绍 3D 位图字体，[图集](https://googlefonts.github.io/noto-emoji-files/)提供单项 PNG。键盘使用完整字体，来源与许可见 `res/raw/emoji_font_sources.txt` 和应用内“字体与数据许可”。

| 资源 | 最新版本判据 | 接收检查 |
| --- | --- | --- |
| Noto Emoji 单色 | `google/fonts` 默认分支上 `ofl/notoemoji/NotoEmoji[wght].ttf` 的最新提交 | 字节数、Git blob ID、单色字形 |
| Google Noto 3D | `googlefonts/noto-emoji` 默认分支上 `3D/fonts/Noto-3D-128.ttf` 的最新提交 | LFS 指针中的大小和 SHA-256、彩色字形 |
| Apple Color Emoji | `samuelngs/apple-emoji-ttf` 最新正式发布的 `AppleColorEmoji-Linux.ttf` | 附件大小和 SHA-256、彩色字形 |
| Unicode 清单 | `www.unicode.org/Public/emoji/latest/emoji-test.txt` | 最大 2 MiB、版本不倒退、分组、总数、字符序列及内置全集 |

`EmojiUpdates` 在每次请求时解析上游信息，同次传输使用对应版本。内容相同且本地校验成功时跳过替换。Unicode 的检查与应用共用同一份文件，新增名称可用于离线英文搜索。`EmojiStore` 在私有免备份目录内按资源分开保存文件和 SHA-256。新版校验与试加载成功后原子替换当前记录。旧版彩色字体摘要仅用于本地兼容。正在使用的字体更新后直接刷新，其他字体仍由用户选择。字体变更和清单恢复互不影响。

### 4.8 Kotlin 与 Android 17

- minSdk 和 targetSdk 为 37，compileSdk 为 37.2，分批清理按 SDK 版本分支的旧代码。工具链沿用上游版本，减少与上游同步时的冲突。
- Fragment 保留类型安全路由，标题归各页面管理，状态栏与导航栏使用透明系统样式。状态放在 ViewModel，数据访问放在仓库层。
- 原生库按 16 KB 页对齐，NDK 28 默认满足。
- 按 3.4 节逐项处理 Android 17 行为变化。

### 4.9 许可证与上游同步

上游为 LGPL-2.1-or-later，派生作品必须以兼容许可证发布。有两种选择：

- 沿用 LGPL-2.1-or-later。与上游同步最省事，许可证声明无需改动。
- 依“or-later”条款升级到 AGPL-3.0，与其他 Fuyao 项目一致。变更前须分别核对派生文件与第三方组件的授权条款，并保留版权信息。

本地构建沿用 LGPL-2.1-or-later，保留上游来源、许可证和版权声明。

## 五、风险与未验证项

| 项 | 现状 | 验证方式 | 不成立时的退路 |
| --- | --- | --- | --- |
| HyperOS 版安装和底栏 | `miui` Release 使用 `com.baidu.input_mi`，目标设备上该包名的占用和底栏效果待确认 | 真机安装并打开诊断页，检查底栏和键盘高度 | 该包名冲突时使用标准版 |
| AGSL 玻璃边缘 | 仅在连续面板上缘绘制 | 查看零圆角、大圆角、明暗背景和键帽可读性 | 着色器不可用时保留雾面底色 |
| AOSP 背景模糊 | 面板级合成器能力受系统限制 | 诊断页查看材质级别与跨窗口模糊开关 | 使用半透明面板 |
| 上游在 targetSdk 37 下的行为 | 上游 targetSdk 为 36，未验证 | P1 后在真机回归键盘、候选和剪贴板 | 逐项修复 |
| 构建依赖解析 | Android SDK 37.2 和 Gradle 9.9.3 | 按 README 执行 Release 构建 | 默认仓库不可达时可在本机按需通过 `-I` 注入可用镜像 |
| 按键音可用 | Android 17 收紧后台音频，输入法进程是否受限未知 | 真机测试按键音 | 按键音降级为默认关闭的可选项 |

如果需要提前确认底栏和材质的内部判定，可以从设备取出 `/system_ext/framework`、`/product/framework` 下包含 `InputMethodBottomManager` 的 jar 做静态分析，这一步不需要 root。

## 六、阶段计划

每个阶段再拆成单次不超过约 30 分钟的工作包，完成一个工作包并验证后再进行下一个。

| 阶段 | 内容 | 验收 |
| --- | --- | --- |
| P0 导入基线 | 引入 fcitx5-android，保留代码来源、作者和许可证声明，移除与 Rime 无关的插件模块 | 上游基线可追溯，许可证文件完整 |
| P1 构建打通 | Rime 插件并入主应用；改 `applicationId`、名称和图标；SDK 提到 37；四变体与 `signing.properties` 签名 | `assembleRelease` 成功；真机用 FuyaoRime 配置打字 |
| P2 管理内核 | JNI 面、方案与配置仓库、`StateFlow` 状态，配定向单元测试 | 方案列表、切换、部署状态和配置读写的测试通过 |
| P3 管理界面 | Compose Material 3 的方案页、方案详情、文件浏览与编辑、部署进度与日志 | 构建通过，人工验收 |
| P4 FuyaoRime 更新器 | FuyaoRime Release 源、通用压缩包源、本地导入、备份与回滚、代理前缀、更新后重部署 | 包解析与文件合并规则有单元测试；真机完成一次更新 |
| P5 HyperOS 适配 | 诊断页、`HyperOsImeBridge`、`identity` 维度、edge-to-edge 与底栏让位、底栏配色同步 | 诊断页输出各项能力状态；人工确认底栏行为 |
| P6 皮肤 | 经典、Gboard Pro 和 Apple 使用同一套字母及数字键位 | 切换时保持触控范围和输入行为，人工核对外观与动效 |
| P7 收尾 | 裁剪内置引擎、接入候选选中的无障碍标注、处理 3.4 节各项、编写文档 | 首个可用版本 27.0.0 的发布准备完成 |

真机相关验收按用户约定由人工完成，台账用 `STATIC_DONE`、`DEVICE_PENDING`、`UNVERIFIED` 标注。

## 七、交付约定

1. 本地项目使用 FuyaoKeyboard、Fuyao Keyboard 和 `ing.fuyaoskyrocket.keyboard`，仓库目录为 `Keyboard`。
2. `miui` 的两种 Release 均使用 `com.baidu.input_mi`。该包名在目标设备上的占用情况、HyperOS 底栏和材质效果待真机确认。
3. 源码仓库为 [skyrocketingHong/FuyaoKeyboard](https://github.com/skyrocketingHong/FuyaoKeyboard)，主分支为 `main`。源码推送与 APK 发布分开进行。

## 八、状态台账与续做提示词

当前版本为 `27.0.0`，对外显示 27.0。版本码由 `Versions.kt` 生成，标准版和 HyperOS 版的四种 Release 均已验证为 27000000。早期构建使用过更高的版本码，Android 通常不允许直接降级覆盖。下文保留各开发阶段的验证记录。

| 事项 | 状态 | 说明 |
| --- | --- | --- |
| P0 导入基线 | `STATIC_DONE` | 记录上游来源 `0f4ef1d5`，保留使用中的依赖与许可声明 |
| P1 应用构建 | `STATIC_DONE` | ZCode 在基线完成两种包名乘四种构建类型的八个变体。交付批次重建两种 Release。首个产品版本为 `27.0.0`，界面显示 27.0 |
| P2 Rime 内核 | `STATIC_DONE` | 方案枚举、方案与会话操作、配置读写、原生部署通知和日志 |
| P3 管理界面 | `DEVICE_PENDING` | 方案详情、启用排序、配置浏览编辑和部署状态已接入设置，交互待人工验收 |
| P4 配置更新 | `DEVICE_PENDING` | 支持 FuyaoRime、通用日期标签发布源及本地 ZIP 和目录。失败回滚、进程退出后的配置恢复有 JVM 测试。已校验 20261211 全量包与 20261210 至 20261211 增量包，Android 下载和部署待人工验收 |
| P5 HyperOS 适配 | `DEVICE_PENDING` | 目标设备的内置输入法占用 `com.xiaomi.type`，改用 `com.baidu.input_mi`。安装与底栏效果待人工验收 |
| P6 键盘皮肤 | `DEVICE_PENDING` | 新装默认 Gboard Pro 的 Material 3 Expressive 和动态取色，升级保留已有选择。核对固定预览、键位、圆角和切换效果 |
| P7 裁剪与 Android 17 | `DEVICE_PENDING` | 保留内置 Rime、ASCII 键盘及剪贴板，移除其他引擎模块与外部插件机制。候选无障碍反馈和按键音待人工验收 |
| 仓库整理 | `STATIC_DONE` | 主分支保留 27 个项目提交，已从历史移除上游 IDE、Nix 和 Transifex 配置。逐提交核对源码树，保留旧版 `lib/`、`plugin/` 和 `.gitmodules`。根目录 `AGENTS.md` 纳入 Git 管理；编辑器配置、本地 SDK、签名材料和 `reference/` 下的参考资料与历史备份不入库 |
| Gboard 界面提取 | `STATIC_DONE` | 七份规格和一个 Android 资源包（14899 个资源，`aapt2` 编译与链接通过）保存在 `reference/gboard-18.8.3/`，结论见 3.6 节。视觉效果未在设备上验证，未定位项见该目录的 `README.md` |
| 项目指令分层 | `STATIC_DONE` | 版本冻结、交付与权限约束留在 [根指令](../AGENTS.md)，键面、语音、Rime、资源及 HyperOS 细则按[主题](../agent-guides/topics.md)查阅。 |

27.0 本地执行 `:app:testFuyaoReleaseUnitTest`、`:app:assembleFuyaoRelease` 和 `:app:assembleMiuiRelease`，138 项单元测试通过，两种 Release 均生成 `arm64-v8a` APK。应用的最低与目标 SDK 均为 37，本地 Release 使用开发证书签名。下一步由人工验证首次输入、FuyaoRime 更新和中断恢复，以及 HyperOS 底栏与皮肤效果。

重建两种 Release，通过 APK 清单、签名和对齐检查。`miuiRelease` 的包名及 Provider 授权标识已更新为 `com.baidu.input_mi` 与 `com.baidu.input_mi.provider`。

整合原生依赖，移除英文拼写词典。修复路径含空格时 AGP 漏打包 Fcitx5 核心库的问题，应用的 `assemble` 会校验 APK 中的 Rime 和 Fcitx5 运行库。

调整键盘与系统底栏衔接、HyperOS 半透明面板及 Material 3 键帽。设置首页按 Rime、键盘和应用分组，底层选项移入引擎维护。界面语言使用 Android 应用语言设置，独立于 Rime 输入方案。Emoji 和符号使用分类网格，字母副键、声调与数字长按变体以及横屏数字布局参考 [FuyaoKey v2](https://github.com/skyrocketingHong/FuyaoRime/tree/3446dd5/skins/hamster/v2)。日志页支持截图及保存到“下载/FuyaoKeyboard”，Rime 查询失败时在页面上显示原因与重试操作。真机材质、输入和 Rime 入口仍待验收。

修复设置和 Rime 管理页共用的 `ComposeFragment` 渲染入口。真机日志中的 `StackOverflowError` 对应 `ComposeView.Content()` 重入。渲染入口已显式调用 Fragment 的 `Content()`，页面打开效果待真机复测。

新增 Rime 设备同步归档，文件后缀为 `.fuyaokeyboardbackup`。本机名称对应 `installation.yaml` 的 `installation_id`。文件打开后先确认，校验压缩包和快照，再关闭 Rime 会话，备份受影响的 LevelDB 目录并调用 librime 合并各设备词库。合并成功后重新同步本机，打包本机目录并调用系统分享。合并失败或进程中断时按本机备份恢复。操作说明见 [Rime 词库备份与恢复](../README_ZH.md#rime-词库备份与恢复)。

两种 Release 通过构建和原生库检查，162 项 JVM 测试通过。实际归档包含 8 个设备目录和 11 份词库快照，已验证解包与元数据校验。5 份文件名为 `fuyao_rime.userdb.txt`、内部库名为 `rime_ice` 的旧快照在暂存目录中转换为 `fuyao_rime`。

改为预编译 librime 直连，移除 Fcitx 原生运行库、插件设置和嵌套仓库。标准版与 HyperOS 版均通过 Release 集成，169 项 JVM 测试通过。启动、部署和词库还原使用同一引擎，设置页退出不再触发同步。

使用 Miuix `0.9.5-rc06`，编译平台 37.2，最低和目标 API 保持 37。标准版和 HyperOS 版已通过 Release 集成及 194 项 JVM 测试。用户从系统输入法列表打开设置时使用独立的 `ImeSettingsActivity`，旧版组件名通过别名保留。系统入口跳过桌面引导，输入法隐藏时延后重建键盘视图。

方案管理将其他用户方案和引擎详情折叠。批量删除保留可用方案并保护依赖，在维护锁内一次部署。独立用户方案可从本机恢复，卸载会移除恢复区。表情库仅通过手动操作读取 Unicode 官方清单。已在主机解析 Emoji 18.0 的 1923 个基础序列和 1660 个同色肤色变体。样式可选系统与 Noto Emoji 单色，发送字符保持不变。

### 界面与输入交互调整（2026-12-12）

| 事项 | 状态 | 结果或人工验收重点 |
| --- | --- | --- |
| 集成验证 | `STATIC_DONE` | 标准版 Release 单元测试 196 项通过，含新增的窗口可绘制高度和边缘气泡定位测试。标准版和 HyperOS 版 Release 构建通过 |
| 键盘与弹层 | `DEVICE_PENDING` | 对比经典、Material、凝霜、动态及自定义图片。检查顶栏裁切、候选、编辑、剪贴板、选择器、快打连按、边缘键、上下划、关闭气泡后长按及关闭动画 |
| 连续磨砂背景 | `DEVICE_PENDING` | 横竖屏分别检查键盘到底栏的连续性、零圆角与大圆角高光、系统按钮和手势。关闭系统模糊后检查降级；窗口外区域不延伸 |
| 应用页面 | `DEVICE_PENDING` | 检查深浅模式与动态取色下的文字和图标，滑杆手输焦点与预览稳定性，主题亮度、首次引导、Rime 方案管理、编辑器未保存提示、配置覆盖确认和词库分享 |

### 三套皮肤与剪贴板数字提示（2026-12-12）

首次使用仍为 Gboard 动态取色。切换样式后，经典、Gboard 和 Apple 分别读取 `classic_palette`、`material_palette` 和 `apple_palette`。Gboard 的 25 套配色包括 22 套静态色、共用一个入口的动态浅色和深色，以及无背景。无背景配色关闭模糊时保留 65% 黑色遮罩，以便在亮底上辨认白字。凝霜是项目另加的配色。

| 默认参数 | 经典和 Gboard | Apple |
| --- | --- | --- |
| 透明键盘 | 默认关闭，沿用共享背景偏好 | 默认开启，背景偏好使用 `apple_` 前缀 |
| 透明度、模糊半径、顶部圆角 | 42%、44 dp、0 dp | 54%、52 dp、26 dp |
| 面板基色与上缘强度（深色、浅色） | `#121417`、`#F4F6F9`，0.16、0.34 | `#16181C`、`#F2F4F7`，0.18、0.40 |
| 深色键帽不透明度（字母和空格、功能、回车） | 白色 19%、白色 11%、强调色 92% | 白色 17%、白色 15%、白色 31% |
| 浅色键帽不透明度（同上） | 白色 83%、`#DCE2EA` 69%、强调色 92% | 白色 86%、`#CDD4DE` 67%、强调色 92% |

字母按可见字形居中，上下副标默认使用 9.25 dp 和 9 dp。副标不透明度从 52% 起，按键面估算值提高至满足 4.5:1 对比度所需的下限。透明模式以中性面板基色估算，深色字母键上的副标约为 56%，浅色约为 54%。应用无法读取实时模糊后的底图，实际对比度需在不同背景下核验。

界面透明度等于 100% 减去存储的面板不透明度。旧版自动写入的背景值与手动设置无法区分，升级时保留已写入值，可在“背景”中逐项复位。三种样式统一按竖屏 24%、横屏 41% 计算主体高度，已保存的高度优先。Apple 竖屏主体上留 6 dp、下留 2 dp，行间距 11 dp，按键圆角 9 dp。按 210 dp 主体计算，每行键面高约 42.25 dp。字母键间距 6 dp，第三行两侧功能键向内各多留 6 dp。间距只影响可见键面，保留完整触控区。

“布局”保留原竖屏键 `ignore_system_window_insets` 的反向语义。开启自动避让时，先扣除系统已经预留的高度，再微调 -48 至 48 dp，最低为 0。关闭后只保留独立底部边距（0 至 100 dp，默认 0）。设置预览使用当前方向及设置窗口的实际底栏高度，HyperOS 仅在输入法窗口提供的按钮行以真机为准。

| 事项 | 状态 | 结果或人工验收重点 |
| --- | --- | --- |
| 单测与打包 | `STATIC_DONE` | `:app:testFuyaoReleaseUnitTest` 通过 211 项，含三种皮肤、Apple 键位、行距、字形与副标、底部避让、偏好迁移及数字提取。`:app:assembleFuyaoRelease`、`:app:assembleMiuiRelease` 均成功。两个 arm64-v8a APK 的版本码均为 27030000，开发证书签名验证和 16 KB 对齐检查通过 |
| 三种样式与材质 | `DEVICE_PENDING` | 切换独立配色、深浅模式和透明开关。检查彩色及亮底上的主字和副标、按下反馈、上缘柔光、关闭系统模糊后的表现及经典阴影开关 |
| Apple 键位与副标 | `DEVICE_PENDING` | 逐键验证 123、#+=、表情、逗号、空格、字或 En、回车或搜索。隐藏语言键后空格应占 40%。检查横屏、小高度、大字号、系统字体、C 和 V 下划、Shift 与长按 |
| 剪贴板 | `DEVICE_PENDING` | 复制含 5 和 15 的混排文本，检查横滑、粘贴原文、长按编辑、粘贴单个数字和提示消失。验证敏感遮罩、纯数字及关闭提取时没有数字提示 |
| HyperOS 底栏 | `DEVICE_PENDING` | 横竖屏分别验证系统占位、开关、正负微调、手输、复位与设置预览。检查底行到按钮行的距离、背景连续性及手势响应 |

<details>
<summary>本批改动文件清单</summary>

主体源码相对 `app/src/main/java/ing/fuyaoskyrocket/keyboard/`，测试相对 `app/src/test/java/ing/fuyaoskyrocket/keyboard/`。

| 目录 | 文件 |
| --- | --- |
| `data/theme` | `KeyboardSkin.kt`、`ThemePrefs.kt`、`GboardPalette.kt` |
| `data/prefs` | `AppPrefs.kt`、`ManagedSettings.kt` |
| `data/clipboard` | `ClipboardManager.kt`、`ClipboardNumberExtractor.kt` |
| `input` | `AutoScaleTextView.kt`、`BaseInputView.kt`、`FrostedGlassOverlayView.kt`、`HyperPanelLayer.kt`、`InputView.kt`、`KeyboardService.kt` |
| `input/keyboard` | `BaseKeyboard.kt`、`KeyDefPreset.kt`、`KeyDrawable.kt`、`KeyLabelLayout.kt`、`KeyRowGeometry.kt`、`KeyView.kt`、`KeyboardHeightPercentBase.kt`、`NumberKeyboard.kt`、`TextKeyboard.kt` |
| `input/bar` | `KawaiiBarComponent.kt`、`ui/idle/ClipboardSuggestionUi.kt` |
| `input` 下的其他组件 | `editing/TextEditingButton.kt`、`popup/KeyPopupBubbleDrawable.kt`、`popup/PopupEntryUi.kt`、`preedit/PreeditComponent.kt` |
| `ui/main/settings` | `behavior/KeyboardSettingsFragment.kt`、`theme/CustomThemeActivity.kt`、`theme/KeyboardAppearance.kt`、`theme/KeyboardPreview.kt`、`theme/KeyboardPreviewUi.kt` |
| `utils` | `ContinuousRoundRect.kt` |
| `app/src/main/res` | `drawable/ic_clipboard_number.xml`、默认和简体中文的 `strings_keyboard_skin.xml`、默认及 de、es、ja、ko、ru、zh-rCN、zh-rTW 的 `strings_panel.xml` |
| 测试 | `ClipboardNumberExtractorTest.kt`、`InputBottomInsetTest.kt`、`KeyLabelFitTest.kt`、`KeyboardSkinTest.kt`、`PanelPreferencesTest.kt` |
| 仓库根目录 | `AGENTS.md`、`docs/PLAN.md`、`README.md`、`README_ZH.md` |

</details>

### 工具栏、预输入框与语音入口（2026-12-12）

工具栏左右两端保留展开和收键盘操作。中间可选择剪贴板、文本编辑、主题、设置、状态区域、语音输入、表情、符号和输入法选择器。每项有两种图标，已启用的按钮可上下移动。图标大小为 16 至 32 dp，默认 24 dp。首次读取兼容旧版隐藏语音按钮的设置。密码框隐藏麦克风，全部隐藏时左侧按钮直接打开状态区域。

“候选”标签在固定键盘预览左上方显示带选段和光标的拼音示例。背景可跟随主题，也可选浅色、深色或无背景。透明度范围为 0% 至 100%，默认跟随主题弹层。圆角为 0 至 48 dp，字号为 10 至 32 sp，水平内边距为 0 至 32 dp，垂直内边距为 0 至 20 dp。实体键盘的候选窗口沿用独立配置。

语音功能使用主输入法的 `VoiceInputWindow`。工具栏麦克风与底栏广播共用 `KeyboardService.openVoiceInput()`，仅在软键盘可见、编辑连接有效且不属于密码框时打开。重复点击不叠加面板，点标题栏返回键可回到原键盘。隐藏工具栏麦克风不会禁用系统底栏的入口。已移除独立语音服务、第三方语音输入法选择和跳转设置的按钮。该阶段仅搭建入口，离线听写的后续实现见下节。

| 事项 | 状态 | 结果或人工验收重点 |
| --- | --- | --- |
| 单测与构建 | `STATIC_DONE` | 标准版 Release 的 219 项 JVM 测试通过，含单服务及应用元数据回归测试。两种 Release 构建成功。两个 APK 均只注册原键盘服务，包含厂商隐私元数据和底栏语音广播标识，未声明 `RECORD_AUDIO`。开发证书签名、16 KB 对齐和八种语言资源检查通过 |
| 工具栏与预输入框 | `DEVICE_PENDING` | 验证按钮增删、排序、更换图标、横滑、复位、密码输入与重启保存。检查长拼音、选段、光标、系统大字与无背景模式，比较固定预览和实际输入 |
| 面板上角 | `DEVICE_PENDING` | 用彩色图标和明暗交界处作底图，检查 0、26 和 96 dp 下左右角是否有第二条轮廓。横竖屏分别检查系统模糊关闭、底栏出现与消失 |
| 系统设置闪退定位 | `STATIC_DONE` | 2026 年 12 月 12 日 23:05 和 23:07 的崩溃日志分别记录 6 次和 9 次系统设置异常，均在读取默认输入法的隐私模式元数据时发生空指针。已对照设备设置模块与原 APK，并检查修复包中的应用级布尔声明 |
| 语音入口与系统设置复测 | `DEVICE_PENDING` | 覆盖安装后检查系统列表只保留 Fuyao Keyboard。将其设为当前输入法，多次进入“管理系统输入法”。对比工具栏和底栏麦克风，验证原输入法和中英文状态不变、重复点击、返回、密码框及隐藏工具栏按钮后的行为 |
| 源码推送 | `STATIC_DONE` | 本批 32 个代码提交按各自的标准版 Release 单测通过时间记录。各提交的文件树、作者和说明与调整前一致。最终源码通过 219 项测试，本批未发布 APK |

### 离线语音与 AlwaveKotlin（2026-12-13）

- `STATIC_DONE` 独立模块 `:alwave` 完成 Kotlin 频谱、二阶弹簧、胶囊几何、View 和可选 Compose 适配。按上游 `22e4f2a7` 六组原始向量逐帧核对，最大误差为 6.93416e-6。模块 7 项 JVM 测试、独立 Release AAR、Sources JAR、本地 Maven 和临时 Android 消费项目编译通过。
- `DEVICE_PENDING` 真实麦克风、动态视觉、刷新率和功耗由人工验收。

- `STATIC_DONE` 已用 NDK 28.2、QAIRT 2.40.0.251030 和 ONNX Runtime 1.28.2 构建 sherpa-onnx 2.0.3 窄接口 JNI。私有推理进程承接可能退出进程的原生调用。主机端使用同版本 Python 包、校验后的 CPU INT8 模型和 JFK 公开音频跑通识别与 Silero VAD。Android 运行和 HTP 执行回执待验。
- `STATIC_DONE` 已在两个 Release 包内核对 16 KB 主机 ELF、独立 Hexagon Skel、通用模型和配套 Stub。Stub 依赖的 `libcdsprpc.so` 由厂商提供，清单声明为可选。语音资源不参与 Rime 数据清单生成。

- `STATIC_DONE` 已实现固定摘要的 CPU 模型下载、双后端选择、设备缓存原子切换、内存策略和匿名历史。定向 JVM 测试覆盖损坏及中断恢复、摘要不符和符号链接拒绝、模型路由、释放时间、统计和单输入法清单。

- `STATIC_DONE` 单路 AudioRecord 向识别和频谱供数。音频管线的 5 项 JVM 测试覆盖抗混叠、缓冲所有权、延迟消费、分段与去重、并发和取消。65 秒分段测试使用确定性样本及测试回调，实际连续听写仍待设备验证。

- `STATIC_DONE` 工具栏与 HyperOS 入口共用语音面板和受编辑器约束的一次性上屏回执。设置及诊断页接入 Miuix、频谱预览与 8 种语言资源。集成阶段 233 项主应用 JVM 测试通过，两个 Release 经 R8、签名、清单、16 KB 对齐和 44 项原有 Rime 资源一致性验证。

- `STATIC_DONE` 新编译的二进制在发布指针切换前仅凭暂存的 `model.bin` 重开图，拒绝空文件、损坏缓存和加载失败的版本。JVM 测试覆盖模拟重开失败时保留原缓存。实际首次编译与跨进程复用待设备核验。

#### 识别、频谱与交付边界

入口、授权和提交由主输入法管理。进入面板保留原有拼音组合，返回同一会话时保留字母键盘大小写。确认后，`postRimeJob` 串行执行 `commitLiteral`，原有组合由 `finishBeforeLiteral` 先处理。原组合与听写文字携带同一编辑器回执，旧会话作废，最终文字仅入队一次。录音器采用单声道 PCM16，优先 48 kHz，回退 16 kHz。识别队列上限 750 个 20 ms 音频块，加载等待超过 12 秒或缓冲耗尽时停止采集并报告错误。可视化单独保留最近两个块。两者在块归还前独占各自的样本数组。

```mermaid
flowchart LR
  A["工具栏或 HyperOS 底栏"] --> B["编辑器、权限和模型状态校验"]
  B -->|首次准备| C["校验、设备编译或下载 CPU 数据"]
  C -->|明确开始| D["AudioRecord"]
  B -->|已就绪| D
  D --> E["AlwaveKotlin 50 次分析/秒"]
  E --> F["按屏幕帧时钟更新弹簧和胶囊"]
  D --> G["低通抽取或 16 kHz 直通"]
  G --> H["Silero VAD 与重叠分段"]
  H --> I["私有进程中的 SenseVoice"]
  I --> J["临时预览与最终结果"]
  J -->|确认或自动上屏| K["Rime 队列与编辑器回执"]
```

**模型与运行库。** [sherpa-onnx 2.0.3 源码](https://github.com/k2-fsa/sherpa-onnx/tree/v2.0.3)的 `OfflineSenseVoiceModelQnn` 在目标文件不存在时从库生成图并保存二进制，存在时调用 `contextCreateFromBinary` 和 `graphRetrieve`。使用 C++ 原生配置，避免 AssetManager 入口。编译后只传目标二进制重开。缓存位于 `noBackupFilesDir/speech/graph-*/model.bin`，用 `current` 指针切换。键包含模型标识、版本、摘要、10 秒窗口、INT8、词表、ABI、SoC、HTP、框架、QAIRT、系统构建、安全补丁和页大小。强制 CPU 时不初始化 HTP。自动模式记住失败的环境，回退使用单独的 ONNX 文件；手动准备或重新检测可以重试。Rime 用户目录与备份不含语音数据。

HTP 候选映射为 SM8350 对应 V68，SM8450、SM8475 对应 V69，SM8550 对应 V73，SM8650 对应 V75，SM8750 对应 V79，SM8850 对应 V81。应用检查对应 Stub 和 Skel，设置推理进程的 `ADSP_LIBRARY_PATH`，实际加载由 QNN 和厂商 FastRPC 决定。SDK 和原始模型只在本机暂存，构建新副本时按 [README](../README_ZH.md#构建带高通加速的安装包) 准备。QNN 组件逐文件摘要见 [清单](../voice-native/qnn.sha256)。CPU 模型来自固定修订 `2365baeacb507f821a0c8120fcee3d484dba7a07`，SHA-256 为 `c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51`。Silero VAD 来自 [sherpa-onnx 的模型发布页](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx)，以摘要 `9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6` 固定。模型管理只下载具有固定长度和摘要的普通数据文件，无需解压用户提供的归档。

**诊断口径。** 用单调时钟测量模型校验、编译及保存、冷加载、VAD 初始化、录音和识别器就绪、首次预览、推理、停止至最终结果和编辑器提交。RTF 为含临时识别的累计推理时间除以 VAD 判定为语音的样本时长，关闭 VAD 或使用诊断片段时按输入时长计算。分段数只统计最终段，送入模型的时长累计每次解码，补齐按 10 秒标称窗口折算，固定窗边界重叠为 640 ms。FFT、分析、实际绘制频率和交接耗时按当次采集统计，交接计时从读取音频块至更新 View 目标值。内存读取 Android Debug 的进程 PSS 和原生堆，Java 堆取 Runtime，NPU 独占内存无可靠接口。历史上限 20 次，按模型、后端、编译、冷加载或热复用分组，P95 取升序第 ⌈0.95n⌉ 项。权限拒绝、未准备、取消和无音频时不生成模拟波形。

**独立库。** `SpectrumAnalyzer` 接收单声道 Float 或 PCM16，`step` 支持调用方复用数组。胶囊宽 4 dp、间距 3 dp，最小高度等于基础宽度，最大高度为区域的 90%，增宽上限 14.5%。弹簧播放参数为 0.325 秒、阻尼比 0.83，暂停为 0.60 秒、阻尼比 1。历史按前三帧读取，六段分箱保留跨界频点原始权重。16 kHz 限制到 8 kHz 并保留 81 Hz 首段边界。与上游文档公式有差异时以 Swift 和 Web 源码及原向量为准。

| Swift 原始信号，每组 60 帧 | 6 段最大绝对误差 | 36 段最大绝对误差 |
| --- | ---: | ---: |
| log_chirp | 2.883228975e-6 | 6.934158534e-6 |
| pink_noise | 1.797515869e-7 | 3.622274780e-7 |
| short_pulse | 1.914235689e-7 | 7.975513151e-7 |

`STATIC_DONE` 本地 Maven 快照为 `ing.fuyaoskyrocket:alwave:0.0.0-SNAPSHOT`。已检查 AAR、Sources JAR、POM 和 Gradle Module Metadata。临时 Android 消费项目编译了 View 与 Compose 示例，另一个不带 Compose 的应用通过 Release R8 与打包。AAR 为 40,815 字节，Sources JAR 为 12,274 字节。未对外发布。

| 变体 | 原 APK 字节 | 本批 APK 字节 | 增加字节 |
| --- | ---: | ---: | ---: |
| fuyaoRelease | 15,978,467 | 238,239,648 | 222,261,181 |
| miuiRelease | 15,978,443 | 238,239,612 | 222,261,169 |

两个包均为本地开发证书签名。每包 21 个原生文件，压缩后通用模型 158,772,308 字节，QNN 库 53,334,112 字节。解压后的全部原生库约 390 MiB，CPU 数据另需约 228 MiB，编译缓存以本机实际生成量为准。离线模型按 1.6 秒间隔生成临时预览，采用 9.6 秒硬切和基于文本前后缀的重叠去重。

#### 人工验收

| 状态 | 项目 | 核对内容 |
| --- | --- | --- |
| `DEVICE_PENDING` | 输入入口 | 工具栏、HyperOS 底栏、隐藏工具栏后单独调用底栏、快速重复点击、标题栏返回、Rime 方案与中英文、Shift 和拼音组合、密码框与隐私框。检查三套皮肤、深浅模式、横竖屏、安全区和透明材质 |
| `DEVICE_PENDING` | NPU 与缓存 | 小米 17 Ultra 首次编译和 model.bin 生成，第二次冷启动、重启应用及手机后命中缓存。60 秒内复用、超时及手动释放、清除缓存、重新编译、低存储、取消、中断恢复。分别用强制 CPU 与 NPU 对相同片段测试，核对 HTP 图执行成功回执，再开启飞行模式听写 |
| `DEVICE_PENDING` | 听写 | 普通话、粤语、中英混合、日语、韩语、数字、日期、时间和专业术语。连续超过 10 秒和 1 分钟，核对首字、末尾、跨窗漏字与重复。临时结果、手动确认、自动上屏、选区替换、取消不改原拼音、切换输入框和应用后旧结果不能提交 |
| `DEVICE_PENDING` | 权限与设备 | 拒绝、永久拒绝、系统设置返回、隐私开关、麦克风占用、蓝牙及音频路由切换、后台和隐藏停止采集。诊断测试和听写互斥 |
| `DEVICE_PENDING` | 频谱 | 与[上游演示](https://kmgcc.github.io/apple-like-waves/)对比形状和真实说话节奏。核对静音收缩、起音弹簧、停止重录连续性、60/90/120 Hz、减少动效、长录音发热与耗电、隐藏后无 FFT 和动画帧循环 |
| `UNVERIFIED` | 设备结果 | 尚无设备运行记录。不能确认 HTP 是否可访问、编译和加载耗时、识别准确率、实时率、温升与功耗。Android 上的模型下载、权限返回、实际听写与上屏均待人工确认 |

<details>
<summary>本批 Git 改动文件清单（相对仓库根目录）</summary>

| 目录 | 文件 |
| --- | --- |
| `.` | `.gitignore`、`AGENTS.md`、`README.md`、`README_ZH.md`、`build.gradle.kts`、`settings.gradle.kts` |
| `alwave` | `LICENSE`、`README.md`、`README_ZH.md`、`THIRD_PARTY_NOTICES.md`、`build.gradle.kts`、`gradle.properties`、`settings.gradle.kts` |
| `alwave/examples` | `Example.kt` |
| `alwave/src/main` | `AndroidManifest.xml` |
| `alwave/src/main/kotlin/ing/fuyaoskyrocket/alwave/compose` | `CapsuleSpectrum.kt` |
| `alwave/src/main/kotlin/ing/fuyaoskyrocket/alwave/core` | `BandLayout.kt`、`RealFFT.kt`、`SpectrumAnalyzer.kt` |
| `alwave/src/main/kotlin/ing/fuyaoskyrocket/alwave/geometry` | `CapsuleMetrics.kt` |
| `alwave/src/main/kotlin/ing/fuyaoskyrocket/alwave/physics` | `CapsuleSpringFollower.kt` |
| `alwave/src/main/kotlin/ing/fuyaoskyrocket/alwave/view` | `Artwork.kt`、`CapsuleSpectrumView.kt` |
| `alwave/src/main/resources/META-INF` | `alwave-LICENSE` |
| `alwave/src/test/kotlin` | `GoldenTest.kt`、`SpectrumTest.kt` |
| `alwave/src/test/resources/golden-vectors` | `log_chirp_36bands.json`、`log_chirp_6bands.json`、`pink_noise_36bands.json`、`pink_noise_6bands.json`、`short_pulse_36bands.json`、`short_pulse_6bands.json` |
| `app` | `build.gradle.kts`、`proguard-rules.pro` |
| `app/src/main` | `AndroidManifest.xml` |
| `app/src/main/aidl/ing/fuyaoskyrocket/keyboard/input/voice` | `IOfflineEngine.aidl` |
| `app/src/main/java/ing/fuyaoskyrocket/keyboard` | `KeyboardApplication.kt` |
| `app/src/main/java/ing/fuyaoskyrocket/keyboard/core` | `LiteralTarget.kt`、`RimeApi.kt`、`RimeEngine.kt`、`RimeEvent.kt` |
| `app/src/main/java/ing/fuyaoskyrocket/keyboard/data/prefs` | `AppPrefs.kt` |
| `app/src/main/java/ing/fuyaoskyrocket/keyboard/input` | `InputView.kt`、`KeyboardService.kt` |
| `app/src/main/java/ing/fuyaoskyrocket/keyboard/input/bar` | `KawaiiBarComponent.kt` |
| `app/src/main/java/ing/fuyaoskyrocket/keyboard/input/keyboard` | `KeyboardWindow.kt` |
| `app/src/main/java/ing/fuyaoskyrocket/keyboard/input/voice` | `AudioPipeline.kt`、`Microphone.kt`、`ModelFiles.kt`、`OfflineEngineWorker.kt`、`VoiceDiagnostics.kt`、`VoiceInputWindow.kt`、`VoiceMetrics.kt`、`VoicePermissionActivity.kt`、`VoicePreferences.kt`、`VoiceRuntime.kt` |
| `app/src/main/java/ing/fuyaoskyrocket/keyboard/ui/main` | `MainActivity.kt` |
| `app/src/main/java/ing/fuyaoskyrocket/keyboard/ui/main/settings` | `SettingsRoute.kt` |
| `app/src/main/java/ing/fuyaoskyrocket/keyboard/ui/main/settings/behavior` | `KeyboardSettingsFragment.kt`、`VoiceSettingsFragment.kt` |
| `app/src/main/java/ing/fuyaoskyrocket/keyboard/utils` | `AppUtil.kt` |
| `app/src/main/jniLibs/arm64-v8a` | `libonnxruntime.so`、`libsherpa-onnx-jni.so` |
| `app/src/main/res/drawable` | `ic_voice_stop.xml` |
| `app/src/main/res/values{,-de,-es,-ja,-ko,-ru,-zh-rCN,-zh-rTW}` | `strings_voice.xml`、`strings_voice_delivery.xml`、`strings_voice_input.xml`、`strings_voice_metrics.xml`、`strings_voice_modes.xml`、`strings_voice_panel.xml`、`strings_voice_problems.xml`、`strings_voice_settings.xml`、`strings_voice_stages.xml` |
| `app/src/test/java/ing/fuyaoskyrocket/keyboard/hyperos` | `ImeManifestTest.kt` |
| `app/src/test/java/ing/fuyaoskyrocket/keyboard/input/voice` | `AudioTest.kt`、`RuntimeTest.kt`、`SessionTest.kt` |
| `app/src/voice/assets/voice` | `jfk.pcm`、`silero_vad.onnx`、`tokens.txt` |
| `app/src/voice/assets/voice/licenses` | `FunASR.txt`、`NOTICE.txt`、`ONNX-Notices.txt`、`ONNX-Runtime.txt`、`Silero.txt`、`eigen-src-COPYING.APACHE.txt`、`eigen-src-COPYING.BSD.txt`、`eigen-src-COPYING.MINPACK.txt`、`eigen-src-COPYING.MPL2.txt`、`eigen-src-COPYING.README.txt`、`eigen-src-LICENSE.txt`、`json-src-LICENSE.MIT.txt`、`kaldi_decoder-src-LICENSE.txt`、`kaldi_hmm_gmm-src-LICENSE.txt`、`kaldi_native_fbank-src-LICENSE.txt`、`kaldi_native_io-src-LICENSE.txt`、`kaldifst-src-LICENSE.txt`、`kissfft-BSD.txt`、`kissfft-src-COPYING.txt`、`openfst-src-COPYING.txt`、`sherpa-onnx.txt`、`simple-sentencepiece-src-LICENSE.txt`、`utf8proc-src-LICENSE.md.txt` |
| `docs` | `PLAN.md` |
| `voice-native` | `bridge.cc`、`configure.py`、`qnn.sha256`、`rebuild.sh`、`stage-qnn.py` |

</details>

### 设置分区、独立频谱库与模型交付（2026-12-13）

用户反馈上一批语音识别和频谱在设备上运行正常。未收到具体的推理后端或性能数据。

- `STATIC_DONE` 频谱库迁至同级 [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/tree/8f720902b4e3a081d2c2c371e8e1dbb9059d2867) 仓库。独立 AAR、源码包、临时本地 Maven 和消费示例编译通过。9 项 JVM 测试包含原始向量、Voice Glow 配色与减少动效。键盘已从同级目录编译通过。调用方按每 18 dp 一根估算，上限仍为 36，原手动设置保留。
- `DEVICE_PENDING` 以同一段录音比较深浅色下的七色叠加、起音、停顿和静音收缩。颜色改写自 [Voice Glow](https://libraries.dev/voice)，不在宿主输入框外附加光晕。

- `STATIC_DONE` 新增 Lite 和 Universal 两种语音交付方式，包名和版本相同。精简包从官方 `asr-models-qnn-binary` 下载与 SoC 对应的 10 秒 INT8 归档，通用包保留本机编译。两种包均按需下载 Silero VAD、词表和 CPU 模型，首次准备成功后可以离线听写。两种来源分别计算兼容键。初步验证了精简版 Release、两种方式的编译和 QAIRT 精简暂存。新增归档测试拒绝越界路径、链接、重复与缺失模型。实际 SM8850 归档的 162,023,574 字节及文件摘要通过校验，JVM 解包得到 254,193,664 字节的 `model.bin`，与独立解包 SHA-256 相同。
- `DEVICE_PENDING` 验证首次下载、飞行模式复用、覆盖切换两种版本及失败恢复。精简包依赖厂商支持对应的预编译图，通用包依赖设备端编译，两条路径都以 HTP 执行回执确认。

- `STATIC_DONE` 设置页按 4.7 节调整。实测构建时 8 种语言的 123 个相关资源键及参数对应。诊断记录可按分组查看最近一次、平均值、中位数、P95 或样本数。模型管理按实际安装包和设备能力选择下载、重新下载或本机编译操作。录音或普通测试不自动触发下载。
- `STATIC_DONE` 主项目 235 项及独立库 9 项 JVM 测试通过。四份 Release 的签名与同身份上一批一致，均只注册原输入法服务，保留应用级隐私元数据及底栏广播。检查了原生库摘要、依赖、16 KB 加载段和 APK 对齐，44 项 Rime 数据与上一批逐字节相同。
- `DEVICE_PENDING` 分别核对输入与手势、反馈、语音入口和频谱预览。滑杆拖动、手输和复位均应刷新同一预览，切换标签、离开前台或禁用频谱后麦克风应停止。对比真实听写与固定预览，核验 6 至 36 根胶囊、密度、深浅色和横竖屏。
- `UNVERIFIED` 这批未运行 Android 应用，暂无各机型对官方预编译图的兼容性及两种安装包切换后的设备实测数据。

| 构建变体 | APK 字节数 | 原生文件数 | NPU 模型交付 |
| --- | ---: | ---: | --- |
| fuyaoLiteRelease | 47,988,834 | 19 | 按芯片下载 |
| fuyaoUniversalRelease | 237,805,800 | 21 | 本机编译 |
| miuiLiteRelease | 47,988,798 | 19 | 按芯片下载 |
| miuiUniversalRelease | 237,805,748 | 21 | 本机编译 |

### 日间玻璃、预输入框、候选与字体（2026-12-13）

每批使用 `:app:testFuyaoReleaseUnitTest`、标准精简版 Release 构建和 `git diff --check` 验证。

| 事项 | 状态 | 实现与验证 |
| --- | --- | --- |
| 日间玻璃 | `STATIC_DONE` | 236 项 JVM 测试通过。Apple 面板以 `#B1BCCB` 为中间色，沿用 46% 默认不透明度。字母、功能键分别用 90%、86% 白色，回车使用 94% 的 `#E7ECF3`，避免壁纸强调色干扰。日间现代键面以细边区分亮底，副标计算计入按下态。预览与输入法共用面板和键面 |
| 玻璃验收 | `DEVICE_PENDING` | 在纯白、彩色和暗色页面检查主副标、按下和 Shift 状态、透明度极值、上缘和系统底栏。对照设置预览、夜间和经典皮肤 |
| 软键盘预输入框 | `STATIC_DONE` | 237 项 JVM 测试通过。默认悬浮，模糊范围 0 至 96 dp，默认 24 dp，设为 0 或无背景时停用。默认圆角 18 dp，水平和垂直内边距 14、8 dp，浅色和深色默认透明度分别为 16%、12%。融入模式隐藏局部材质选项，复用主面板和裁切，整行收起后不占高度 |
| 预输入验收 | `DEVICE_PENDING` | 检查长拼音、光标、选区、快速清空和再输入，切换模式并对照横竖屏预览。验证手输和复位、禁用系统模糊、主面板关闭透明、底栏延伸及硬件键盘独立样式 |
| 候选横滑与分页 | `STATIC_DONE` | 241 项 JVM 测试通过。候选条保留全部首批数据，接近末尾时按 32 项增量加载。展开使用最后一个完整可见词之后的绝对索引，到末尾后可从头展开。修正展开页漏取单个尾项的问题。软键盘候选左右内边距各 5 dp，基础最小宽度 36 dp，网格按可用宽度分栏。硬件横排在页内滚动，继续向边缘滑动可翻页，保留页内编号和翻页按钮 |
| 候选验收 | `DEVICE_PENDING` | 验证快速连续输入、长词和重复词、横滑后展开与选词、最后一项、长按、两种展开布局及硬件键盘横竖排、边缘翻页和数字键选词 |
| 系统字体 | `STATIC_DONE` | 三套皮肤、候选和预览共用字体选择。开启时将普通字、功能键和标题的逻辑字重 400、500、550 交给系统，保留 HyperOS 的字体替换与 Android 粗体调整。小米滑杆只用于识别配置变化，取消样字推算和强制覆盖字重轴。关闭时优先从 Android 已安装的 Roboto 构建皮肤字体，缺字体或缺字时使用系统回退。表情字体独立选择 |
| 字体回归 | `STATIC_DONE` | 标准 Lite Release 构建及 304 项共享 JVM 单测通过。临时主机测试使用编译后的字体选择代码和模拟的 Android 字体接口，覆盖开关往返、字重调整、滑杆变化、静态和可变 Roboto 及缺少该字体时的回退 |
| 版本与打包 | `STATIC_DONE` | `:app:assembleFuyaoRelease` 和 `:app:assembleMiuiRelease` 通过。标准版和 HyperOS 版各生成 Lite 与 Universal 两种 arm64-v8a APK。四包通过原生库、开发证书签名和 16 KB 对齐检查 |
| 字体验收 | `DEVICE_PENDING` | 在经典、Gboard Pro、Apple 下开关“使用系统字体”，对照 HyperOS 系统界面的字母、数字和汉字。调整系统字体、字重滑杆与 Android 粗体后重新唤起键盘，核对主副标、功能键、候选、预输入、弹层和固定预览 |

### 首次下载输入方案（2026-12-13）

- `STATIC_DONE` 移除朙月拼音及其变体、笔画、配套词典和八股词频表。保留用户方案删除、依赖保护、恢复和旧事务日志兼容。主机校验 FuyaoRime `v20261212` 完整包的 SHA-256 与 GitHub 记录一致，使用项目安装器向空目录写入 97 个文件，其中有 11 套方案。
- `STATIC_DONE` 标准版 245 项 JVM 测试通过，覆盖来源解析、缓存与源文件检查、首次安装失败回滚及重试、旧版方案删除事务恢复。标准版和 HyperOS 版的 Lite 与 Universal 包均通过构建、签名和 16 KB 对齐检查。四包的 34 项共享资源摘要一致，默认列表为空，APK 与描述符中均无方案、词典或八股词频表。新增文案覆盖 8 种语言。
- `DEVICE_PENDING` 在空目录下验证手填来源、断网重试、下载取消、旋转与重启、部署完成后进入启用引导，核对实际输入和再次启动时离线复用。已有可用方案时核对系统设置入口、用户词库和增量更新。

### 键盘字号、材质、候选与选择器（2026-12-13）

各批使用 `:app:testFuyaoReleaseUnitTest`、`:app:assembleFuyaoLiteRelease` 和 `git diff --check`。测试数按本批实际运行的 Lite Release 报告统计。

| 批次 | 状态 | 结果或验收重点 |
| --- | --- | --- |
| 1 字号、顶栏与中英键 | `STATIC_DONE` | 248 项通过。数字和运算符使用独立基线。主键、副标、选择器和软候选可分开调整。布局预览切换字母与数字。顶栏按可见项分配整行。中英键默认行为显示字或 En，系统切换行为显示地球 |
| 1 人工验收 | `DEVICE_PENDING` | 横竖屏和窄窗检查字号极值、手输、复位、弹层、密码数字行和麦克风隐藏。核对三套皮肤的语言键、长按、空格宽度与实际切换 |
| 2 现代键帽 | `STATIC_DONE` | 249 项通过。Apple 主字和功能字为 420 和 500，系统字体仍走原映射。现代键帽用连续圆角和内沿高光，底影排除键面内部。Apple 圆角 9.5 dp，面板 26 dp，雾面基色为浅色 #E8EDF3 和深色 #181B20。Gboard 保留独立配色，经典沿用原绘制路径 |
| 2 人工验收 | `DEVICE_PENDING` | 对照设置预览核验浅色、深色、彩色壁纸上的按压、Shift、回车、空格与副标。检查不同圆角下上缘光效及系统模糊降级 |
| 3 候选与展开 | `STATIC_DONE` | 253 项通过。横排首选高亮，左右各 10 dp，最小 44 dp。序号用绝对索引加一，默认关闭，8 至 18 dp。手势越过系统阈值并满足纵向位移大于横向的 1.25 倍后接管，键盘和候选互补裁切，按 28% 和速度落位，关闭动画时直接切换 |
| 3 人工验收 | `DEVICE_PENDING` | 检查编号开关、横滑、长按、快划、反向拖动、半途取消、横竖屏切换、候选更新及关闭动画后的触摸响应 |
| 4 展开筛选 | `STATIC_DONE` | 257 项通过。分段栏取代展开后的横排候选，因此从绝对索引 0 开始，每批最多 300 项。滚至底端或点“加载更多”继续。按词频、单字、部首、总笔画或表情查看，首笔按首字前缀过滤。拼音变化取消过滤和取词，清空笔顺。已验证 20,992 条记录、扩展区单字、重复词、跨页索引及组合表情 |
| 4 人工验收 | `DEVICE_PENDING` | 各模式点选与长按、快速输入和删除、连续筛选与清空、空结果继续加载、网格与流式切换。筛选栏及列表置顶后的首行上划收起，其他行上划浏览。基本区外的单字仍可选，缺少笔画或部首数据时按 ? 分组 |
| 5 横滚与搜索 | `STATIC_DONE` | 262 项 JVM 测试通过，0 失败、0 跳过。表情和符号竖屏 4 行、横屏 3 行，颜文字分别 3 行和 2 行。内置 1,923 个序列均有关键词，其中 506 个有中文和拼音别名。8 种语言的 18 个新增资源键一致 |
| 5 打包 | `STATIC_DONE` | 标准 Lite Release 为 44,109,705 字节，版本 27.0.0，版本码 27000000，开发证书签名、原生库与 16 KB 对齐校验通过。清单保留单输入法服务和隐私元数据。两份离线索引及许可与源码逐字节一致，Rime 共享资源仍为 34 项 |
| 5 小米精简版 | `STATIC_DONE` | 本地 `main` 已合入 `codex/keyboard-panels`。构建记录对应源码 `ba24fae7`，`miuiLiteRelease` 包名为 `com.baidu.input_mi`，44,109,657 字节。共享 JVM 单测 262 项通过。小米包通过原生库、开发证书签名、16 KB 对齐及单输入法服务检查。已核对两份离线索引及许可，34 项 Rime 资源与标准精简版逐字节相同 |
| 5 人工验收 | `DEVICE_PENDING` | 核对分类点击与连滚、最近使用、长按肤色、单色字体、标点变体、上下划和长按退格。搜索拼音和英语，检查模拟光标、清空、空结果、回车、系统返回、宿主焦点及切换应用后的搜索串清理 |

汉字索引由 `tools/cjk_meta.cpp` 读取 ICU 79 的 CLDR Unihan 部首分组和 rime-stroke `1e8fff9` 的 `stroke.dict.yaml` 生成。词典只作生成输入，不进入 APK。原数据可从仓库历史 `6b5ef048:app/src/main/cpp/rime/rime-stroke/stroke.dict.yaml` 取得。按 C++17 链接 `icu-i18n` 和 `icu-uc`，以原数据为标准输入，标准输出重定向至 `app/src/main/res/raw/cjk_meta.bin`。每字存部首、笔数及每字节两笔的笔顺，取同一字最后列出的笔顺并据此计数。生成文件 203,908 字节，SHA-256 为 `0af73621cdc2753a59ed1d1b860240e85cd6c6379124af01cfe4ecab18a72fb8`。许可见 `cjk_notices.txt`。

各项设置保存到原有偏好。按键主字按 60% 至 160% 调整，副标独立按 60% 至 150% 调整。符号、表情、颜文字单元格按 70% 至 140% 调整。软候选正文 12 至 28 dp，默认 18 dp，序号默认 11 dp。四组滑杆支持预览、手输和复位，不改硬件键盘的候选字号。

Apple 玻璃键面用渐变和内沿高光区分键面与背景。浅色 0.85 dp、深色 0.75 dp 的双层底影只画在轮廓外。Apple 回车键用蓝底白图标标明操作，主按键不做位移或缩放。候选条通过间距区分词项，只在展开按钮前保留短线。拖动时上下两块内容互补裁切，松开后用 220 至 260 ms 减速动画完成过渡，关闭动画时直接切换。

表情搜索使用 `res/raw/emoji_keywords.tsv`。每行是空格分隔的表情序列、制表符及搜索词。中文常用词由项目维护，拼音来自 ICU Han-Latin 和人工校正，英文包含 Unicode 字符名。查询只匹配当前可用目录，新增目录项需补充关键词。选择器内按键不会提交搜索串，回车选中第一个匹配项。关闭搜索、隐藏输入法或更换编辑器时取消检索并清空搜索串。

<details>
<summary>五批改动文件清单</summary>

源码目录相对 `app/src/main/java/ing/fuyaoskyrocket/keyboard/`，测试目录为 `app/src/test/java/ing/fuyaoskyrocket/keyboard/`，其他路径相对仓库根目录。

| 目录 | 文件 |
| --- | --- |
| `.` | `AGENTS.md` |
| `app` | `build.gradle.kts` |
| `data/prefs` | `AppPrefs.kt`、`ManagedSettings.kt` |
| `data/theme` | `KeyboardSkin.kt` |
| `input` | `BaseInputView.kt`、`FrostedGlassOverlayView.kt`、`HyperPanelLayer.kt`、`InputView.kt`、`KeyboardService.kt`、`PanelSegments.kt` |
| `input/bar` | `KawaiiBarComponent.kt` |
| `input/bar/ui` | `CandidateDrag.kt`、`CandidateReveal.kt`、`CandidateUi.kt`、`IdleUi.kt`、`ToolbarRow.kt` |
| `input/bar/ui/idle` | `ButtonsBarUi.kt`、`ClipboardSuggestionUi.kt`、`NumberRow.kt` |
| `input/candidates` | `CandidateItemUi.kt`、`CandidateViewHolder.kt` |
| `input/candidates/expanded` | `CandidateFilter.kt`、`CandidatesPagingSource.kt`（移除）、`ExpandedCandidateLayout.kt`、`ExpandedCandidatesAdapter.kt`、`GridPagingCandidateViewAdapter.kt`（移除）、`PagingCandidateViewAdapter.kt`（移除）、`SpanHelper.kt`（移除） |
| `input/candidates/expanded/decoration` | `FlexboxHorizontalDecoration.kt`、`FlexboxVerticalDecoration.kt`（移除）、`GridDecoration.kt`（移除） |
| `input/candidates/expanded/window` | `BaseExpandedCandidateWindow.kt`（移除）、`ExpandedCandidateWindow.kt`、`FlexboxExpandedCandidateWindow.kt`（移除）、`GridExpandedCandidateWindow.kt`（移除） |
| `input/candidates/horizontal` | `HorizontalCandidateComponent.kt` |
| `input/clipboard` | `ClipboardEntryUi.kt` |
| `input/editing` | `TextEditingButton.kt` |
| `input/keyboard` | `CommonKeyActionListener.kt`、`KeyDef.kt`、`KeyDefPreset.kt`、`KeyDrawable.kt`、`KeyLabelLayout.kt`、`KeyView.kt`、`LangSwitchBehavior.kt`、`NumberKeyboard.kt`、`TextKeyboard.kt` |
| `input/picker` | `EmojiSearch.kt`、`PickerCells.kt`、`PickerGrid.kt`、`PickerLayout.kt`、`PickerPageUi.kt`（移除）、`PickerPagesAdapter.kt`（移除）、`PickerPaginationUi.kt`（移除）、`PickerPolicy.kt`、`PickerTabsUi.kt`、`PickerWindow.kt`、`PickerWindowPreset.kt` |
| `input/popup` | `PopupEntryUi.kt`、`PopupKeyboardUi.kt` |
| `input/wm` | `InputWindowManager.kt` |
| `ui/main/settings/behavior` | `KeyboardSettingsFragment.kt`、`SymbolSettingsFragment.kt` |
| `ui/main/settings/theme` | `KeyboardPreview.kt`、`KeyboardPreviewUi.kt` |
| `app/src/main/res/raw` | `cjk_meta.bin`、`cjk_notices.txt`、`emoji_keywords.tsv` |
| `app/src/main/res/values{,-de,-es,-ja,-ko,-ru,-zh-rCN,-zh-rTW}` | `strings_candidate_filters.xml`、`strings_candidate_index.xml`、`strings_key_sizes.xml`、`strings_picker_search.xml` |
| `app/src/main/res/values-zh-rCN` | `strings.xml` |
| `JVM 测试` | `CandidateControlsTest.kt`、`CandidateFilterTest.kt`、`KeyControlsTest.kt`、`KeyboardSkinTest.kt`、`PickerGridTest.kt` |
| `docs` | `PLAN.md` |
| `gradle` | `libs.versions.toml` |
| `tools` | `cjk_meta.cpp` |

</details>

### 部首排序、工具栏和键盘设置（2026-12-13）

- `STATIC_DONE` 部首分组固定将 ? 排在末尾，已知部首仍按命中数降序，同组保留 Rime 顺序。新增回归测试覆盖未知组数量最多的情况。共享 JVM 单测 263 项和标准 Lite Release 构建通过。
- `DEVICE_PENDING` 在含扩展区候选的方案中核对分组和点选。
- `STATIC_DONE` 键盘设置滚动区延伸至标签和手势区下方，标签下沿使用 Miuix 渐进模糊，安全区留在滚动内容末尾。滑杆的数字与复位按钮共用固定高度操作区。首页统一 24 dp 图标槽，词库备份从首页走 Fragment 导航，外部归档仍由原 Activity 接收。263 项共享单测和标准 Lite Release 构建通过。
- `DEVICE_PENDING` 核对手势区滚动、标签下缘、滑杆来回复位、首页对齐、备份进出动画、归档导入与分享。
- `STATIC_DONE` 剪贴板卡片直接切换置顶，长按菜单和崩溃日志页支持颜色状态列表。常用语支持添加、修改、确认删除、从非敏感剪贴板条目保存及点选上屏，保存在应用私有免备份目录。265 项单测及标准 Lite Release 构建通过。
- `DEVICE_PENDING` 设备崩溃记录显示日志页取主题色失败，剪贴板长按使用同一属性与解析方式。复验长按、置顶、敏感遮罩、常用语管理及重启保留。
- `STATIC_DONE` 工具栏和启用的 Rime 方案共用左侧六点拉手，按实测行高跨行排序，支持边缘滚动、取消和辅助功能上移下移。工具栏松手保存，方案排序仍需点应用。266 项共享单测和标准 Lite Release 构建通过。
- `DEVICE_PENDING` 检查大字体换行、跨多行拖动、边缘滚动和取消后顺序。
- `STATIC_DONE` 工具栏把已启用与可添加按钮分开，主题与虚拟键盘合并为键盘设置。状态区和工具栏共用方案选择、重新部署、重载和同步操作。当前方案的开关按选项名保存，使用时重新解析菜单，不保存临时动作 ID。保留原状态区入口，补充常用语和颜文字。267 项单测与标准 Lite Release 构建通过。
- `DEVICE_PENDING` 核对不同方案的开关与多选菜单、动态标签、窄窗横滚、密码框、状态区长按和工具栏预览。
- `STATIC_DONE` Apple 仅在原生玻璃配色使用固定雾面、键帽和回车色，其余配色取主题色。三套皮肤默认显示中英键，保留手动关闭值。移除 OriginOS 旧触控分发、偏好及无调用的设备判断。共享单测 268 项，标准 Lite Release 构建通过。
- `DEVICE_PENDING` 切换 Apple 深浅、纯色、动态和无背景配色，核对预览与键盘。检查 Gboard 中英键及多指连打。
- `STATIC_DONE` 候选条与展开面板在固定预览中切换，预输入示例从初次测量就参与布局。正文和序号共用实际组件，支持词项留白、高亮圆角、面板行高、序号格式、间距、垂直偏移与不透明度，横竖列数按各自宽度预览。融入式预输入保留在候选条上方，宿主的内容避让以候选条为界。270 项共享单测和标准 Lite Release 构建通过。
- `DEVICE_PENDING` 对照横排、网格和流式模式，检查序号与长词、切换标签、首字出现及宿主输入框位置。
- `STATIC_DONE` 触控槽与高亮背景分别测量，背景包住序号和正文，设置背景后再应用左右留白。网格宽度同时计入序号、文字、内边距及外侧间隔。单测覆盖长短词和带序号时的留白，271 项共享单测与标准 Lite Release 构建通过。
- `DEVICE_PENDING` 比较单字、四字和长句、单行与展开时高亮两侧的距离。
- `STATIC_DONE` 已通过 ADB 只读核对 HyperOS 底栏模块的切换键盘、切换语言和语音广播。接收器只接受当前包定向的非导出广播。切换键盘走 Rime 中英切换，语言列表由已启用方案和英文直输生成。方案详情可覆盖自动语言与键位映射，数字和电话框保留数字键盘。274 项共享单测和标准 Lite Release 构建通过。
- `DEVICE_PENDING` 核对实体底栏两侧动作、模式切换、密码和隐私输入框，以及日语罗马音、粤拼等已安装方案的实际输入。
- `STATIC_DONE` “键盘设置”中的“布局”新增自绘底栏开关，默认开启。左侧打开输入语言与方案列表，右侧进入听写。核对 HyperOS 模块两种底栏布局，原左右按钮与背景同级。识别出同一输入法窗口内的左右按钮时复用其父布局，离开时恢复原按钮。其他设备在导航避让上方预留竖屏 48 dp 或横屏 44 dp。275 项单测及标准 Lite Release 构建通过。
- `DEVICE_PENDING` 比较开关前后抬高距离、原按钮恢复、手势避让、快速切换应用、受保护输入框、横屏和透明背景。
- `STATIC_DONE` ADB 振动服务历史中，小米版包名下有 70 条标记为 MEDIA 的 DynamicEffect 记录，SystemUI 有 2 条 HARDWARE_FEEDBACK 因其他振动正在执行而被忽略。未能从时间戳确认是同一次操作。RichTap 仅调用可显式传入 USAGE_TOUCH 的接口，缺失时用 Android 触控振动。松手和自动重复不延长仍在执行的自定义脉冲，按键离开可见区域时撤销重复与长按任务。276 项 JVM 测试和两个 Lite Release 构建通过。
- `DEVICE_PENDING` 使用同一输入框分别测试 Android 和 HyperOS 方式，核对触控用途、按下、长按、连删、松手和紧接着的返回手势反馈。设备未提供支持触控属性的 RichTap 接口时，按键反馈页应显示回退结果。

本轮变更涉及 `input/bar`、`input/status`、`input/clipboard`、`input/candidates`、`input/keyboard`、`input/dialog`、`input/KeyboardDock.kt`、`input/InputView.kt`、`input/KeyboardService.kt`、`core`、`hyperos`、`data`、`rime` 和 `ui`。设置和应用内备份入口使用同一导航栈，外部分享和打开归档仍交由原 Activity。自绘底栏的区域由 `KeyboardDock` 和 `DockPlacement` 管理，厂商接口仅由 `HyperOsImeBridge` 读取。输入语言由已启用的方案和英文直输决定，界面语言仍由 Android 管理。

### 统一键位与三套皮肤（2026-12-13）

- `STATIC_DONE` 字母和横竖屏数字键位移入 `KeyboardLayouts.kt`，触控宽度归 `KeyDef` 管理，按键行统一等高。字母底行为数字、符号、表情、逗号、句号、空格、中英、回车，隐藏中英键只扩展空格。正在输入时重建外观保留主键盘类型与大小写。标准 Lite Release 和 277 项共享 JVM 单测通过。
- `DEVICE_PENDING` 比较三套皮肤的字母、数字、横屏、边缘触控与中英键隐藏。复验切换外观时的数字模式、Shift 锁定和标点提交。
- `STATIC_DONE` 经典键面按 Fcitx5 for Android `0f4ef1d5` 的无边框、阴影、描边和涟漪规则绘制。核对上游 PixelLight、PixelDark、图标和按键预览框，恢复底部或右上角单副标，保留共享上下划动作。280 项共享 JVM 单测和标准 Lite Release 通过。
- `DEVICE_PENDING` 核对经典原配色、空格条、圆形回车、按下反馈、边缘矩形预览和横屏副标。
- `STATIC_DONE` 启用“丰富符号”后，经典、Gboard Pro 和 Apple 按同一份上下划映射显示副标，动作相同只显示一次。键面和预览共用对称留白与矮键角标。“符号标注”关闭时保留手势，经典的普通单副标仍可选择位置。291 项共享 JVM 单测及标准 Lite Release 构建通过。
- `DEVICE_PENDING` 横竖屏切换三套皮肤，核对 Q、C、V、逗号和数字键的上下标注与实际划动结果。检查隐藏标注和切回普通模式。
- `STATIC_DONE` Gboard Pro 的四种外观、五套明暗配色、动态取色和 AMOLED 纯黑已接入主键盘和设置预览。旧版 Material 偏好继续识别，透明度、模糊和圆角拆分为独立设置。提取数据复核、283 项共享单测、标准 Lite Release 和差异检查通过。
- `DEVICE_PENDING` 对照原项目的键帽和配色，核对明暗模式、按压状态、透明底色和图标。
- `STATIC_DONE` Gboard Pro 菜单及麦克风使用同一套工具栏外观参数。Expressive 菜单有十二瓣与四瓣过渡，受应用和系统动效开关控制。其他三种模式分别绘制圆形渐变、半透明波纹和黑红按钮。284 项共享单测与标准 Lite Release 构建通过。
- `DEVICE_PENDING` 核对实际工具栏与固定预览、打开菜单时的形变、快速按压和取消、禁用动效后的即时切换。
- `STATIC_DONE` `KeyboardWindow` 在输入框初始化完成后恢复按键状态。仅在方案对应的键位未变时恢复手动选择的字母或数字模式及 Shift 状态。285 项共享单测和标准 Lite Release 通过。
- `DEVICE_PENDING` 分别在自动重置键盘开关打开和关闭时换肤，再将方案键位从 26 键改为数字键位，检查新配置优先。
- `STATIC_DONE` `KeyView` 保留触控槽和弹窗定位。原有内层视图 `KeyFaceView` 负责绘制、字形测量和按下反馈，不增加视图层级。Apple 和 Expressive 的外缘间距改为键面内缩。移除已由独立表情键取代的逗号角标，保留逗号上下划。286 项共享单测和标准 Lite Release 通过。
- `DEVICE_PENDING` 检查横竖屏首末行留白、无边框 Shift 激活色、窄屏文字和边缘气泡定位。
- `STATIC_DONE` 已同步 `AGENTS.md`、双语 README、关于页和本节记录。`tools/extract-gboard-pro.py` 校验通过，8 种语言的 13 条 Gboard Pro 资源键一致。286 项共享单测全部通过。`fuyaoLiteRelease` 和 `miuiLiteRelease` 均通过原生库、开发签名和 16 KB 对齐检查。两包各有一个输入法服务，34 份 Rime 共享资源一致，均包含三个 HyperOS 广播动作和 Gboard Pro 外观资源。版本保持 `27.0.0`，版本码 `27000000`。

主要改动包括 `input/keyboard/KeyboardLayouts.kt`、`KeyDef.kt`、`BaseKeyboard.kt`、`KeyboardWindow.kt`、`KeyView.kt`、`KeyFaceView.kt`、`ClassicKeyFace.kt`、`GboardProKey.kt`、`data/theme/KeyboardPalette.kt`、`GboardProTheme.kt`、`GboardProSpec.kt`、`ThemePrefs.kt`、`input/bar/ui/ProToolbarDrawable.kt`、`input/popup/PopupEntryUi.kt` 及 `ui/main/settings/theme/` 下的主题设置与预览。

### 在线彩色表情字体（2026-12-13）

- `STATIC_DONE` “表情和符号”保留系统样式和内置 Noto 单色样式。按需下载 [Google Noto 3D Emoji 3.054](https://github.com/googlefonts/noto-emoji/tree/e20cbc2bbec1926686be9f9bee7d1d2cfa1fea0e/3D/fonts) 的 128 像素完整字体和 [Apple Color Emoji 第三方转换版](https://github.com/samuelngs/apple-emoji-ttf/releases/tag/macos-26-20260722-484daf4e) 的 Linux TTF。选择样式与下载分开。表情网格、最近使用、搜索、长按肤色和预览共用选择。两份彩色字体均不打入 APK。
- `STATIC_DONE` 主机完整下载两份字体，文件大小分别为 147,882,884 和 115,969,256 字节，SHA-256 与 Google Git LFS 指针及 Apple 转换项目的发布摘要一致。HarfBuzz 对 1,923 个内置序列的单字形检查结果为 Google 1,923 个、Apple 1,908 个。Android 选择时独立验证样例字形的来源和彩色像素，缺字回退系统。290 项 JVM 单测、标准 Lite Release 和差异检查通过。
- `DEVICE_PENDING` 验证手机直连下载、取消与重试、校验、切换、重启离线复用和删除。检查肤色、旗帜、组合表情、缺字回退和发送字符。Apple 字体由第三方转换，使用条件以 Apple 许可为准。
- `STATIC_DONE` `CandidateItemUi` 给无注释的独立表情应用当前字体，换回文字时恢复原字形。候选与网格只监听字体变化，下载进度不触发重排。已同步双语 README 和项目规则。290 项单测、标准与小米 Lite Release、开发签名、16 KB 对齐及 8 种语言资源检查通过。两包均含字体来源与许可、下载地址、摘要及内置单色字体，不含在线字体文件，34 项 Rime 共享资源保持一致。版本保持 `27.0.0`。
- `DEVICE_PENDING` 切换字体后核对横排与展开表情候选，滚动复用单元格时检查普通文本、序号和注释。
- `STATIC_DONE` `EmojiFontOptions` 将五个表情分别放在等宽槽位，预览固定单行 48 dp 高。`AutoScaleTextView` 按字形实际宽高等比缩放。290 项单测和标准 Lite Release 通过。
- `DEVICE_PENDING` 在窄窗、系统大字体和四种表情样式间切换，核对五个样例同排、无遮挡和面板高度稳定。

### 统一表情资源更新（2026-12-13）

- `STATIC_DONE` 三套字体和 Unicode 清单已接入同一更新流程。移除 APK 内置单色字体，保留系统字体与内置 18.0 清单。旧版单色选择无本地文件时回退系统。旧版彩色字体和 Unicode 清单可在原目录读取。内容摘要变化时显示待更新版本和大小，校验通过后切换当前记录，正在使用的样式同步刷新。
- `STATIC_DONE` 标准 Lite Release 和 291 项常规单测通过。另以本次获取的 GitHub 响应、Noto 单色文件和 Unicode 原文完成一次独立集成检查。验证三套字体的版本解析、单色文件 Git 标识、Unicode 18.0 的 1,923 个基础序列与英文名称、安装记录重开和摘要校验。该检查使用临时数据，不作为常规测试的网络依赖。
- `DEVICE_PENDING` 实机检查新装、旧版迁移、检查更新、取消、离线重启、损坏恢复、选中字体更新、Unicode 恢复、表情面板和搜索联动。

### Android 边到边检查约定（2026-12-13）

- `STATIC_DONE` 项目规则已明确 `edge-to-edge` 技能的调用条件和检查范围，涵盖滚动视口、系统栏与输入法避让、内容裁切和公共组件。
- `STATIC_DONE` 输入法与设置预览共用 `ToolbarRow`。展开、收起及可见按钮数量变化时，两端各固定为 44 dp。中间可见按钮均分余宽，像素取整后宽度最多相差 1 px。没有可见按钮时中间仍可显示剪贴板提示。304 项共享 JVM 单测通过，布局测试覆盖 0 至 9 个中间按钮、窄窗横滚所需的最小宽度和余宽分配。
- `DEVICE_PENDING` 复验快速展开和收起、窄屏横滑、密码框隐藏动作及 Rime 动态按钮变化时两端的位置。

### 设置页滚动范围与边到边（2026-12-13）

- `STATIC_DONE` `SettingsScaffold`、`SettingsScreen` 和 `FuyaoScreen` 将设置和 Rime 列表的阅读宽度限制移入内容内边距，短页、横屏留白与标题区可响应纵向拖动。主题网格、许可页、词库备份、引导、日志及键盘设置同步调整。键盘设置保留固定预览，六个标签各自保存滚动位置。
- `STATIC_DONE` 291 项常规单测及标准、小米两个 Lite Release 构建通过。两包均通过开发签名、16 KB 对齐、原生库、单输入法服务、34 份 Rime 共享资源和 8 种语言表情资源校验。两包都不含三套可下载字体，未包含旧版字体固定下载链接。版本保持 `27.0.0`。
- `DEVICE_PENDING` 从标题、固定预览、两侧留白和末项以下起滑，检查短页、长页、横竖屏、分屏、三键导航、手势区、键盘弹出和 Rime 部署栏收放。检查首末项可达、固定控件点击、标签横滑及纵向拖动。

### HyperOS 原生按键触感（2026-12-13）

- `STATIC_DONE` 只读复核 HyperOS 4 的框架。键盘标志取自 `MiuiHapticFeedbackConstants.FLAG_MIUI_HAPTIC_KEYBOARD`（本机为 268435478），与 MIUIX 的 268435479、属性 `7,2` 和 Android 公开效果编号分开。线性马达路径把触控属性传给 Vibrator，`always=false` 保留系统检查。自定义强度按百分比除以 100 传递，`USAGE_PHYSICAL_EMULATION` 是厂商原因字符串。本机 `sys.haptic.infinitelevel=true`，RichTap 没有触控属性重载。
- `STATIC_DONE` 系统预设和 RichTap 分开探测，输入法与反馈页共用应用上下文和缓存。构造参数 `onceOnly=true` 不注册监听。本机厂商 `release()` 内部会取消振动，最后一个使用者退出时只释放应用引用。
- `STATIC_DONE` 自动模式按小米键盘预设、Android View、设备明确支持的预定义效果、短单次脉冲顺序请求。RichTap 仅在主动选择时尝试。旧 `Android` 与 `HyperOS` 选择分别保留为自定义脉冲与 RichTap。松手与重复默认关闭，开启后分别保留至少 40 ms 和 100 ms 的反馈间隔，独立按下不受限。前两批各通过 291 项 JVM 测试和标准 Lite Release 构建。
- `STATIC_DONE` 按键反馈页按引擎和设备能力显示可调参数。自定义强度分按下和长按，均默认 50%。试振和按键共用路由，分别展示请求回执、降级原因和可用接口。八种语言的触感和共用设置资源已核对，291 项 JVM 测试和标准 Lite Release 构建通过。
- `STATIC_DONE` 304 项 JVM 测试（含 19 项触感测试）及标准、小米两个 Lite Release 构建通过。旧版原生预设标志与 MIUIX 编号的对应关系按调研资料核对，在当前框架中直接请求键盘标志的路径未发现包名限制。框架对部分包名的重映射针对其他入口。振动服务历史不能确认旧版 MEDIA 请求与返回手势丢失的因果关系。
- `DEVICE_PENDING` 在两种包名下核对私有接口可访问性和系统服务记录，对比小爱输入法普通按键。测试强度 0%、弱、中、强，快速连按、长按和连续删除，松手后立即从左右边缘返回，隐藏键盘后检查残留反馈。在无触控重载与非小米设备上核对降级路径。实际马达执行和手感由人工验收。

### 表情预览随字体刷新（2026-12-13）

- `STATIC_DONE` Android 17 的 `TextView.setTypeface` 在内部文字布局为空时不主动请求重排和重绘。`AutoScaleTextView` 使用自己的字形测量与绘制，现对比换字体前后的 `paint.typeface`，在实际字体变化时作废文字度量和缩放结果。表情外观的五槽单行预览和键盘布局页使用 `EmojiLibrary.State.faceFor`，布局页监听字体加载与变更。默认肤色通过挥手样例预览。
- `STATIC_DONE` 标准 Lite Release 和 291 项 JVM 单测通过。临时主机测试使用切换前后的控件字节码，模拟无内部布局的 TextView 和不同字宽，七个文本各切换四次。字符不变时，修复前 0/28 次请求重排与重绘，修复后 28/28 次。重复设置相同字体不触发额外刷新。
- `DEVICE_PENDING` 切换系统、Noto 单色、Google 3D 和 Apple 样式，检查预览即时变化、切回系统、肤色、相同样式更新、窄屏五槽、字母和数字布局预览。

### 字母键盘底行与表情键字号（2026-12-13）

- `STATIC_DONE` 移除字母底行的独立句号键，保留逗号上划、X 上划和数字键盘的小数点。“显示中英切换键”继续控制语言键。设置预览与输入法按相同的功能键字号缩放表情图标，图标尺寸不改变触控范围。16 项键位、皮肤和划动测试及标准 Lite Release 构建通过。
- `DEVICE_PENDING` 横竖屏切换三套皮肤，核对语言键开关、空格宽度、按键字号预览与实际图标大小。

### 符号库与底部分类（2026-12-13）

- `STATIC_DONE` 符号和表情共用无框网格，单元格宽 44 dp。底部分类条复用候选条的横向列表样式、边缘渐隐和触控宽度。符号分类用文字显示，表情保留图标。退格键旁的箭头展开分类目录，选择分类后定位到对应列。返回、隐藏键盘及切换编辑器时关闭目录。
- `STATIC_DONE` 符号库按需加载，38 个分类共 7,134 个不同条目，其中 6,983 个单码点和 151 个组合，原有 556 项全部保留。对照 [Unicode 18.0 字符数据库](https://www.unicode.org/Public/18.0.0/ucd/) 核对编译后的清单，覆盖平假名和片假名脚本的 709 个码点、54 个共用码点及另外 3 个方框片假名。缺字码位和组合标记的虚线圆只用于显示。8 种语言的分类名称、307 项共享 JVM 测试及标准 Lite Release 关键 lint 检查通过。
- `DEVICE_PENDING` 检查横竖屏分类条惯性滚动、选中项跟随、展开跳转及返回。核对三套皮肤无框显示、标点长按和划动、罕见假名、浊音组合及最近使用的上屏结果。

### 应用与 README 图标（2026-12-13）

- `STATIC_DONE` 标准版和小米版共用普通与圆形自适应图标，包含日夜底色、单色图层和五档密度的备用图标。中英文 README 按明暗主题选择图标，默认使用浅色图。商店图保存在 `store/play_store_512.png`。已核对全部 20 份资源与原件一致，两种 Lite Release 的资源编译与链接通过。
- `DEVICE_PENDING` 在桌面和系统输入法列表核对图标显示，检查明暗模式、圆形裁切及主题图标效果。

### 分类导航、输入交互与皮肤设置（2026-12-13）

- `STATIC_DONE` 符号底栏显示分类内的代表字符，展开目录保留名称。点选分类后保留目标，手动滚动网格后恢复跟随。切换高亮不重新绑定相邻标签，底部操作键共用按键振动。选择器与候选条定向测试通过。
- `DEVICE_PENDING` 复验隔一项跳转、连续快速切换、最近使用为空与横竖屏振动。

- `STATIC_DONE` 丰富符号在英文模式使用 ASCII 标点和数字行符号，显示、气泡与划动共用映射。主键已是回车时取消回车副标及上划动作，编辑器动作变化后同步刷新。21 项相关测试通过。
- `DEVICE_PENDING` 在中英切换、组合输入、搜索和发送动作间检查提示与划动。

- `STATIC_DONE` 自动和 HyperOS 跟随系统时仍使用厂商键盘触感。启用自定义强度后优先使用按比例驱动的系统触觉基元，其次按幅度发送短脉冲。两者不可用时尝试厂商比例和原预设。20 项触感测试通过。
- `DEVICE_PENDING` 同一设备对比 0%、25%、50%、100% 的按下与长按试振，核对实际按键回执和马达强弱。

- `STATIC_DONE` 融入和悬浮预输入框按可见边界开放触控，点按和拖动经输入队列修改 Rime 光标。过滤辅助文字、绘制用光标和格式化分隔符后按原始输入 UTF-8 字节偏移定位。已转换文段内部按未匹配长度估算。预输入定向测试和标准 Lite 原生编译通过。
- `DEVICE_PENDING` 复验长拼音拖动、分段选词后的插入删除和悬浮框外的宿主触控。

- `STATIC_DONE` 表情搜索复用 `TextKeyboard` 和 `NumberKeyboard`，切换语言时更新键位与离线关键词。CLDR 48 关键词按语言加载，继续支持拼音别名和英文。非英文方案通过串行引擎的独立隐私会话补充候选词，查询不送入宿主。22 项相关测试及标准 Lite 原生编译通过。
- `DEVICE_PENDING` 验证中英、粤语、日语和数字键位，确认切换与取消不修改编辑器。生成词表使用 `python3 tools/emoji-locales.py <CLDR 48 core.zip>`，先校验源文件摘要。

- `STATIC_DONE` 空格长按新增“按住说话，松开上屏”，未设置过长按行为时默认选用，保留已保存的选择。实时听写在工具栏显示横向声谱和临时结果，候选出现时缩短声谱。停顿后只提交新增的已确认语句，有组合输入时暂缓。取消、离开键盘和编辑器变更作废待提交文本。28 项语音、会话和键盘测试通过。
- `DEVICE_PENDING` 验证权限、模型准备、松手截尾、识别途中打字、连续短句、取消、隐藏和切换宿主，核对声谱与候选同时显示。

- `STATIC_DONE` 工具栏和候选条分别增加整体左右留白（0 至 72 dp），工具栏支持 44 至 64 dp 的最小按钮宽度，顶栏共用可调高度。窄屏优先保证操作区域，预览使用相同布局。12 项键位及候选条测试通过。
- `DEVICE_PENDING` 检查窄窗、横屏和圆角面板的留白、滑杆复位与预览。

- `STATIC_DONE` 新增 `:skins:core`、`:skins:classic`、`:skins:gboard-pro` 和 `:skins:apple` 四个 Android 库模块。共用模块提供键面几何与轮廓，各皮肤持有独立默认尺寸和绘制实现，应用继续管理主题映射、手势和键位。Gboard Pro 参数表重新生成并核对，20 项相关测试通过。

- `STATIC_DONE` 三套皮肤分别保存键帽不透明度、功能图标大小、主键和功能键字重。Gboard Pro 和 Apple 新增横竖屏横纵间距、圆角比例、阴影、涟漪，以及适用样式的边缘高光。系统字体模式隐藏自定义字重。21 项皮肤与键位测试通过，包含大间距和小高度检查。
- `DEVICE_PENDING` 逐一核对设置预览、输入键面和横竖屏切换，各套皮肤的复位互不影响。

- `STATIC_DONE` 自绘底栏新增高度、左右留白和图标尺寸设置，符号与表情网格新增格宽和横竖屏行数设置。普通符号划动、丰富符号划动和光标步距分开调整。314 项共享 JVM 测试与标准 Lite 关键 lint 检查通过。
- `DEVICE_PENDING` 在厂商底栏、分屏和横屏检查尺寸约束、手势灵敏度和网格可用高度。

### 启动时缺少剪贴板数据库实现（2026-12-13）

- `STATIC_DONE` 小米 Lite（`c1bcd890`）和两份本地 Universal（`1b87dc48`）的生成目录和 APK 均缺少 `ClipboardDatabase_Impl`。在主机上使用各变体的编译结果调用 Room 2.8.5 的实例化方法，三者均抛出 `ClassNotFoundException`。同批标准 Lite 可以实例化。保持源码不变，关闭 KSP 增量处理后，小米 Lite 恢复生成数据库、DAO 和三份迁移实现。
- `STATIC_DONE` 已关闭 KSP 增量处理，使用 Room 工厂在编译期直接引用实现类。四个 Release 变体均可在主机实例化数据库和 DAO，314 项共享 JVM 测试通过。数据库名称、版本及迁移规则保持不变。
- `DEVICE_PENDING` 覆盖安装同包名修复包后核对冷启动、输入法唤起、剪贴板历史与词库。本次未取得手机上的崩溃堆栈。

### 键盘外观和输入交互（2026-12-14）

- `STATIC_DONE` 工具栏按固定两端按钮的中心距分配中间区域，图标纵向对齐计入首行键面上方留白。只有 Gboard Pro 的专用背景接收展开状态。工具栏和按键控制 9 项测试通过。
- `DEVICE_PENDING` 检查首次展开、按下与收起、不同图标数量和窄屏横滚。

- `STATIC_DONE` “键盘外观”按调整对象拆分，原设置键保留。候选条去掉固定起始留白，预输入框单独设置 0 至 72 dp 外边距，预览与实际键盘共用窄屏限制。预输入、候选和按键定向测试通过。
- `DEVICE_PENDING` 验收固定预览、滑杆复位、横竖屏、圆角裁切与大字号。

- `STATIC_DONE` 融入式预输入在显隐边界调整布局，逐帧只移动文字和共用背景，动画期间按当前分辨率请求屏幕支持的最高刷新率，结束或分离时释放。面板和预输入定向测试通过。
- `DEVICE_PENDING` 核对快速连续组词、撤销、宿主位置、圆角模糊和实际帧率。

- `STATIC_DONE` 剪贴板长按使用 Material 3 菜单，回收或重新绑定条目时撤销菜单。常用语的加号和空列表直达页内编辑器，避让键盘并请求输入焦点。保留空白、重复及敏感条目限制，首条保存序列化和剪贴板定向测试通过。
- `DEVICE_PENDING` 复验从设置、输入法与剪贴板新增，确认保存后重启仍可点选。原故障尚未取得设备复现记录。

- `STATIC_DONE` 系统字体模式可导入一份本地字体（TTF、OTF 或 TTC 首个字面，最大 128 MiB）。在私有免备份目录试加载后原子替换，按系统缺字的字符簇补绘，不替换已能显示的文字。字体、符号和候选定向测试通过。
- `DEVICE_PENDING` 复验厂商字体、扩展汉字、混排、表情、无效字体及替换和删除后的预览。

- `STATIC_DONE` 自绘底栏地球键点击循环切换已启用的方案和英文直输，长按展开玻璃列表。列表按真实底栏位置避让，显示当前方案及语言，保留管理入口。方案映射、循环与底栏定向测试通过。
- `DEVICE_PENDING` 复验连续点击、长按松手、切换宿主、系统底栏挂载、横屏滚动和关闭模糊时的显示。

- `STATIC_DONE` 实时听写首轮在收集 320 毫秒音频后发起识别，后续间隔随推理耗时调整。此阶段曾将临时结果写入输入框，后续行为以“开发者诊断与实时听写”为准。按住听写和确认面板保持独立。自绘底栏采用线形麦克风，听写中显示圆形底色，再点可停止。语音定向测试通过。
- `DEVICE_PENDING` 验收实际出字延迟、光标移动与手动增删、快速切换输入框。

- `STATIC_DONE` 两个自绘底栏按钮按下时沿用键盘振动，直接点击和无障碍操作补齐跳过按下事件的反馈。地球键长按采用长按强度。按键、底栏与振动定向测试通过。
- `DEVICE_PENDING` 在本机底栏与厂商按钮区分别复验实际振感、禁用状态和单次触摸无重复反馈。

- `STATIC_DONE` 面板和听写频谱分别保存颜色、0.5 dp 细胶囊及几何和响应参数，首次迁移保留已保存的调整。键盘内预览与实时听写共用 `DictationBar`，复用频谱库的单色与 Voice Glow 绘制。语音定向测试通过。
- `DEVICE_PENDING` 复验频谱单色、细条、独立复位、试听与实际录音，检查横竖屏候选并排显示。

- `STATIC_DONE` 实时听写在排队前和实际交付时检查选区及组合输入，避免覆盖手动选择。323 项共享 JVM 测试全部通过，8 套语言资源的 15 个新增键一致。版本保持 27.0.0。
- `DEVICE_PENDING` 实际听写中选中文字或切换输入框，核对选区未被覆盖，未交付时可见失败提示。

- `STATIC_DONE` 中英文 README 在项目简介后展示同一张键盘截图 `docs/keyboard-preview.jpg`，按原始比例居中显示。

### 开发者诊断与实时听写（2026-12-14）

- `STATIC_DONE` 语音识别诊断和 HyperOS 诊断统一从“开发者”进入，保留原有诊断页面，移除语音输入和 Rime 页的旧入口。导航引用检查及标准 Lite Release Kotlin 编译通过。
- `DEVICE_PENDING` 从开发者页进入两项诊断并返回，核对原有操作和滚动位置。

- `STATIC_DONE` 实时听写只提交已处理完成的语段，临时文字仅在工具栏预览。录音和语音交付分开执行。Rime 组词或编辑器选区占用时暂存已完成内容，选词或解除选区后主动补交，不依赖下一次语音回调。展开和收起候选面板不再取消实时听写，同一编辑器和输入连接的安全重启保留听写。手动停止处理尾段，取消、隐藏键盘或更换输入连接作废待交付结果。326 项共享 JVM 测试通过，版本保持 27.0.0。
- `DEVICE_PENDING` 连续说两段并穿插打字、展开候选和选字，检查录音未中断、临时文字未写入宿主、待交付内容按序上屏。分别检查停止、取消、收起键盘和切换输入框。

### Android CI 与 27.0 发包（2026-12-14）

- `STATIC_DONE` 在干净检出目录中按 CI 布局引入同级频谱库，主应用 326 项、频谱库 9 项 JVM 测试通过。标准和 HyperOS 两个纯 CPU Lite Release 通过构建、包名、源码提交和 16 KB 对齐检查。全量下载脚本实测通过，17 个 QAIRT 文件及通用模型与本地交付组件逐字节一致。
- `STATIC_DONE` 仅保留三段式发布标签推送入口。普通提交和 PR 不运行 CI。27.0 使用原开发证书，本机生成双语说明及四包校验清单，草稿上传并核对后再推送 `v27.0.0`。工作流执行全量测试和构建，再校验草稿中的签名、版本、包名、源码提交、模型交付、16 KB 对齐与摘要并发布。旧包混用不同源码提交的情况已在本地验证可拦截。
- `STATIC_DONE` `v27.0.0` 指向 `d8620900`。本机 335 项测试通过，同一提交的四个开发证书签名 APK 和 `SHA256SUMS` 已上传草稿，GitHub 返回的五项摘要均与本地一致。草稿保留，由维护者自行发布。
- `UNVERIFIED` 维护者提供的日志显示 `sdkmanager: command not found`（退出码 127）。构建与发布步骤改用 Ubuntu 镜像内的 SDK 工具完整路径。修复仅在主分支，原标签及其工作流不变，修复后的托管执行待验证。
- `DEVICE_PENDING` 人工验收安装升级、首次方案部署、HyperOS 底栏和不同芯片上的听写。

### FuyaoUI 接入（2026-12-16）

- `STATIC_DONE` 应用设置、界面语言、主题、导航、关于及开源许可使用 FuyaoUI。应用保留三套键盘皮肤、输入方案、录音权限和推理进程。频谱改由同版本的 `alwave` 制品提供。构建方式见[构建指南](BUILD_ZH.md)。
- `DEVICE_PENDING` 主分支构建需复核系统设置入口、重启、频谱预览与实际听写。切换应用语言及主题后检查输入法身份、剪贴板和方案选择。

### 界面文案

标题直接说明对象或动作，状态与说明分行，版本号、来源、时间和错误原因各有对应位置。统计数量和方向用括号补充。文案不使用中点拼接，中文使用弯引号和全角标点。输入法实际提供的标点、外部方案名和原文不改写。删除前列出对象、后果、限制和可恢复范围。

| 本轮项目 | 状态 | 验收重点 |
| --- | --- | --- |
| 构建和命名空间 | `STATIC_DONE` | 两种构建的 JNI 导出、构造器、原生依赖与方案资源一致。兼容入口保留旧输入法组件名 |
| 振动 | `DEVICE_PENDING` | 默认自动选择系统触感，检查按下、长按、松手、重复和返回手势。可选 RichTap 的接口和 HE 1.0 四点曲线参考 [GKME](https://github.com/RobertPiers/gkme-controller-mouse/blob/main/docs/richtap-hd-vibration.md) |
| 安装与部署 | `DEVICE_PENDING` | 以同一签名覆盖版本码不高于当前构建的旧包后核对系统输入法选择、设置、词库和首次部署期间的首批按键 |
| 设置导航 | `DEVICE_PENDING` | Fragment 1.9.1 配合属性动画和系统预测性返回，检查返回取消、未保存修改、横屏挖孔及键盘遮挡 |
| 高级材质 | `DEVICE_PENDING` | 核对 Android 17 局部模糊、AGSL 玻璃边缘和底栏两个图标。导航栏与强制手势各 60 px 时只避让一次，系统栏已占位时不重复增加高度 |
| 键盘和设置 | `DEVICE_PENDING` | 系统设置冷启动及返回、外观标签切换、按键字号和副标、系统字体、下划复制粘贴、剪贴板和表情更新 |
| UU 远程 | `DEVICE_PENDING` | 默认精确匹配 `com.netease.uuremote`，保留原全局开启状态。分别核对中文、ASCII、回车及手机端和远端回执 |
| 用户方案与备份 | `DEVICE_PENDING` | 批量删除及恢复、打开同步包、恢复后分享、电脑端解压和再次同步 |

APK 分析使用 `aapt2 dump badging`、`aapt2 dump xmltree --file AndroidManifest.xml` 和 `jadx`，分析对象为 `超级小爱输入法_0.2.1571.b691a20a.apk`（SHA-256 见 3.3 节）。APK 的反编译产物不进入本仓库。Gboard 的完整提取结果留在本地 `reference/gboard-18.8.3/`。键盘采用其中 50 个矢量及 3 个 Shift 位图，使用提取的几何、主题、表情与设置分组。未定位的布局细节按现有控件适配，见 3.6 节。

**续做提示词**

```text
在 FuyaoKeyboard 的 Git 根目录工作。先读 AGENTS.md 和 docs/PLAN.md，核对 git status、Release 构建记录和第八节的待验收项。修改前确认反馈对应的真实设备、变体和版本。按任务授权更新台账及本地提交。
```
