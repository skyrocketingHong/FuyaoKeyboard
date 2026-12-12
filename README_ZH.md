<p align="center">
  <a href="README.md">English</a> | 简体中文
</p>

<h1 align="center">FuyaoKeyboard</h1>

<p align="center">
  以 Rime 为唯一输入引擎的个人安卓输入法，基于 fcitx5-android 派生
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-LGPL--2.1--or--later-blue" alt="LGPL-2.1-or-later 许可证"></a>
</p>

FuyaoKeyboard 是基于 fcitx5-android 派生的个人安卓输入法，支持 Android 17 及更高版本。键盘在本地通过 JNI 调用预编译的 librime 1.16.1。中文方案与英文直输共用一个 Rime 会话。

## 功能

- 在 Rime 管理页浏览方案、调整顺序、切换当前方案和编辑配置文件，并查看部署状态与日志。
- 安装和更新 [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime)。更新器优先选用匹配的增量包，也支持其他使用日期标签的 GitHub 发布源，以及本地 ZIP 或文件夹导入。更新保留安装信息和个人词库。
- 可切换经典、Gboard · Material 3 和 HyperOS 高级材质。诊断页显示 HyperOS 能力、最近的材质请求和降级原因。
- 界面语言和 Rime 方案可独立设置。长按变体和横屏数字布局参考 FuyaoKey v2。

## 构建与使用

构建需要 Android SDK 37.1、Build Tools 37.0.0、NDK `28.2.13676358`、CMake `3.31.6`。Gradle Wrapper 使用 Gradle 9.9.3。构建只编译项目的 JNI 和日志代码，静态链接已纳入仓库的 librime 和依赖，无需初始化 Git 子模块。在仓库根目录构建标准 `arm64-v8a` Release。

```sh
./gradlew :app:assembleFuyaoRelease
```

APK 位于 `app/build/outputs/apk/fuyao/release/`。可按 `signing.properties.example` 配置正式签名。未配置正式签名时，本机构建的 Release 使用开发证书。需要 HyperOS 专用包时，运行 `./gradlew :app:assembleMiuiRelease`，该变体使用小米版百度输入法的包名 `com.baidu.input_mi`。设备已预装同包名应用时请使用标准版。底栏和系统材质是否生效由 HyperOS 决定。

在 Android 17 或更高版本的设备上启用并选择 Fuyao Keyboard。打开「Rime → 检查更新」，选择「更新」即可首次安装 FuyaoRime。用户配置目录为 `Android/data/<包名>/files/data/rime`。

## Rime 词库备份与恢复

1. 在设置首页打开「Rime 词库备份」，为手机设置一个独立名称，例如“我的手机”。保存后会写入本机 `installation.yaml` 的 `installation_id`。每台设备使用不同名称。
2. 在电脑上运行 Rime 的「同步用户资料」。把同步目录内的一个或多个设备文件夹一起压缩成 ZIP，将扩展名改为 `.fuyaokeyboardbackup`。压缩包顶层直接放设备文件夹，例如 `电脑 A/fuyao_rime.userdb.txt`。保留其他设备原有的文件夹。
3. 在 Android 文件管理器打开该文件，或在「Rime 词库备份」中选择「打开备份文件」。确认文件名和本机名称后，点击「合并并分享」。应用校验归档，将各设备的 `*.userdb.txt` 交给 Rime 合并，沿用本机方案、配置和设备标识。若要安装输入方案，请使用「Rime → 检查更新」。
4. 合并完成后，Rime 生成本机最新同步快照，应用自动打开 Android 分享面板。把新文件发回电脑，用 ZIP 工具解压到电脑的 Rime 同步目录，使“我的手机”文件夹与“电脑 A”并列。在电脑上再执行一次「同步用户资料」，即可合并手机上的新词与词频。

回传文件只包含本机同步目录中的用户词库快照、YAML 和文本配置。要单独导出最新资料，点「备份并分享」。如果已经合并成功但导出失败，重新导出即可。分享取消后，仍可在本页点「再次分享」。应用会在合并前备份涉及的本地用户词库，合并失败时回滚，进程意外退出后在下次启动时恢复。

## 键盘、手势与振动

首次使用默认选择 Gboard · Material 3，支持动态取色和 22 套固定配色。经典皮肤保留图片和键帽设置。两者都可以单独开启面板顶部圆角。高级材质可调整模糊半径、不透明度和圆角。系统未放行小米材质时，键盘会请求 Android 17 的局部模糊。若系统关闭模糊，则保留半透明底色。背景覆盖输入法窗口内的底部手势区，按键避开系统手势。

在「虚拟键盘 → 快捷操作」选择「FuyaoKey · 上下划」。上划 Q 输入 1，上划 X 输入小数点，上划逗号输入句号。下划 C 复制，下划 V 粘贴。空格上划选择当前页第二候选，左右划动移动光标。回车上划发送 Enter。已保存的其他划动方向继续有效。

在「虚拟键盘 → 按键反馈」启用「按键时振动」，再选择「Android 原生」或「HyperOS · RichTap」。默认按系统开关使用原生振动。点「试按」或「试长按」比较手感，「高级微调」可分别调整时长和强度。RichTap 另有 HE 频率参数，数值不是赫兹。系统不提供 RichTap 或拒绝调用时，键盘回退至原生振动。时长为 0 时采用系统按键反馈。

| 预设 | 按下时长与强度 | 长按时长与强度 | HE 频率 |
| --- | --- | --- | --- |
| 轻快 | 9 ms，98 | 16 ms，146 | 63 |
| 柔和 | 12 ms，68 | 19 ms，108 | 50 |
| 清脆 | 11 ms，150 | 20 ms，192 | 59 |

## 远程输入

「数据与高级设置 → 远程输入兼容模式」默认只对 UU 远程（`com.netease.uuremote`）生效。原先已开启全局兼容的设备保留「所有应用」。切换后重新聚焦输入框。兼容模式在键盘内显示预编辑文字，显式提交确认后的文字。对于 `TYPE_NULL` 输入框，单个可打印 ASCII 字符优先使用按键事件。密码框以及要求禁止个性化学习的输入框使用直接输入。

分别测试英文字母、中文候选和回车。若仅远端无文字，在「开发者 → 实时日志」中查找 `RemoteInput`。`accepted=true` 只表示手机端输入连接接受了请求，电脑是否收到仍需检查 UU 的转发结果。敏感输入框不记录这些回执。

## 项目结构和第三方来源

- `app/src/main/java/ing/fuyaoskyrocket/keyboard/` 包含键盘、设置和 Rime 管理。Android 前端派生自 [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android) 的 `0f4ef1d5`。为保留系统已选择的输入法，旧服务类名仍作为兼容入口，实际实现位于 `input/KeyboardService.kt`。
- `app/src/main/cpp/rimejni/` 将按键、候选、方案、部署与同步接入 [librime](https://github.com/rime/librime)。`prebuilt/` 的静态库来自 [fcitx5-android/prebuilt](https://github.com/fcitx5-android/prebuilt/tree/3f987c60ae1485a7b2a2cf7db301726af4700f29)，包含 Lua、OpenCC、LevelDB、marisa、yaml-cpp 和 glog。APK 仅装入项目的 `libfuyao-rime.so` 及所需运行库。
- `app/src/main/cpp/rime/` 保留朙月拼音、笔画、八股词频和基础配置。设置中可删除或恢复内置方案，保留用户词库、补丁和其他方案所需的反查数据。[FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime) 提供可选更新源和元书 v2 键位参考。
- Gboard 18.8.3 提供布局、图标、表情及配色素材。振动接口参考 [GKME 的 RichTap 记录](https://github.com/RobertPiers/gkme-controller-mouse/blob/main/docs/richtap-hd-vibration.md)。应用无需安装 Gboard、GKME 或 Shizuku。完整调研资料位于 Git 忽略的 `reference/`。
- `build-logic/` 管理构建和版本，`codegen/` 生成键码映射。依赖来源及验证进度见[实施方案](docs/PLAN.md)。应用内「关于 → 项目与资源」提供相关链接。

## 许可证

[GNU 宽通用公共许可证第 2.1 版或更新版本](LICENSE)。

## AI 辅助开发

本项目在开发过程中使用生成式 AI 协助编码。

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
