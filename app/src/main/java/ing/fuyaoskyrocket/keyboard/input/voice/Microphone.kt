// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import ing.fuyaoskyrocket.alwave.core.SpectrumAnalyzer
import ing.fuyaoskyrocket.alwave.geometry.CapsuleStyle
import ing.fuyaoskyrocket.alwave.view.CapsuleSpectrumView
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import kotlinx.coroutines.*

internal fun Context.canRecord() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

internal fun CapsuleSpectrumView.configureWave(widthDp: Float) = with(voicePrefs) {
    bandCount = if (automatic.getValue()) SpectrumAnalyzer.recommendedBandCount(widthDp)
        else bands.getValue().coerceIn(6, 36)
    style = CapsuleStyle(this@with.width.getValue().coerceIn(1, 12).toFloat(), gap.getValue().coerceIn(0, 12).toFloat())
    animationEnabled = KeyboardMotion.shouldAnimate()
}

/** A single recording, never restarted. Cancel the owning job to discard, stop to drain. */
internal class Microphone(
    private val context: Context, private val view: CapsuleSpectrumView, private val trace: Trace
) {
    @Volatile private var stopping = false
    @Volatile private var engineReady = false
    @Volatile private var finished = false

    fun stop() {
        if (!stopping) trace.stopped = now()
        stopping = true
    }

    @SuppressLint("MissingPermission")
    private fun open(): AudioRecord {
        if (!context.canRecord()) fail(Problem.Audio)
        for (rate in intArrayOf(48000, 16000)) {
            val mask = AudioFormat.CHANNEL_IN_MONO
            val encoding = AudioFormat.ENCODING_PCM_16BIT
            val minimum = AudioRecord.getMinBufferSize(rate, mask, encoding)
            if (minimum <= 0) continue
            val record = runCatching {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, mask, encoding, maxOf(minimum * 2, rate / 2))
            }.getOrNull() ?: continue
            if (record.state == AudioRecord.STATE_INITIALIZED && record.channelCount == 1 &&
                record.audioFormat == encoding && record.sampleRate in setOf(48000, 16000)) return record
            record.release()
        }
        fail(Problem.Audio)
    }

    suspend fun run(choice: ModelChoice?, state: (Stage) -> Unit, display: (String, Boolean) -> Unit): String =
        coroutineScope {
            val preview = choice == null
            val analysis = AudioPipe(960, 2, true)
            val speech = if (preview) null else AudioPipe(960, 750, false)
            val sampleRate = CompletableDeferred<Int>()
            val capture = launch(Dispatchers.IO) {
                try {
                    capture(speech, analysis, sampleRate, state)
                } finally {
                    finished = true
                    analysis.queue.cancel()
                    speech?.queue?.close()
                    withContext(NonCancellable + Dispatchers.Main.immediate) {
                        view.update(FloatArray(0))
                        view.isPaused = true
                        view.onDrawFrame = null
                    }
                }
            }
            val visual = launch(Dispatchers.Default) {
                analyze(sampleRate.await(), analysis)
            }
            try {
                if (choice == null) {
                    capture.join()
                    return@coroutineScope ""
                }
                VoiceRuntime.load(choice, trace, false) { _, _ -> }
                val vad = voicePrefs.detection.getValue()
                val size = if (vad) VoiceRuntime.resetVad(trace) else 512
                check(size == 512 || size == 576)
                engineReady = true
                val rate = sampleRate.await()
                val utterance = Dictation(size, voicePrefs.silence.getValue().coerceIn(200, 2000),
                    voicePrefs.threshold.getValue().coerceIn(10, 90) / 100f, voicePrefs.continuous.getValue(),
                    if (vad) VoiceRuntime::probability else null, trace,
                    { VoiceRuntime.decode(it, choice, trace) }, display)
                val resampler = SpeechResampler(rate)
                val buffer = FloatArray(321)
                try {
                    val pipe = checkNotNull(speech)
                    for (block in pipe.queue) {
                        val count = resampler.process(block.samples, block.length, buffer)
                        pipe.recycle(block)
                        if (!utterance.accept(buffer, count)) {
                            stop()
                            break
                        }
                    }
                    capture.join()
                    state(Stage.Recognizing)
                    utterance.accept(buffer, resampler.flush(buffer))
                    val text = utterance.finish()
                    if (trace.stopped != 0L) trace.mark(Metric.Finish, trace.stopped)
                    text.ifBlank { fail(Problem.NoSpeech) }
                } finally {
                    buffer.fill(0f)
                    utterance.clear()
                }
            } finally {
                stop()
                withContext(NonCancellable) {
                    capture.cancelAndJoin()
                    visual.cancelAndJoin()
                    speech?.queue?.cancel()
                }
            }
        }

    private suspend fun capture(speech: AudioPipe?, analysis: AudioPipe,
                                rateSignal: CompletableDeferred<Int>, state: (Stage) -> Unit) {
        val manager = checkNotNull(context.getSystemService(AudioManager::class.java))
        if (manager.isMicrophoneMute) fail(Problem.Audio)
        val record = open()
        val rate = record.sampleRate
        val block = ShortArray(rate / 50)
        var end = 0L
        try {
            currentCoroutineContext().ensureActive()
            if (stopping) fail(Problem.NoSpeech)
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) fail(Problem.Audio)
            trace.mark(Metric.RecordReady)
            trace.put(Metric.SampleRate, rate)
            rateSignal.complete(rate)
            state(Stage.Listening)
            var device: Int? = null
            var nextCheck = 0L
            var lastRead = now()
            var used = 0
            while (!stopping) {
                currentCoroutineContext().ensureActive()
                if (now() >= nextCheck) {
                    if (!context.canRecord() || manager.isMicrophoneMute ||
                        record.activeRecordingConfiguration?.isClientSilenced == true ||
                        record.recordingState != AudioRecord.RECORDSTATE_RECORDING) fail(Problem.Audio)
                    val routed = record.routedDevice?.id
                    if (device != null && routed != device) fail(Problem.Audio)
                    device = routed
                    nextCheck = now() + 250_000_000
                }
                if (speech != null && !engineReady && elapsed(trace.start) > 12000) fail(Problem.Timeout)
                val read = record.read(block, used, block.size - used, AudioRecord.READ_NON_BLOCKING)
                if (read < 0 || elapsed(lastRead) > 2000) fail(Problem.Audio)
                if (read == 0) {
                    delay(3)
                    continue
                }
                lastRead = now()
                used += read
                if (used != block.size) continue
                end += used
                sendSpeech(speech, block, used, end, lastRead)
                if (speech == null || voicePrefs.spectrum.getValue()) analysis.send(block, used, end, lastRead)
                used = 0
            }
            // Include the last samples already captured by the audio server at the stop tap.
            val pending = record.read(block, used, block.size - used, AudioRecord.READ_NON_BLOCKING)
            if (pending > 0) used += pending
            if (used > 0) {
                end += used
                sendSpeech(speech, block, used, end, lastRead)
            }
        } finally {
            runCatching { record.stop() }
            record.release()
            block.fill(0)
            trace.put(Metric.Recording, end * 1000.0 / rate)
            trace.dropped = analysis.dropped
        }
    }

    private fun sendSpeech(pipe: AudioPipe?, pcm: ShortArray, length: Int, end: Long, stamp: Long) {
        if (pipe != null && !pipe.send(pcm, length, end, stamp)) {
            trace.overflow++
            fail(Problem.Overflow)
        }
    }

    private suspend fun analyze(rate: Int, pipe: AudioPipe) {
        var analyzer: SpectrumAnalyzer? = null
        var targets = FloatArray(0)
        var lastSample = 0L
        try {
            for (block in pipe.queue) {
                val bands = withContext(Dispatchers.Main.immediate) { view.bandCount }
                if (bands != targets.size) {
                    analyzer?.reset()
                    analyzer = SpectrumAnalyzer(bands, rate)
                    targets = FloatArray(bands)
                    trace.put(Metric.Bands, bands)
                }
                val dsp = checkNotNull(analyzer)
                val stamp = block.time
                val dt = (block.end - lastSample).toDouble() / rate
                if (block.end - lastSample > block.length) dsp.reset()
                lastSample = block.end
                dsp.pushSamples(block.samples, 0, block.length)
                pipe.recycle(block)
                dsp.inputGain = voicePrefs.gain.getValue() / 100.0
                dsp.reactivity = voicePrefs.attack.getValue() / 100.0
                dsp.noiseGateScale = voicePrefs.gate.getValue() / 100.0
                val begin = now()
                dsp.step(dt, targets)
                trace.analysisNs += now() - begin
                trace.fftNs += dsp.lastFftNanos
                trace.analysisCount++
                withContext(Dispatchers.Main.immediate) {
                    if (!finished && !stopping) {
                        if (view.onDrawFrame == null) view.onDrawFrame = { trace.draws++ }
                        view.isPaused = false
                        view.update(targets)
                    }
                    trace.latencyNs += now() - stamp
                }
            }
        } finally {
            analyzer?.reset()
            targets.fill(0f)
        }
    }
}
