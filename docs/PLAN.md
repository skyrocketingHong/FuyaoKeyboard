# FuyaoKeyboard 实施方案

状态：P0 至 P7 的实现与本地构建验证见第八节。真机输入、更新和 HyperOS 效果由人工验收。更新日期：2026-12-12。

## 一、结论

1. **路线**：以 fcitx5-android 为基线派生，把 Rime 插件并入主应用，裁掉其余引擎和插件，再新增 Rime 管理与更新模块。键盘布局、候选栏和输入连接处理沿用上游代码，新功能用 Kotlin 和 Compose Material 3 以新增模块实现。
2. **Rime 融合**：Rime 插件只提供原生库、数据文件和翻译域，没有独立进程，融合属于构建层面的改动。
3. **包名与全面屏优化**。目标设备已内置包名为 `com.xiaomi.type` 的小米输入法。HyperOS 版按最新决定改用小米版百度输入法的包名 `com.baidu.input_mi`，运行时探测系统底栏和材质支持。
4. **高级材质**：小爱输入法通过反射调用系统隐藏接口实现材质，其中包括一个按包名判定的模糊白名单。第三方输入法可以调用同样的接口，能否出效果由系统放行决定。方案按“能力探测加三级降级”设计，并提供诊断页在真机上取证。

## 二、需求与落地方式

| 需求 | 落地方式 | 验收口径 |
| --- | --- | --- |
| 只保留 Rime 一个引擎 | 派生 fcitx5-android，Rime 插件并入主应用，移除其余插件与内置中文引擎 | 单一 APK 安装后能用 FuyaoRime 配置输入 |
| Rime 方案查看与管理 | 新增 Rime 管理模块：方案列表、方案详情、启用与排序、切换、配置文件浏览与编辑 | 管理页的操作与引擎行为同步 |
| 直接部署与更新 Rime 规则 | 配置源抽象，首批实现 FuyaoRime Release 源，在应用内完成下载、合并和重部署 | 全量安装与增量更新各验证一次 |
| HyperOS 安装兼容与全面屏适配 | `identity` 构建维度使用独立包名。输入法探测底栏并调整窗口边距 | 安装时避开内置输入法的包名冲突。底栏与键盘高度待实机确认 |
| HyperOS 高级材质与圆角，做成皮肤开关 | 皮肤抽象：Material、Hyper、Classic；Hyper 依次走系统材质、AOSP 模糊、近似渲染 | 皮肤切换即时生效，降级原因可见 |
| Kotlin 与最新 Android 特性，Android 17 以上 | minSdk 和 targetSdk 为 37，compileSdk 为 37.1；新模块用 Compose Material 3；跟进 Android 17 行为变化 | Release 构建通过，并在 Android 17 设备上运行 |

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

本机构建使用 JDK 25.0.1、Gradle 9.9.3、Android SDK 37.1、Build Tools 37.0.0、NDK 28.2.13676358、CMake 3.31.6、Extra CMake Modules 和 GNU gettext。Android SDK 37.1 用于编译，应用要求 Android 17。

### 3.6 Gboard 界面提取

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

采用“派生 fcitx5-android 并做减法”。备选方案是只复用 librime、用 Compose 重写键盘外壳，没有采用：键盘布局、候选栏、输入连接处理和横屏与平板适配是上游多年积累的部分，重写的成本和风险远高于裁剪，而新功能可以先用 Compose 以新增模块实现。

项目基于 fcitx5-android 的 `0f4ef1d5` 派生。主分支保留 FuyaoKeyboard 的开发记录，导入时的上游历史归档到本地 `reference/`。

### 4.2 模块结构

```mermaid
flowchart TB
    subgraph app["app（由 fcitx5-android 派生）"]
        kb["键盘、候选、剪贴板<br/>沿用上游"]
        theme["data/theme<br/>主题引擎"]
        bridge["hyperos<br/>系统注入接口的反射封装与能力探测"]
        skin["skin<br/>KeyboardSkin：Material、Hyper、Classic"]
    end
    subgraph rime["rime（新增，Kotlin 与 Compose）"]
        api["api：RimeCtl、方案与配置仓库"]
        source["source：配置源"]
        deploy["deploy：更新编排"]
        ui["ui：Material 3 管理页面"]
    end
    subgraph native["原生层"]
        core["lib/fcitx5"]
        librime["app/src/main/cpp/rime"]
    end
    kb --> skin --> theme
    bridge --> skin
    api --> librime
    deploy --> source
    deploy --> api
    ui --> api
    ui --> deploy
    kb --> core --> librime
```

代码命名空间保持 `org.fcitx.fcitx5.android` 不变，只修改 `applicationId`。JNI 符号名、Provider 授权和内部意图都依赖这个命名空间，改动它的收益小于风险。应用显示名、图标和品牌改为本项目。

### 4.3 Rime 引擎融合

把 `plugin/rime` 合并到 `app/src/main/cpp/rime`：`librime.so` 进入主 APK 的 `lib/arm64-v8a`，成为 `FCITX_ADDON_DIRS` 里的第一个搜索路径；Rime 的预编译数据并入主应用的数据描述；`fcitx5-rime` 加入翻译域。其余插件模块和对应的 `settings.gradle.kts` 条目移除。保留 builtin 拉丁键盘引擎，用于 ASCII 模式下的直接输入。

Rime 源码和默认方案数据纳入主 Git 仓库。保留拼音方案、笔画反查、八股词频、OpenCC 数据以及 Lua 等静态链接依赖。保留 ASCII 直接输入，裁掉独立的英文拼写模块与词典。Android 构建跳过桌面布局依赖 Yoga。

| 纳入路径 | 来源与固定提交 |
| --- | --- |
| `lib/fcitx5/src/main/cpp/fcitx5` | [fcitx5](https://github.com/fcitx/fcitx5/tree/1e00551899f9d0fa5418d899f468b6e421401adf)，裁掉未使用的 `spell`、`quickphrase`、`unicode` 模块 |
| `lib/fcitx5/src/main/cpp/prebuilt` | [fcitx5-android/prebuilt](https://github.com/fcitx5-android/prebuilt/tree/3f987c60ae1485a7b2a2cf7db301726af4700f29)，保留 CMake 所需库、头文件和 OpenCC 数据 |
| `app/src/main/cpp/rime/fcitx5-rime` | [fcitx5-rime](https://github.com/fcitx/fcitx5-rime/tree/00be19a18ea5b5d1748f9fe6f6bad50f42f96781) |
| `app/src/main/cpp/rime/rime-essay` | [rime-essay](https://github.com/rime/rime-essay/tree/054920de4f54c9e5994276a96a4fc2a35cb51aa3) |
| `app/src/main/cpp/rime/rime-prelude` | [rime-prelude](https://github.com/rime/rime-prelude/tree/082425ea0684bca36474415d4a0e8db9b016487e) |
| `app/src/main/cpp/rime/rime-luna-pinyin` | [rime-luna-pinyin](https://github.com/rime/rime-luna-pinyin/tree/56b934b099dfbeab842320f13aa8b461a6ab3e42) |
| `app/src/main/cpp/rime/rime-stroke` | [rime-stroke](https://github.com/rime/rime-stroke/tree/1e8fff9b9494ddec23b0cbc526bcfd8171a6fd48) |

### 4.4 Rime 管理内核

librime 已静态链入 `librime.so`，上游没有给 Java 层留任何 librime 接口。新增一个小的 JNI 面，放在 Rime 模块内并复用同一个 librime 实例，提供以下操作：

| 操作 | 说明 |
| --- | --- |
| 方案列表 | 读取已安装方案的 ID、名称、版本、作者和描述 |
| 当前方案与切换 | 查询当前会话的方案，调用 librime 切换方案 |
| 启用列表 | 读写 `default.custom.yaml` 的 `schema_list`，支持启用、停用和排序 |
| 部署与同步 | 触发全量重部署、同步用户资料；状态以轮询 librime 的维护模式接口和 `rime.log` 为准 |
| 配置读写 | 读写方案与补丁文件，解析 YAML 后暴露为结构化数据 |

保留 fcitx5-rime 的部署通知处理器，在原生层转发并记录 librime 报告的成功或失败。Kotlin 仓库以 `StateFlow` 暴露维护状态、部署结果和日志。

### 4.5 配置源与更新

配置源抽象为统一接口，首批实现三类：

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
    participant E as RimeCtl

    U->>UI: 点击检查更新
    UI->>D: 启动更新
    D->>S: 查询最新 Release
    S-->>D: 版本号与资源清单
    D->>D: 读取本地版本标记，选择增量包或全量包
    D->>S: 下载压缩包
    D->>D: 解压到暂存目录并校验
    D->>R: 备份将被覆盖的文件
    D->>R: 合并文件，保留 installation.yaml 与 userdb
    D->>R: 写入版本标记并刷新 default.custom.yaml 修改时间
    D->>E: 触发重新部署
    E-->>D: 部署进度与日志
    D-->>UI: 结果（成功或已回滚）
```

合并失败或部署失败时按备份回滚，部署状态结束后才恢复文件。安装过程中退出时，应用按事务日志在下次启动时恢复原配置并重新部署。首次配置时，从 Rime 管理页进入更新页面，点击「更新」即可安装 FuyaoRime 全量包。个人词库沿用 FuyaoRime 的做法，通过 Rime 同步快照（`.userdb.txt`）恢复。

### 4.6 包名与 HyperOS 全面屏优化

增加构建维度 `identity`：

| 取值 | `applicationId` | 用途 |
| --- | --- | --- |
| `fuyao` | `ing.fuyaoskyrocket.keyboard` | 默认身份 |
| `miui` | `com.baidu.input_mi` | 小米版百度输入法的包名，用于 HyperOS 适配 |

该维度与 release、releaseUnsigned、debug、debugUnsigned 四个变体组合。仅 `miuiRelease` 使用完整的 `com.baidu.input_mi`。设备已预装同包名且签名不同时，Android 会拒绝安装，可使用标准版。各包名对应独立的 Rime 数据目录。

输入法侧需要配合系统的底栏行为：

- 输入法窗口保持 edge-to-edge。
- 检测到底栏生效时，为键盘预留导航栏高度的底部空间。HyperOS-IME-Unlock 修复的“键盘异常增高”，针对的就是没有这样做的输入法。
- 调用 `customizeBottomViewColor` 让底栏配色跟随键盘，调用 `setMiuiPhraseThemeFollowInputMethod` 同步明暗。

这些调用全部封装在 `HyperOsImeBridge` 中，以反射实现，系统不支持时静默跳过。系统按实际运行的包名判定可用能力。

### 4.7 皮肤开关

皮肤抽象为 `KeyboardSkin`，提供配色角色、按键形状、面板背景、窗口边距和圆角五个要素，设置页以单选切换，切换后立即生效。

| 皮肤 | 配色 | 面板 |
| --- | --- | --- |
| Gboard · Material 3 | 动态取色及 16 套固定配色，独立设置按键边框 | 可选顶部圆角 |
| Hyper | 取自键盘面板的浅深两套材质配色 | 面板全宽贴底，仅上角圆润，叠加边缘高光 |
| Classic | 保留经典主题库、自定义图片及键帽选项 | 可选顶部圆角 |

Hyper 皮肤按三级降级实现，诊断页显示当前命中的级别：

1. **系统材质**。`setHyperMaterialEnabled(true)` 加 `View#setMiSelfBlur` 等隐藏方法，能力探测通过后才启用。
2. **系统合成器的面板模糊**。系统允许跨窗口模糊时，尝试将背景模糊限制在键盘面板范围内，避免模糊键盘外的编辑区。反射访问受限时回退到近似渲染。
3. **近似渲染**。半透明面板、细噪点与边缘高光。

面板使用上圆角轮廓。底部避让空间位于同一背景内，并扣除系统已经预留的高度。清单中声明 `PROPERTY_MIUI_SMOOTH_CORNER_ENABLED`，该属性对第三方输入法窗口是否生效需实测。边缘高光使用项目自己的绘制逻辑。

诊断页集中显示以下状态，并支持一键复制：

- `ro.miui.support_miui_ime_bottom` 的取值。
- `isImeSupport()` 的返回值。
- 各模糊相关系统属性的取值，以及安全设置 `background_blur_enable`。
- `isPassWindowBlurWhitelisted(包名)` 的返回值。
- AOSP 的 `WindowManager.isCrossWindowBlurEnabled()`。

### 4.8 Kotlin 与 Android 17

- minSdk 和 targetSdk 为 37，compileSdk 为 37.1，分批清理按 SDK 版本分支的旧代码。工具链沿用上游版本，减少与上游同步时的冲突。
- 新增界面采用 Compose Material 3，在现有 Fragment 导航中以独立入口承载。状态放在 ViewModel，数据访问放在仓库层。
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
| 系统材质对第三方输入法放行 | 接口可反射调用，白名单规则未知 | 诊断页读取各开关与白名单结果 | 降级到 AOSP 模糊或近似渲染 |
| AOSP 背景模糊 | 面板级合成器能力受系统限制 | 诊断页查看材质级别与跨窗口模糊开关 | 使用半透明面板 |
| 上游在 targetSdk 37 下的行为 | 上游 targetSdk 为 36，未验证 | P1 后在真机回归键盘、候选和剪贴板 | 逐项修复 |
| 构建依赖解析 | 本机已具备 Extra CMake Modules 和 Gradle 9.9.3 | 按 README 执行 Release 构建 | 默认仓库不可达时可在本机按需通过 `-I` 注入可用镜像 |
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
| P6 皮肤 | `KeyboardSkin` 抽象、Material、Hyper 及降级链、皮肤切换界面 | 切换即时生效，降级级别可见；人工验收视觉效果 |
| P7 收尾 | 裁剪内置引擎、接入候选选中的无障碍标注、处理 3.4 节各项、编写文档 | 首个可用版本 27.0.0 的发布准备完成 |

真机相关验收按用户约定由人工完成，台账用 `STATIC_DONE`、`DEVICE_PENDING`、`UNVERIFIED` 标注。

## 七、交付约定

1. 本地项目使用 FuyaoKeyboard、Fuyao Keyboard 和 `ing.fuyaoskyrocket.keyboard`，仓库目录为 `Keyboard`。
2. `miui` Release 使用 `com.baidu.input_mi`。该包名在目标设备上的占用情况、HyperOS 底栏和材质效果待真机确认。
3. GitHub 仓库的地址与可见性尚未指定。当前提交和 APK 均在本地。

## 八、状态台账与续做提示词

| 事项 | 状态 | 说明 |
| --- | --- | --- |
| P0 导入基线 | `STATIC_DONE` | 记录上游来源 `0f4ef1d5`，保留使用中的依赖与许可声明 |
| P1 应用构建 | `STATIC_DONE` | ZCode 在基线完成两种包名乘四种构建类型的八个变体。交付批次重建两种 Release。首个产品版本为 `27.0.0`，界面显示 27.0 |
| P2 Rime 内核 | `STATIC_DONE` | 方案枚举、方案与会话操作、配置读写、原生部署通知和日志 |
| P3 管理界面 | `DEVICE_PENDING` | 方案详情、启用排序、配置浏览编辑和部署状态已接入设置，交互待人工验收 |
| P4 配置更新 | `DEVICE_PENDING` | 支持 FuyaoRime、通用日期标签发布源及本地 ZIP 和目录。失败回滚、进程退出后的配置恢复有 JVM 测试。已校验 20261211 全量包与 20261210 至 20261211 增量包，Android 下载和部署待人工验收 |
| P5 HyperOS 适配 | `DEVICE_PENDING` | 目标设备的内置输入法占用 `com.xiaomi.type`，27.0.1 改用 `com.baidu.input_mi`。安装与底栏效果待人工验收 |
| P6 键盘皮肤 | `DEVICE_PENDING` | Classic 为默认，Material 3 动态取色，HyperOS 按能力选择系统材质或半透明效果。窗口、圆角和切换的视觉效果待人工验收 |
| P7 裁剪与 Android 17 | `DEVICE_PENDING` | 保留内置 Rime、ASCII 键盘及剪贴板，移除其他引擎模块与外部插件机制。候选无障碍反馈和按键音待人工验收 |
| 仓库整理 | `STATIC_DONE` | 主分支保留项目开发记录。参考源码、调研材料和上游历史备份集中到 `reference/`，该目录由 Git 忽略 |
| Gboard 界面提取 | `STATIC_DONE` | 七份规格和一个 Android 资源包（14899 个资源，`aapt2` 编译与链接通过）保存在 `reference/gboard-18.8.3/`，结论见 3.6 节。视觉效果未在设备上验证，未定位项见该目录的 `README.md` |

27.0 本地执行 `:app:testFuyaoReleaseUnitTest`、`:app:assembleFuyaoRelease` 和 `:app:assembleMiuiRelease`，138 项单元测试通过，两种 Release 均生成 `arm64-v8a` APK。应用的最低与目标 SDK 均为 37，本地 Release 使用开发证书签名。下一步由人工验证首次输入、FuyaoRime 更新和中断恢复，以及 HyperOS 底栏与皮肤效果。

27.0.1 重建两种 Release，通过 APK 清单、签名和对齐检查。`miuiRelease` 的包名及 Provider 授权标识已更新为 `com.baidu.input_mi` 与 `com.baidu.input_mi.provider`。

27.0.2 整合原生依赖，移除英文拼写词典。修复路径含空格时 AGP 漏打包 Fcitx5 核心库的问题，应用的 `assemble` 会校验 APK 中的 Rime 和 Fcitx5 运行库。

27.0.3 调整键盘与系统底栏衔接、HyperOS 半透明面板及 Material 3 键帽。设置首页按 Rime、键盘和应用分组，底层选项移入引擎维护。界面语言使用 Android 应用语言设置，独立于 Rime 输入方案。Emoji 和符号使用分类网格，字母副键、声调与数字长按变体以及横屏数字布局参考 [FuyaoKey v2](https://github.com/skyrocketingHong/FuyaoRime/tree/3446dd5/skins/hamster/v2)。日志页支持截图及保存到「下载/FuyaoKeyboard」，Rime 查询失败时在页面上显示原因与重试操作。真机材质、输入和 Rime 入口仍待验收。

27.0.4 修复设置和 Rime 管理页共用的 `ComposeFragment` 渲染入口。真机日志中的 `StackOverflowError` 对应 `ComposeView.Content()` 重入。渲染入口已显式调用 Fragment 的 `Content()`，页面打开效果待真机复测。

27.1（正式版本 `27.1.0`）新增 Rime 设备同步归档，文件后缀为 `.fuyaokeyboardbackup`。本机名称对应 `installation.yaml` 的 `installation_id`。文件打开后先确认，校验压缩包和快照，再关闭 Rime 会话，备份受影响的 LevelDB 目录并调用 librime 合并各设备词库。合并成功后重新同步本机，打包本机目录并调用系统分享。合并失败或进程中断时按本机备份恢复。操作说明见 [Rime 词库备份与恢复](../README_ZH.md#rime-词库备份与恢复)。

两种 Release 通过构建和原生库检查，162 项 JVM 测试通过。实际归档包含 8 个设备目录和 11 份词库快照，已验证解包与元数据校验。5 份文件名为 `fuyao_rime.userdb.txt`、内部库名为 `rime_ice` 的旧快照在暂存目录中转换为 `fuyao_rime`。

| 本轮项目 | 状态 | 验收重点 |
| --- | --- | --- |
| 键盘和设置 | `DEVICE_PENDING` | Material 3 页面、三类皮肤独立选项、预编辑框、横屏手势区、元书 v2 上下划和高级材质的实际模糊 |
| UU 远程 | `DEVICE_PENDING` | 在远程输入兼容模式下检查手机端提交回执和电脑端实际接收 |
| 内置方案与备份 | `DEVICE_PENDING` | 内置方案删除及恢复、打开同步包、恢复后分享、电脑端解压和再次同步 |

APK 分析使用 `aapt2 dump badging`、`aapt2 dump xmltree --file AndroidManifest.xml` 和 `jadx`，分析对象为 `超级小爱输入法_0.2.1571.b691a20a.apk`（SHA-256 见 3.3 节）。APK 的反编译产物不进入本仓库。Gboard 的提取结果只保留在本地 `reference/gboard-18.8.3/`，见 3.6 节。

**续做提示词**

```text
在 /Volumes/Thunderbolt 5 SSD (2TB)/Code/GitHub/Keyboard 中工作。先读 AGENTS.md 和 docs/PLAN.md，核对 git status、Release 构建记录和第八节的待验收项。修改前确认反馈对应的真实设备、变体和版本。按任务授权更新台账及本地提交。
```
