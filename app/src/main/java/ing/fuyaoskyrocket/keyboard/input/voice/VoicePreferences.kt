// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import android.content.SharedPreferences
import androidx.core.content.edit
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*

internal enum class Device(override val stringRes: Int) : ManagedPreferenceEnum {
    Auto(R.string.voice_auto), Htp(R.string.voice_htp), Cpu(R.string.voice_cpu)
}

internal fun choose(request: Device, blocked: Boolean) = when (request) {
    Device.Auto -> if (blocked) Device.Cpu else Device.Htp
    else -> request
}

internal enum class Language(val code: String, override val stringRes: Int) : ManagedPreferenceEnum {
    Auto("auto", R.string.voice_auto), Mandarin("zh", R.string.voice_zh), Cantonese("yue", R.string.voice_yue),
    English("en", R.string.voice_en), Japanese("ja", R.string.voice_ja), Korean("ko", R.string.voice_ko)
}

internal enum class Retention(val seconds: Int, override val stringRes: Int) : ManagedPreferenceEnum {
    Immediate(0, R.string.voice_immediate), Short(30, R.string.voice_30),
    Standard(60, R.string.voice_60), Long(300, R.string.voice_300),
    Resident(-1, R.string.voice_keep), Custom(-2, R.string.voice_custom)
}

internal data class ModelChoice(val device: Device, val language: Language, val itn: Boolean)

internal class VoicePreferences(prefs: SharedPreferences) : ManagedPreferenceCategory(R.string.voice_input_title, prefs) {
    val language = enumList(R.string.voice_language, "voice_language", Language.Auto)
    val normalize = switch(R.string.voice_itn, "voice_itn", true)
    val live = switch(R.string.voice_live, "voice_live", false)
    fun setInsertMode(index: Int) = sharedPreferences.edit {
        putBoolean(live.key, index == 2)
        putBoolean(autoCommit.key, index == 1)
    }
    val autoCommit = switch(R.string.voice_auto_commit, "voice_auto_commit", false)
    val continuous = switch(R.string.voice_continuous, "voice_continuous", true)
    val detection = switch(R.string.voice_vad, "voice_vad", true)
    val silence = int(R.string.voice_pause, "voice_pause", 600, 200, 2000, "ms", 50) { detection.getValue() }
    val threshold = int(R.string.voice_threshold, "voice_threshold", 50, 10, 90, "%") { detection.getValue() }
    val device = enumList(R.string.voice_backend, "voice_backend", Device.Auto)
    val retention = enumList(R.string.voice_memory, "voice_memory", Retention.Standard)
    val timeout = int(R.string.voice_idle, "voice_idle", 60, 5, 3600, "s", 30) { retention.getValue() == Retention.Custom }
    val spectrum = switch(R.string.voice_spectrum, "wave_enabled", true)
    val automatic = switch(R.string.voice_auto_bands, "wave_auto", true)
    val bands = int(R.string.voice_bands, "wave_bands", 12, 6, 36) { !automatic.getValue() }
    val width = int(R.string.voice_width, "wave_width", 4, 1, 12, "dp")
    val gap = int(R.string.voice_gap, "wave_gap", 3, 0, 12, "dp")
    val height = int(R.string.voice_height, "wave_height", 56, 24, 96, "dp")
    val gain = int(R.string.voice_gain, "wave_gain", 100, 0, 400, "%", 5)
    val attack = int(R.string.voice_attack, "wave_attack", 100, 0, 300, "%", 5)
    val gate = int(R.string.voice_gate, "wave_gate", 100, 0, 300, "%", 5)

    fun resetSpectrum() = sharedPreferences.edit {
        managedPreferences.keys.filter { it.startsWith("wave_") }.forEach { remove(it) }
    }

    fun choice() = ModelChoice(device.getValue(), language.getValue(), normalize.getValue())
    fun idleSeconds() = retention.getValue().let { if (it == Retention.Custom) timeout.getValue().coerceIn(5, 3600) else it.seconds }
}

internal val voicePrefs get() = AppPrefs.getInstance().voice
