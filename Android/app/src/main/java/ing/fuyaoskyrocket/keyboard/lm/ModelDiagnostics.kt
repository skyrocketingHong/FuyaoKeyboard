// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.os.Build
import ing.fuyaoskyrocket.keyboard.BuildConfig
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable internal enum class TextBackend(val device: ModelDevice, val id: Int, val display: String) {
    Cpu(ModelDevice.Cpu, 0, "CPU"),
    Vulkan(ModelDevice.Gpu, 1, "GPU (Vulkan)"),
    Nnapi(ModelDevice.Npu, 2, "NNAPI"),
    Htp(ModelDevice.Npu, 3, "NPU (QNN HTP)")
}

internal fun ModelDevice.backends(int8: Boolean, strict: Boolean = false, specialized: Boolean = false,
                                  profile: DeviceProfile? = null): List<TextBackend> {
    if (this == ModelDevice.Auto) {
        if (strict) return emptyList()
        if (!int8) return listOf(TextBackend.Cpu)
        return (profile?.order.orEmpty().map { it.backend } + TextBackend.Cpu)
            .filterNot { specialized && it == TextBackend.Nnapi }.distinct()
    }
    return candidates(int8).filter { !strict || it == this }.flatMap {
        when (it) {
            ModelDevice.Gpu -> listOf(TextBackend.Vulkan)
            ModelDevice.Npu -> if (specialized) listOf(TextBackend.Htp) else listOf(TextBackend.Htp, TextBackend.Nnapi)
            ModelDevice.Cpu, ModelDevice.Auto -> listOf(TextBackend.Cpu)
        }
    }
}

internal data class Attempt(val backend: TextBackend, val code: String, val nanos: Long)

private val stageCode = Regex("[A-Z0-9_-]{1,64}")
internal fun diagnosticCode(value: String?): String = value?.takeIf(stageCode::matches) ?: "UNAVAILABLE"

internal fun milliseconds(ns: Long): String = String.format(Locale.ROOT, "%.2f ms", ns / 1e6)

internal enum class ModelEvent(val detailed: Boolean = false) {
    Learning, Training, Sync,
    Recording, Open, Ready, Failed, Runtime, Verify, Fallback, Benchmark, Selected, Next(true), Rank(true), Timeout
}

// Only typed events and status codes cross into this buffer. Do not pass raw
// exceptions, app/field identifiers, model locations, token IDs or typed text.
internal class ModelLogBuffer {
    private val rows = MutableStateFlow<List<String>>(emptyList())
    val lines = rows.asStateFlow()
    private val origin = System.nanoTime()

    @Synchronized fun add(enabled: Boolean, event: ModelEvent, device: TextBackend?, model: ModelDetails?,
                          code: String? = null, nanos: Long? = null) {
        if (!enabled) return
        val row = buildString {
            append('+').append((System.nanoTime() - origin) / 1_000_000).append("ms ")
            append(event.name)
            device?.let { append(' ').append(it.name) }
            model?.let { append(' ').append(it.layers).append('x').append(it.width).append(' ').append(it.format) }
            code?.let { append(' ').append(diagnosticCode(it)) }
            nanos?.let { append(' ').append(milliseconds(it)) }
        }
        rows.value = rows.value.takeLast(199) + row
    }

    @Synchronized fun clear() { rows.value = emptyList() }
}

internal enum class LogSource(val title: Int) {
    Model(R.string.lm_log), Learning(R.string.lm_log_learning), Training(R.string.lm_log_training),
    Sync(R.string.lm_log_sync);

    val buffer = ModelLogBuffer()
    val preference get() = with(AppPrefs.getInstance().internal) {
        when (this@LogSource) {
            Model -> modelLog
            Learning -> learningLog
            Training -> trainingLog
            Sync -> syncLog
        }
    }

    @Synchronized fun setRecording(enabled: Boolean) {
        if (preference.getValue() == enabled) return
        preference.setValue(enabled)
        buffer.add(true, ModelEvent.Recording, null, null, if (enabled) "ON" else "OFF")
    }

    @Synchronized fun record(event: ModelEvent, device: TextBackend?, model: ModelDetails?, code: String?, nanos: Long?) {
        if (!preference.getValue()) return
        if (event.detailed && !AppPrefs.getInstance().internal.verboseLog.getValue()) return
        buffer.add(true, event, device, model, code, nanos)
    }

    companion object {
        fun forEvent(event: ModelEvent) = when (event) {
            ModelEvent.Learning -> Learning
            ModelEvent.Training -> Training
            ModelEvent.Sync -> Sync
            else -> Model
        }
    }
}

internal object ModelLog {

    fun add(event: ModelEvent, device: TextBackend? = null, model: ModelDetails? = null,
            code: String? = null, nanos: Long? = null) {
        LogSource.forEvent(event).record(event, device, model, code, nanos)
    }

    fun timing(model: ModelDetails, result: Measurement.Timed) {
        val backend = result.execution.backend
        add(ModelEvent.Benchmark, backend, model, "READY", result.execution.readyNanos)
        add(ModelEvent.Benchmark, backend, model, "NEXT_P50", result.next.median)
        add(ModelEvent.Benchmark, backend, model, "NEXT_P95", result.next.p95)
        add(ModelEvent.Benchmark, backend, model, "RANK_P50", result.rank.median)
        add(ModelEvent.Benchmark, backend, model, "RANK_P95", result.rank.p95)
    }

    fun export(entries: List<String>): String {
        val chip = Build.SOC_MODEL.takeIf { it.matches(Regex("[A-Za-z0-9 _.-]{1,40}")) } ?: "unknown"
        return "FuyaoKeyboard ${BuildConfig.MARKETING_VERSION} (${BuildConfig.VERSION_NAME}) / SDK ${Build.VERSION.SDK_INT} / $chip\n" +
            entries.joinToString("\n")
    }
}
