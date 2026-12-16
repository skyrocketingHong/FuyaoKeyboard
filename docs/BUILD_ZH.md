<p align="center">
  <a href="BUILD.md">English</a> | 简体中文
</p>

# 构建与发布指南

[返回 README](../README_ZH.md) | [使用指南](GUIDE_ZH.md) | [更新日志](../CHANGELOG_ZH.md)

本文档介绍从源码构建 FuyaoKeyboard、暂存高通 QNN 加速组件、运行测试以及发布带校验的 Release。

## 构建环境要求

- **Android SDK**：Compile SDK `37.2`、Target / Min SDK `37`（Android 17）、Build Tools `37.0.0`
- **原生工具链**：NDK `28.2.13676358`、CMake `3.31.6`
- **Gradle**：Gradle `9.9.3`（仓库自带 `./gradlew`）
- **Python**：Python 3.11 及以上（高通 QNN 组件暂存和发布草稿脚本需要）

预编译的 `librime` 和第三方静态库已随仓库提交在 `app/src/main/cpp/prebuilt/`，无需初始化 Git 子模块。

## FuyaoUI 与 ALWave

应用界面使用 `liquidglass`，频谱使用 `alwave`。两者共用 `ing.fuyaoskyrocket.ui` 坐标组。FuyaoUI 已包含 AppleLikeWavesKotlin 的固定源码，应用只负责录音、识别和频谱偏好。不要再同时编入独立的 `:alwave` 工程。构建公共库还需要 Android SDK 37.0。

将 FuyaoUI 27.0.0 与本仓库放在同一父目录。首次构建或修改公共库后，先生成本地 Maven 制品，再构建应用。如果已有这组制品，可跳过第一条命令，在应用构建时用 `-PfuyaoRepository=<仓库 URI>` 指定位置。

```sh
(cd ../FuyaoUI && ./gradlew :core:publishReleasePublicationToStagingRepository :ui:publishReleasePublicationToStagingRepository :liquidglass:publishReleasePublicationToStagingRepository :alwave:publishReleasePublicationToStagingRepository)
./gradlew :app:assembleFuyaoLiteRelease
```

## 构建变体与常用命令

应用包含 `identity` 和 `voiceDelivery` 两个产品维度，以及 `release`、`releaseUnsigned`、`debug`、`debugUnsigned` 四种构建类型：

| 变体名 | 应用标识与包名 | 语音交付方式 | 新检出默认状态 |
| --- | --- | --- | --- |
| `fuyaoLite` | 标准版（`ing.fuyaoskyrocket.keyboard`） | 精简包（内置 CPU；打包 QNN 运行时后按芯片下载 NPU 模型） | 可直接构建 |
| `fuyaoUniversal` | 标准版（`ing.fuyaoskyrocket.keyboard`） | 通用模型包（内置高通通用 `libmodel.so`） | 需先暂存 QNN 组件 |
| `miuiLite` | HyperOS 版（`com.baidu.input_mi`） | 精简包 | 可直接构建 |
| `miuiUniversal` | HyperOS 版（`com.baidu.input_mi`） | 通用模型包 | 需先暂存 QNN 组件 |

构建所有当前可用的 Release 包：

```sh
./gradlew :app:assembleFuyaoRelease :app:assembleMiuiRelease
```

单独构建某一个变体：

```sh
./gradlew :app:assembleFuyaoLiteRelease
./gradlew :app:assembleMiuiLiteRelease
```

产物输出在 `app/build/outputs/apk/<变体>/release/`。

> [!NOTE]
> HyperOS 版使用小米版百度输入法的包名 `com.baidu.input_mi`。如果测试设备已预装同包名输入法，请改用标准版（`fuyaoLite` / `fuyaoUniversal`）。

## 签名配置

将 [`signing.properties.example`](../signing.properties.example) 复制为 `signing.properties`（已被 Git 忽略）并填写密钥库路径、别名和密码。未配置 `signing.properties` 时，本地 Release 构建会自动回退到开发证书。真实签名配置和私钥仅保留在本机，不提交入库。

## 构建高通 NPU 加速包

新检出目录默认内置 CPU 语音运行时，无需专有组件即可构建精简包。如需启用高通 QNN HTP（NPU）加速或构建通用模型包，需先将校验过的 QAIRT 组件和通用模型暂存到被 Git 忽略的 `app/voice-pack/` 目录。

### 一键下载并暂存

在没有 `app/voice-pack/` 的干净检出目录中执行：

```sh
bash voice-native/fetch-qnn.sh
```

脚本会自动下载 QAIRT 和通用模型，按 [`voice-native/qnn.sha256`](../voice-native/qnn.sha256) 逐文件校验 SHA-256 后暂存到 `app/voice-pack/`，并清理临时下载文件。若 `app/voice-pack/` 已存在，脚本会直接停止。

### 手动暂存本地组件

如本地已准备好相关文件：

1. 按高通 AI Stack License 获取 [QAIRT 2.40.0.251030](https://k2-fsa.github.io/sherpa/onnx/qnn/download-qnn.html)，并将 `QNN_SDK_ROOT` 指向 SDK 版本目录。
2. 如需构建通用模型包，解压[官方通用 Android 模型](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models-qnn/sherpa-onnx-qnn-10-seconds-sense-voice-zh-en-ja-ko-yue-2024-07-17-int8-android-aarch64.tar.bz2)，并将 `SENSEVOICE_DIR` 指向解压目录。
3. 使用 Python 3.11 及以上版本暂存并构建：

```sh
# 仅构建带 QNN 运行时的精简包（无需下载通用模型）：
python3 voice-native/stage-qnn.py

# 同时构建精简包与通用模型包：
python3 voice-native/stage-qnn.py "$SENSEVOICE_DIR/libmodel.so"
./gradlew :app:assembleFuyaoRelease :app:assembleMiuiRelease
```

`stage-qnn.py` 会在生成 `app/voice-pack/` 前逐文件核对 [`voice-native/qnn.sha256`](../voice-native/qnn.sha256) 中的校验值。更换组件或恢复纯 CPU 构建时，先移走 `app/voice-pack/` 目录。不要单独分发高通 SDK。

### 复现编译语音 JNI 库

如需重新编译 `app/src/main/jniLibs/arm64-v8a/` 中的语音原生库：

1. 设置环境变量 `ANDROID_NDK`，并确保 `cmake` 和 `ninja` 在 `PATH` 中可用。
2. 如需保留现有自编译库，先备份 `app/src/main/jniLibs/arm64-v8a/` 中的两个语音 `.so` 文件。
3. 执行：

```sh
bash voice-native/rebuild.sh
```

脚本只替换 `app/src/main/jniLibs/arm64-v8a/` 内的两个语音库。

## 测试与核验

- **共享 JVM 单元测试**（对应 `fuyaoLiteRelease`）：

  ```sh
  ./gradlew :app:testFuyaoReleaseUnitTest
  ```

- **HyperOS 精简版 Release 构建核验**：

  ```sh
  ./gradlew :app:assembleMiuiLiteRelease
  ```

- **补丁与空白字符检查**：

  ```sh
  git diff --check
  ```

## 发布流程与 CI

只有推送 `vY.M.P` 格式的版本标签时才会触发 [`.github/workflows/ci.yml`](../.github/workflows/ci.yml)。普通提交、分支推送和 PR 不会触发 CI。

1. 在 [`CHANGELOG.md`](../CHANGELOG.md) 和 [`CHANGELOG_ZH.md`](../CHANGELOG_ZH.md) 中添加对应显示版本的二级标题（例如 `## 27.0`）。
2. 提交并推送源码修改。
3. 在同一提交上用原签名证书构建全部四个 Release 包（`fuyaoLite`、`fuyaoUniversal`、`miuiLite`、`miuiUniversal`），私钥始终保留在本机。
4. 设置 `ANDROID_HOME`，使用 Python 3.11 及以上版本和已登录的 GitHub CLI（`gh`）执行草稿脚本：

   ```sh
   python3 tools/release.py draft
   ```

   脚本会校验四个 APK、生成下载表和 `SHA256SUMS`、上传 GitHub Release 草稿并核对远端摘要。
5. 草稿核验通过后，在同一提交上推送脚本打印的标签（例如 `v27.0.0`）。

CI 会运行两套 JVM 测试、重建全部四种变体，再从草稿下载本机签名的 APK，复核证书、源码提交、包名、版本、组件和摘要后公开 Release。验证失败时草稿保持未发布状态，请核对标签、签名和附件后再重试，不要覆盖已发布的标签。
