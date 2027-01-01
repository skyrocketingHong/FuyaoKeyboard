[English](CI.md) | 简体中文

# Apple 自动构建

在 GitHub Actions 中选择 [Apple builds](../.github/workflows/apple.yml)，以 `all` 和 `verify` 手动运行，即可验证 iPhone、iPad 和 Mac。验证无需签名材料，也不占用分发构建号。

| 触发条件 | 处理方式 |
|---|---|
| PR 涉及 Apple、共享输入、版本源或工作流 | 运行合成测试并无签名编译，不读取签名环境和计数令牌。 |
| main、beta 或 `beta/**` 分支有相关推送，或推送匹配的 vY.M.P-beta… 标签 | 检查通过后，使用受保护的 apple-beta 环境签名并归档 Beta。 |
| [正式 vY.M.P 标签](../.github/workflows/apple-release.yml) | 不过滤路径。标签版本必须与 Versions.kt 一致，提交须已进入 main。测试和签名归档使用独立作业，签名在 apple-release 环境执行。 |
| 手动运行 | 可选 `all`、`ios`（含 iPadOS）、`macos` 或 `simulator`。模拟器仅支持 `verify`。选择 `beta` 或 `release` 时仍须满足上述分支或标签条件。 |

删除分支或标签时跳过构建。工作流自带令牌对仓库只有读取权限。

## 构建与核验

两个作业各自在 GitHub 的 [xcode-27 ARM64 镜像](https://github.com/actions/runner-images/blob/main/images/macos/xcode-27-arm64-Readme.md)上核对源码提交，选择 Xcode 27.2（27B52），检查 iPhoneOS、iPhoneSimulator 和 macOS 27.2 SDK、Python 3.11 或更高版本及[原生依赖摘要](Native/Dependencies.lock)。[环境检查脚本](scripts/ci-check.sh)只为临时运行器信任指定提交的 `SFGiantBaker`。升级 SF Giant 时，须复核插件和二进制依赖，再同步[依赖锁](FuyaoKeyboard.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved)和脚本中的信任指纹。

共享测试通过后，[构建脚本](scripts/build.sh)分步骤检查设备版、模拟器版和 Mac 版。移动端同时核对主应用和键盘扩展对 iPhone、iPad 的支持。Mac 端拆包检查设置应用和输入法。某一步失败后，其余已选平台仍会继续检查，签名作业会跳过。Actions 在 `apple-checks-…` 中保留已有的 Swift xUnit 报告和 JSONL 核验记录 14 天，不上传无签名应用或安装包。需要外部模型、知识包或完整方案的可选测试在报告中标为跳过。

两个渠道共用 `apple-signing` 队列。签名作业重新检出源码，先检查所选平台的签名配置和原生依赖，再为整批目标预约一个构建号。证书导入临时钥匙串，作业退出时清理描述文件和钥匙串。Actions 保留已验签的 Xcode 归档 ZIP、Mac 双应用安装包（PKG）、提交号和 SHA-256 校验文件 14 天。工作流不安装应用、不创建发布、不提交 Apple 审核、不公证，也不更新正式发布基线。

## 受保护环境

启用签名前，分别为两个环境设置审核要求和允许的分支或标签。apple-release 只允许正式标签。审核时核对目标提交及对应工作流。在每个环境单独配置以下密钥。

| 密钥 | 用途 |
|---|---|
| APPLE_COUNTER_TOKEN | 仅授权本仓库 Variables 读写的细粒度令牌，只用于维护共享计数。 |
| APPLE_TEAM_ID | Apple 开发者团队标识。 |
| APPLE_CERTIFICATES_BASE64、APPLE_CERTIFICATES_PASSWORD | 用密码保护并经 Base64 编码的 PKCS#12 文件及其密码，文件包含当前渠道的签名身份和私钥。 |
| APPLE_IOS_IDENTITY、APPLE_MAC_IDENTITY | 所选平台的 Xcode 签名身份。Mac 使用 Developer ID Application。 |
| APPLE_INSTALLER_IDENTITY | 与 Mac 应用同团队的 Developer ID Installer 完整身份。签名用的 PKCS#12 需包含该身份及其私钥。 |
| IOS_PROFILE_BASE64、EXTENSION_PROFILE_BASE64 | 分别用于 iOS 主应用和键盘扩展的 Base64 描述文件。 |
| MAC_PROFILE_BASE64、IME_PROFILE_BASE64 | 分别用于 macOS 设置应用和输入法的 Base64 描述文件。 |

描述文件必须与团队、完整应用标识、App Group、钥匙串访问组和渠道匹配。正式版基础标识为 `ing.fuyaoskyrocket.keyboard`，Beta 为 `ing.fuyaoskyrocket.keyboard.beta`。其余三个目标分别追加 `.extension`、`.mac` 和 `.mac.inputmethod.Fuyao`。更换旧输入法标识后，两个渠道的 IME_PROFILE_BASE64 均须使用对应新标识的描述文件。开发描述文件需包含计划测试的设备。签名归档可能包含设备授权信息，应限制访问范围。

## 计数与恢复

仅在首次签名构建前，将仓库 Actions 变量 `APPLE_BUILD_COUNTER` 初始化为 `0 - 0`。已有历史计数时，使用核验过的 `number anchor batch` 三项值迁移。两个环境共用同一变量，只保留一个写入方。从本地签名切换到 CI 或从 CI 切回本地前，核对最近预约的构建号和正式发布基线。本地仓库不会自动与 GitHub 同步计数。

[ci-counter.sh](scripts/ci-counter.sh)调用[本地构建使用的分配脚本](scripts/reserve-build-number.py)，写入数字构建号、基线、批次、工作流运行 ID、提交 SHA 和渠道，签名前再回读核对。变量缺失、格式错误、并发修改或回读失败时停止签名。恢复前先核对最近有效记录，禁止重置计数复用旧号。重试最近一次预约时，只有运行 ID、渠道和提交都一致才沿用该编号。已有后续批次时，应发起新构建。
