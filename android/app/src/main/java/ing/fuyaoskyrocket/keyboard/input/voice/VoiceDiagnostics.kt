// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import android.content.Context
import android.os.Build
import android.os.Debug
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.utils.formatDateTime
import java.io.File
import java.util.Locale

internal data class Inventory(
    val cpu: Long, val original: Long, val tokens: Long, val vad: Long, val cache: Long, val temp: Long,
    val hasRuntime: Boolean, val download: Long, val issue: Problem?, val validCache: Boolean, val prepared: Boolean, val htp: Int?,
    val records: List<Performance>, val pss: Long, val java: Long, val native: Long
) {
    companion object {
        fun read(): Inventory {
            val files = VoiceRuntime.files
            val rt = Runtime.getRuntime()
            fun File.bytes() = walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val cache = files.root.listFiles().orEmpty().filter { it.name.startsWith("graph-") }.sumOf { it.bytes() }
            return Inventory(files.cpu.length(), files.qnn.length(), files.tokens.length(), files.vad.length(),
                cache, files.staging.bytes(), files.hasRuntime, files.downloadBytes(voicePrefs.device.getValue()),
                files.issue ?: if (files.failed) Problem.Htp else null,
                files.cache.current() != null, files.ready(voicePrefs.device.getValue()), files.htp,
                VoiceRuntime.history.records.value, Debug.getPss() * 1024, rt.totalMemory() - rt.freeMemory(),
                Debug.getNativeHeapAllocatedSize())
        }
    }
}

internal fun Number.mib() = String.format(Locale.ROOT, "%.2f MiB", toDouble() / 1048576)

internal fun Context.diagnosticRows(info: Inventory, state: EngineState): List<Pair<String, String>> = buildList {
    val no = getString(R.string.voice_unknown)
    val latest = info.records.lastOrNull { it.initialized != null }
    val execution = info.records.lastOrNull { it.executed != null }
    val modes = resources.getStringArray(R.array.voice_modes)
    add("SoC / ABI" to "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL} / ${Build.SUPPORTED_ABIS.first()}")
    add("Android" to Build.VERSION.RELEASE)
    add("HTP" to (info.htp?.let { "V$it" } ?: no))
    add("NPU" to (info.issue?.let { problemLabel(it) } ?: getString(
        if (info.records.any { it.executed == Device.Htp }) R.string.voice_available else R.string.voice_pending)))
    add("sherpa-onnx" to SHERPA)
    add("ONNX Runtime" to ORT)
    add("QAIRT SDK" to if (info.hasRuntime) QAIRT else no)
    add("QNN HTP" to (state.version.takeIf { state.backend == Device.Htp && it.isNotBlank() } ?: no))
    add(getString(R.string.voice_model) to MODEL)
    add(getString(R.string.voice_backend) to getString(voicePrefs.device.getValue().stringRes))
    add(getString(R.string.voice_actual) to (execution?.executed?.let { getString(it.stringRes) } ?: no))
    latest?.fallback?.let { add(getString(R.string.voice_fallback_reason) to problemLabel(it)) }
    if (info.hasRuntime && info.htp != null) {
        add(getString(R.string.voice_delivery) to if (info.original > 0) getString(R.string.voice_local_build)
            else getString(R.string.voice_chip_download, Build.SOC_MODEL))
        add(getString(if (info.original > 0) R.string.voice_cache else R.string.voice_npu_model) to
            getString(if (info.validCache) R.string.voice_available else R.string.voice_absent))
    }
    if (state.loaded != 0L) add(getString(R.string.voice_last_load) to
        formatDateTime(state.loaded, resources.configuration.locales[0]))
    state.released?.let { add(getString(R.string.voice_last_release) to modes[3 + it.ordinal]) }
    add("IME PSS" to info.pss.mib())
    add("IME Java Heap" to info.java.mib())
    add("IME Native Heap" to info.native.mib())
    add("NPU RAM" to no)
    info.records.lastOrNull { it.values.containsKey(Metric.SampleRate) }?.values?.let {
        val rate = it.getValue(Metric.SampleRate).toInt()
        add(getString(R.string.voice_capture_format) to "PCM16 / 1 ch / $rate Hz")
        if (it[Metric.Bands] != null) add("FFT 2048" to "$rate Hz")
    }
    add("ASR" to "16000 Hz")
}

internal fun Context.metricRows(records: List<Performance>, statistic: Int? = null): List<Pair<String, String>> {
    val names = resources.getStringArray(R.array.voice_metrics)
    return Metric.entries.mapNotNull { metric ->
        val data = stats(records.mapNotNull { it.values[metric] })
        if (data.isEmpty()) return@mapNotNull null
        val units = when (metric) {
            Metric.PssBefore, Metric.PssAfter, Metric.PssDelta, Metric.NativeHeap -> "MiB"
            Metric.SampleRate -> "Hz"
            Metric.Segments, Metric.Bands, Metric.Drops, Metric.Overflows, Metric.Rtf,
            Metric.AnalysisFps, Metric.DrawFps -> ""
            else -> "ms"
        }
        val label = (names[metric.ordinal] + " " + units).trim()
        fun format(value: Double): String {
            val v = if (units == "MiB") value / 1048576 else value
            return String.format(Locale.ROOT, "%.3f", v).trimEnd('0').trimEnd('.')
        }
        when (statistic) {
            null -> label to data.dropLast(1).joinToString(" / ", postfix = " / ${data.last().toInt()}", transform = ::format)
            4 -> names[metric.ordinal] to data.last().toInt().toString()
            else -> names[metric.ordinal] to "${format(data[statistic])} $units".trim()
        }
    }
}
