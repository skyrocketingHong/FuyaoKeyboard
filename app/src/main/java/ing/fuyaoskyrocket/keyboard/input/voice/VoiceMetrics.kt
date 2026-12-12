// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import java.io.File
import kotlin.math.ceil
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal fun now() = System.nanoTime()
internal fun elapsed(start: Long) = (now() - start) / 1e6
internal enum class Startup { Compile, Cold, Hot }
internal enum class Action { Dictate, Prepare, Download, Rebuild, Probe, Load, Test, Microphone, ClearCache, Delete, Release, ClearHistory }
internal enum class Stage { Checking, Downloading, Compiling, Loading, Listening, Recognizing, Ready, Confirm, Unpacking }
internal enum class Release { Idle, Manual, Trim, Switch, Destroy, Fault }
internal enum class Metric {
    Check, Compile, Init, Vad, RecordReady, EngineReady,
    Recording, Speech, Sent, Segments, FirstPartial, FirstInference, LastInference, Inference, Finish, Commit, Total,
    Rtf, Padding, Overlap, SampleRate, Bands, Fft, Analysis, AnalysisFps, DrawFps, Drops, Overflows, Latency,
    PssBefore, PssAfter, PssDelta, NativeHeap
}

/** Closed numeric schema. Never serialize audio, transcripts, paths, editor IDs or exception messages. */
@Serializable
internal data class Performance(
    val action: Action,
    val requested: Device,
    val model: String = MODEL,
    var startup: Startup? = null,
    var initialized: Device? = null,
    var executed: Device? = null,
    var fallback: Problem? = null,
    var failure: Problem? = null,
    val values: MutableMap<Metric, Double> = mutableMapOf()
)

internal fun stats(values: List<Double>): List<Double> {
    if (values.isEmpty()) return emptyList()
    val sorted = values.sorted()
    val n = sorted.size
    return listOf(values.last(), values.average(), (sorted[(n-1)/2] + sorted[n/2]) / 2,
        sorted[ceil(n * .95).toInt()-1], n.toDouble())
}

internal class Trace(val action: Action, choice: ModelChoice, val start: Long) {
    val record = Performance(action, choice.device)
    private val values = record.values
    @Volatile var stopped = 0L
    @Volatile var draws = 0
    @Volatile var dropped = 0
    @Volatile var overflow = 0
    var analysisCount = 0
    var fftNs = 0L
    var analysisNs = 0L
    var latencyNs = 0L

    @Synchronized fun put(key: Metric, value: Number) { values[key] = value.toDouble() }
    @Synchronized fun mark(key: Metric, since: Long = start) { values[key] = elapsed(since) }
    @Synchronized fun first(key: Metric) { if (!values.containsKey(key)) mark(key) }
    @Synchronized fun add(key: Metric, amount: Double) { values[key] = (values[key] ?: 0.0) + amount }
    @Synchronized fun inference(device: Device, samples: Int, ms: Double) {
        record.executed = device
        values.putIfAbsent(Metric.FirstInference, ms)
        put(Metric.LastInference, ms)
        add(Metric.Inference, ms)
        add(Metric.Sent, samples / 16.0)
        if (device == Device.Htp) add(Metric.Padding, (160000 - samples) / 16.0)
        put(Metric.Rtf, values.getValue(Metric.Inference) / values.getValue(Metric.Sent))
    }

    fun finish(): Performance {
        mark(Metric.Total)
        val seconds = (values[Metric.Recording] ?: 0.0) / 1000
        if (seconds > 0) {
            val speech = values[Metric.Speech] ?: 0.0
            if (speech > 0) values[Metric.Inference]?.let { put(Metric.Rtf, it / speech) }
            put(Metric.Overflows, overflow)
            if (analysisCount > 0) {
                put(Metric.Fft, fftNs / 1e6 / analysisCount)
                put(Metric.Analysis, analysisNs / 1e6 / analysisCount)
                put(Metric.Latency, latencyNs / 1e6 / analysisCount)
                put(Metric.AnalysisFps, analysisCount / seconds)
                put(Metric.DrawFps, draws / seconds)
                put(Metric.Drops, dropped)
            }
        }
        return record
    }
}

internal class VoiceHistory(private val root: File) {
    private val file = File(root, "performance.json")
    val records = MutableStateFlow(runCatching {
        Json.decodeFromString<List<Performance>>(file.readText()).takeLast(20)
    }.getOrDefault(emptyList()))

    fun update(trace: Trace, since: Long, delivered: Long) {
        val index = records.value.indexOfFirst { it === trace.record }
        if (index < 0) return
        val measured = trace.record.values.toMutableMap()
        measured[Metric.Commit] = (delivered - since) / 1e6
        measured[Metric.Total] = (delivered - trace.start) / 1e6
        records.value = records.value.toMutableList().apply {
            this[index] = trace.record.copy(values = measured)
        }
        File(root, "performance.part").apply { writeText(Json.encodeToString(records.value)) }.publish(file)
    }

    fun save(report: Performance?) {
        val next = if (report == null) emptyList() else (records.value + report).takeLast(20)
        records.value = next
        File(root, "performance.part").apply { writeText(Json.encodeToString(next)) }.publish(file)
    }
}

internal fun android.content.Context.problemLabel(problem: Problem) =
    resources.getStringArray(ing.fuyaoskyrocket.keyboard.R.array.voice_problems)[problem.ordinal]

internal fun android.content.Context.fallbackLabel(problem: Problem) =
    getString(ing.fuyaoskyrocket.keyboard.R.string.voice_fallback, problemLabel(problem))
