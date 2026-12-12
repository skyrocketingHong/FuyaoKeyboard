<p align="center"><a href="README_ZH.md">简体中文</a> | <a href="README.md">English</a></p>
<h1 align="center">AlwaveKotlin</h1>
<p align="center">Real-time PCM spectrum for Android View and Jetpack Compose</p>

Kotlin port of [apple-like-waves](https://github.com/kmgcc/apple-like-waves) at `22e4f2a7e8dcbed908ebd6878548072315a72fb1`. Pure Kotlin DSP and physics run on the JVM. The library has no microphone permission, audio source, network access or recognition dependency.

## Build and consume

Use Android API 24+ (aggregated visibility), SDK 37.2, AGP 9.5.3, Kotlin 2.4.21 and Gradle 9.9.3. For a standalone checkout copy this directory, supply a Gradle wrapper and set ANDROID_HOME. From the parent project run

```sh
./gradlew -p alwave testReleaseUnitTest assembleRelease publishReleasePublicationToLocalTestRepository
```

The AAR is under `build/outputs/aar`. The local test repository under `build/maven` includes sources, POM and Gradle metadata. No public release exists. Include `:alwave` in settings or point Maven at that local directory, then choose one dependency.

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

Supply a measured height. Set `bandColor` for per-band ARGB or `shader` for a gradient or `artworkShader(bitmap, sizePx, cx, cy)`. Build the blurred thumbnail once per cover or size change.

## Jetpack Compose

Enable the Compose compiler and add Compose UI in the host (tested with BOM 2026.12.00). The adapter is compile-only. Use a stable sink for frequent updates.

```kotlin
val sink = remember { arrayOfNulls<CapsuleSpectrumView>(1) }
CapsuleSpectrum(Modifier.fillMaxWidth().height(56.dp), bandCount = 12,
    bind = { sink[0] = it }, unbind = { sink[0] = null })
```

## PCM

Use one worker and analyzer per mono stream. Pass signed PCM16 chunks from the host recorder or normalized float chunks from a file decoder or player tap. Both paths copy synchronously. Downmix first. Step once per 16–20 ms of new samples, independent of display refresh. The allocating example transfers ownership to the UI.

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

Use `step(seconds, out)` with reusable buffers and a bounded latest-frame handoff under load. Never mutate a queued buffer before the main thread copies it. Change `inputGain`, `reactivity` and `noiseGateScale` on the analysis thread. Stop the host producer on lifecycle exit and call `analyzer.reset()`. Set `view.isPaused` to collapse or resume, `animationEnabled = false` for direct feedback and `reset()` for immediate clearing. Detached and settled views stop scheduling frames.

## Algorithm and contributions

The 2048-point periodic Hann FFT packs DC and Nyquist together. The six reference bands preserve the source transition-bin weighting. Sub-bands use octave allocation, density compensation and log-space smoothstep calibration. Unlike the document formula, the reference envelope uses three **previous** frames. Height interpolates from width to 90% of container height. The analytical follower uses the Web 1/30 s cap and 1/120 s substeps. Android fits tiny bounds and limits bands to Nyquist at 16–48 kHz, retaining the first band through 81 Hz on low-rate input.

See [example](examples/Example.kt) and the six original Swift fixtures in `src/test/resources`. Contributions should preserve maximum absolute error below 1e-5 and the independent module boundary. [MIT](LICENSE) · [Attribution](THIRD_PARTY_NOTICES.md)

This project was developed with assistance from generative AI.

[![Vibe PR](https://raw.githubusercontent.com/fenxer/llm-things/main/stickers/vibe-pr.svg)](https://github.com/fenxer/llm-things/blob/main/stickers/vibe-pr.svg)
