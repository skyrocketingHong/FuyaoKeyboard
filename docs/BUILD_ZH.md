<p align="center">
  <a href="BUILD.md">English</a> | 简体中文
</p>

# 构建与发布指南

[返回 README](../README_ZH.md) | [使用指南](GUIDE_ZH.md) | [更新日志](../CHANGELOG_ZH.md)

本文档介绍从源码构建 FuyaoKeyboard、暂存高通 QNN 加速组件、运行测试以及发布带校验的 Release。

从仓库根目录运行 `cd android`。下文的命令和项目路径均以这个 Gradle 工程目录为准。使用 Android Studio 时打开 `android/`。已有工作区升级后，将本地的 `local.properties`、`signing.properties`、`.build-counter` 和已暂存的 `app/voice-pack/` 一并移到新工程的对应位置，保留构建计数及签名配置。

## 构建环境要求

- **Android SDK**：Compile SDK `37.2`、Target / Min SDK `37`（Android 17）、Build Tools `37.0.0`
- **原生工具链**：NDK `28.2.13676358`、CMake `3.31.6`
- **Gradle**：Gradle `9.9.3`（仓库自带 `./gradlew`）
- **Python**：Python 3.11 及以上（高通 QNN 组件暂存和发布草稿脚本需要）

预编译的 `librime` 和第三方静态库已随仓库提交在 `app/src/main/cpp/prebuilt/`，无需初始化 Git 子模块。

文本推理库复用 APK 内的 ONNX Runtime。CMake 使用上述 NDK 的 `shader-tools` 中的 `glslc` 编译 [Vulkan 计算着色器](../android/app/src/main/cpp/text/projection.comp)。构建时若找不到编译器，请核对 NDK 版本和完整性。文本模型在隔离进程中加载。独立的非导出驱动进程只接收有尺寸上限的矩阵运算，使用 Vulkan、QNN HTP 或 NNAPI，不需要安装语音模型。Android 15 起 NNAPI 已弃用，设备可能不再提供专用驱动。构建成功只能确认库已编译，设备支持情况需在“输入模型”中验证。

## 共享转换规则

Android 和 Apple 都通过随应用编译的 Lua 规则生成候选。修改同级 FuyaoRime 仓库的 `overlay/lua/fuyao_conversion.lua` 和 `tests/conversion_cases.tsv` 后，从 Keyboard 根目录运行 `python3 shared/sync-conversion.py ../FuyaoRime` 同步脚本和样例。追加 `--check` 可只核对差异。提交生成的 `shared/ConversionRules.inc` 和 `shared/ConversionCases.tsv`，独立构建不需要检出 FuyaoRime。

## FuyaoUI 与 ALWave

应用界面使用 `liquidglass`，频谱使用 `alwave`。两者共用 `ing.fuyaoskyrocket.ui` 坐标组。FuyaoUI 已包含 AppleLikeWavesKotlin 的固定源码，应用只负责录音、识别和频谱偏好。不要再同时编入独立的 `:alwave` 工程。构建公共库还需要 Android SDK 37.0。

将 FuyaoUI 27.2.1 与本仓库放在同一父目录，按 [Android 工作流](../.github/workflows/ci.yml) 中检出 FuyaoUI 步骤的 `ref` 切换到对应提交。首次构建或修改公共库后，先生成本地 Maven 制品。已有制品时可跳过发布步骤，自定义仓库位置可用 `-PfuyaoRepository=<仓库 URI>` 指定。

```sh
(cd ../../FuyaoUI && ./gradlew :core:publishReleasePublicationToStagingRepository :ui:publishReleasePublicationToStagingRepository :liquidglass:publishReleasePublicationToStagingRepository :alwave:publishReleasePublicationToStagingRepository)
./gradlew :app:assembleFuyaoLiteDebug :app:assembleFuyaoLiteRelease
```

## 构建变体与常用命令

本地打包 Beta（Gradle 的 debug 变体）时，在同一次 Gradle 调用中构建对应变体的签名 Beta 和 Release，分别核验签名。测试打包不升产品版本、不发布。推送到 `main`、`beta`、`beta/**` 或推送 `vY.M.P-beta…` 标签时，GitHub Actions 仅打包可调试的签名 Beta，产物保存在 Actions，不创建 Release。只有正式版本标签 `vY.M.P` 进入发布流程。 保留 `identity` 和 `voiceDelivery` 两个维度。下表列出正式包名。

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

同批构建标准版与 HyperOS 精简版的两个测试渠道

```sh
./gradlew :app:assembleFuyaoLiteDebug :app:assembleFuyaoLiteRelease \
  :app:assembleMiuiLiteDebug :app:assembleMiuiLiteRelease
```

在 `app/build/outputs/apk/<变体>/debug/` 和 `release/` 下分别核对 Beta 和 Release 的 `output-metadata.json`。

> [!NOTE]
> HyperOS 版使用小米版百度输入法的包名 `com.baidu.input_mi`。如果测试设备已预装同包名输入法，请改用标准版（`fuyaoLite` / `fuyaoUniversal`）。

## 签名配置

将 [`signing.properties.example`](../android/signing.properties.example) 复制为 `signing.properties`（已被 Git 忽略）并填写密钥库路径、别名和密码。未配置 `signing.properties` 时，本地 Release 构建会自动回退到开发证书。真实签名配置和私钥仅保留在本机，不提交入库。

## 构建高通 NPU 加速包

带高通组件的 arm64 精简包和通用包都需要 `libQnnHtpPrepare.so` 在设备上编译键盘投影。只有通用包携带语音用的 `libmodel.so`。构建头文件按 [SHA-256 清单](../android/voice-native/qnn-headers.sha256) 核对，不打入 APK。已有旧版暂存目录时，设置下文的 `QNN_SDK_ROOT` 后运行 `python3 voice-native/stage-qnn.py --text-only`，会校验现有运行库并补齐缺失的编译组件。若校验失败，保留原目录并检查 SDK 版本。没有暂存组件的精简包仍可使用 Vulkan、NNAPI 和 CPU。

新检出目录默认内置 CPU 语音运行时，无需专有组件即可构建精简包。如需启用高通 QNN HTP（NPU）加速或构建通用模型包，需先将校验过的 QAIRT 组件和通用模型暂存到被 Git 忽略的 `app/voice-pack/` 目录。

### 一键下载并暂存

在没有 `app/voice-pack/` 的干净检出目录中执行：

```sh
bash voice-native/fetch-qnn.sh
```

脚本会自动下载 QAIRT 和通用模型，按 [`voice-native/qnn.sha256`](../android/voice-native/qnn.sha256) 逐文件校验 SHA-256 后暂存到 `app/voice-pack/`，并清理临时下载文件。若 `app/voice-pack/` 已存在，脚本会直接停止。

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

`stage-qnn.py` 会在生成 `app/voice-pack/` 前逐文件核对 [`voice-native/qnn.sha256`](../android/voice-native/qnn.sha256) 中的校验值。更换组件或恢复纯 CPU 构建时，先移走 `app/voice-pack/` 目录。不要单独分发高通 SDK。

### 语音原生库

`voice-native/rebuild.sh` 按固定摘要验证 sherpa-onnx 和 ONNX Runtime。使用 NDK 28.2.13676358、CMake 和 Ninja。通过 `ANDROID_NDK` 设置 NDK 目录。默认重建四种 ABI 的 JNI 桥和 ONNX 运行库，覆盖 `app/src/main/jniLibs/<ABI>/` 下的对应文件。可在命令后指定架构，例如 `bash voice-native/rebuild.sh x86_64`。只有 arm64 构建需要 `QNN_SDK_ROOT`。其他架构只使用 CPU 识别。

## 测试与核验

- **共享 JVM 单元测试**（对应 `fuyaoLiteRelease`）：

  ```sh
  ./gradlew :app:testFuyaoReleaseUnitTest
  ```

三模型包的词元查表和结果归约由隔离进程完成。Vulkan 把全部层编码为一次队列提交。HTP 在设备端编译四种长度的完整 Transformer 图，静态 INT8 全连接层使用逐通道权重、校准激活和 INT32 偏置。分支共享前文，通过因果掩码隔离。以下主机测试无需模型和 Android 设备，需设置 JAVA_HOME。在 Linux 上把 darwin 换成 linux。通过时打印 96 组分支检查结果。

```sh
(
  set -e
  work=$(mktemp -d)
  trap 'rm -f "$work/decoder-test"; rmdir "$work"' EXIT
  clang++ -std=c++17 -O1 -fsanitize=address,undefined -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/darwin" -Iapp/src/main/cpp/text app/src/test/cpp/decoder_test.cpp -o "$work/decoder-test"
  "$work/decoder-test"
)
```

要对照原生拼音和 Rime 的候选，请按[原生拼音与 Rime 主机回放](../android/tools/REPLAY_ZH.md)准备可信的 FuyaoRime 完整 ZIP 及其 SHA-256。原生组直接用 Android 词表读取器构建索引，无需预装词库。可分别添加关闭万象、开启万象的 Rime 对照组和本地模型重排组。

从 FuyaoKeyboardLM 根目录使用下列主机命令比较原始词元和实际候选。输入仅限独立合成 JSONL，每行包含场景 kind、前文 context、单个目标字符 target 和空字符串 pinyin。必须使用新的报告路径。标点首选与只提供标点分别统计。主机时间含 JVM 与 Python 的通信开销。

```sh
python ../Keyboard/android/tools/host_replay.py --compile --boundary --fuyao data/panel.jsonl --dictionary data/rime/source --model artifacts/export/keyboard.zip --output artifacts/boundary.json
```

- **HyperOS 精简版 Release 构建核验**：

  ```sh
  ./gradlew :app:assembleMiuiLiteRelease
  ```

- **补丁与空白字符检查**：

  ```sh
  git diff --check
  ```

## 打包与 GitHub Release

完整产品版本取自 [`Versions.kt`](../android/build-logic/convention/src/main/kotlin/Versions.kt)。常规版本展示时从右向左省略零段，例如 `27.0.0` 显示为 `27`。开发期间保留产品版本。每次构建由共享 APK 插件按 [上次正式构建基线](../android/build-baseline.properties) 和本地 `.build-counter` 预留一次编号，所有身份、机型与架构共用这次预留。保留累计计数。首次迁移基线来自已有安装包。后续仅在确认发布后将基线更新为正式版本、正式构建号、本次累计计数与正式版本码。

Beta 在列车标识与序号之间加 `9`，包名后缀为 `.beta`，应用名为 `Fuyao Keyboard Beta`。产品版本未变时，本地正式构建使用下一序号。正式字母按目标 M 从 0 对应 A 起算，Z 后为 AA。补丁版纠正历史字母时保留序号，功能版从本轮开发批次数起算。过渡批 Beta 使用上次正式回执的字母。版本码末五位为左侧补零的构建号数字段，Beta 保留标记。以正式版 `1A123` 后的第三次开发为例，Beta 为 `1A9125`，发补丁时为 `1A125`，发功能版时为 `1B3`。按包名分别核验版本码，勿按是否含数字 9 判断渠道。Beta 与原 Debug 的包名不同，不能直接覆盖或共享应用数据。

在仓库根目录运行 `python3 ../FuyaoUI/tools/android_ci.py baseline FuyaoKeyboard . --tag vY.M.P`，将标签替换为目标版本。命令使用已登录的 GitHub CLI 核对上次正式 Release 的源码、附件和摘要。基线不符时停止发布。确认新版本发布后，将标签参数换成 `--write`，检查并提交四项基线变更，保留本地累计计数。

核对两个渠道的 APK 签名和各自的历史版本码。Beta 保留 Android 和原生调试、BETA 角标和异常报告，正式版关闭调试且不含诊断库。

[Android 工作流](../.github/workflows/ci.yml) 将 `android/` 传给 FuyaoUI 的 `tools/android_ci.py`，用于构建、签名和校验 APK。标签校验和草稿发布由 [`tools/release.py`](../android/tools/release.py) 负责。

签名配置见 FuyaoUI 的 `docs/Integration_ZH.md`。正式标签工作流对同一提交的两种身份、两种模型、两个渠道及五种架构组合共 40 个 APK 分别签名。发布脚本核对版本、时间、提交、包名、证书、原生组件和 SHA256SUMS。已有草稿时只复核原草稿，缺少草稿时用已验签产物创建草稿。公开前再次下载并核对附件摘要与标签目标。手动运行仅保留构建产物。
