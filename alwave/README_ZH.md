<p align="center"><a href="README_ZH.md">简体中文</a> | <a href="README.md">English</a></p>
<h1 align="center">AlwaveKotlin</h1>
<p align="center">面向 Android View 和 Jetpack Compose 的实时 PCM 胶囊频谱</p>

本库将 [apple-like-waves](https://github.com/kmgcc/apple-like-waves) 的 `22e4f2a7e8dcbed908ebd6878548072315a72fb1` 移植到 Kotlin。频谱分析与弹簧可直接在 JVM 上运行。库不申请麦克风权限，不创建音源，不联网，不依赖语音识别。

## 构建与接入

最低 Android API 24（使用聚合可见性回调）。编译环境为 SDK 37.2、AGP 9.5.3、Kotlin 2.4.21 和 Gradle 9.9.3。独立使用时复制本目录，配套 Gradle Wrapper 并设置 ANDROID_HOME。在父项目中执行以下命令。

```sh
./gradlew -p alwave testReleaseUnitTest assembleRelease publishReleasePublicationToLocalTestRepository
```

AAR 位于 `build/outputs/aar`。本地测试仓库 `build/maven` 还包含源码包、POM 和 Gradle 元数据。组件尚未公开发布。在 settings 中包含 `:alwave` 或将 Maven 仓库指向该本地目录，依赖二选一。

```kotlin
implementation(project(":alwave"))
// implementation("ing.fuyaoskyrocket:alwave:0.0.0-SNAPSHOT")
```

## Android View

```kotlin
val view = CapsuleSpectrumView(context).apply {
    bandCount = SpectrumAnalyzer.recommendedBandCount(336f)
    style = CapsuleStyle(width = 4f, spacing = 3f)
    color = Color.WHITE
    spring = CapsuleSpring(duration = .325, damping = .83)
    pauseSpring = CapsuleSpring(.60, 1.0)
}
view.update(FloatArray(12) { it / 12f })
```

为容器指定高度。用 `bandColor` 设置各频段的 ARGB 值，或给 `shader` 传入渐变和 `artworkShader(bitmap, sizePx, cx, cy)` 等着色器。只在封面或尺寸改变时生成模糊缩略图。

## Jetpack Compose

宿主启用 Compose 编译器并引入 Compose UI（验证使用 BOM 2026.12.00）。适配层的 Compose 依赖仅参与编译。高频数据通过稳定引用更新。

```kotlin
val sink = remember { arrayOfNulls<CapsuleSpectrumView>(1) }
CapsuleSpectrum(Modifier.fillMaxWidth().height(56.dp), bandCount = 12,
    bind = { sink[0] = it }, unbind = { sink[0] = null })
```

## PCM

每路单声道音频使用一个分析线程和分析器。传入宿主录音器读出的有符号 PCM16，或本地文件解码器、播放器回调提供的归一化浮点 PCM。两种输入均同步复制。多声道先混为单声道。每累计 16 至 20 ms 新采样推进一次分析，独立于屏幕刷新。下例将新建的输出数组交给界面。

```kotlin
val analyzer = SpectrumAnalyzer(bandCount = 12, sampleRate = 48000)
fun microphoneBlock(pcm: ShortArray, read: Int) {
    if (read <= 0) return
    analyzer.pushSamples(pcm, 0, read)
    val frame = analyzer.step(read.toDouble() / analyzer.sampleRate)
    view.post { view.update(frame) }
}
fun decodedBlock(pcm: FloatArray, offset: Int, length: Int) {
    analyzer.pushSamples(pcm, offset, length)
    val frame = analyzer.step(length.toDouble() / analyzer.sampleRate)
    view.post { view.update(frame) }
}
```

高负载时用 `step(seconds, out)` 复用数组，限制队列长度并保留最新帧。主线程复制前不可覆盖排队中的数组。在分析线程调节 `inputGain`、`reactivity` 和 `noiseGateScale`。退出时停止宿主音源并调用 `analyzer.reset()`。设置 `view.isPaused` 控制收缩和恢复，`animationEnabled = false` 保留直接反馈，`reset()` 立即清空。视图脱离窗口或收敛后停止帧回调。

## 算法与贡献

2048 点周期 Hann 窗 FFT 将直流和奈奎斯特频点打包。六段基线保留源码对跨界频点的加权。子频段按八度分配，补偿频谱密度，在对数坐标中用 smoothstep 标定。上游文档公式将当前帧计入参考包络，源码使用此前三帧，本库沿用源码。高度从柱宽插值至容器高度的 90%。解析弹簧采用 Web 版单帧 1/30 秒上限和最长 1/120 秒子步。Android 在极小区域内缩放，按 16 至 48 kHz 采样率限制奈奎斯特上限，低采样率时保留首段至 81 Hz。

参见[示例](examples/Example.kt)与 `src/test/resources` 中的六组 Swift 原始向量。贡献代码应保持最大绝对误差低于 1e-5，并维持独立模块边界。参阅 [MIT 许可](LICENSE)和[来源声明](THIRD_PARTY_NOTICES.md)。

本项目在开发过程中使用生成式 AI 协助编码。

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
