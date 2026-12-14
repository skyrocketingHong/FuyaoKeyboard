// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import ing.fuyaoskyrocket.alwave.geometry.CapsuleStyle
import ing.fuyaoskyrocket.alwave.view.CapsuleSpectrumView
import ing.fuyaoskyrocket.alwave.view.VoiceGlow
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion

/** The fixed preview and IME use one immutable set of geometry and analyzer parameters. */
internal data class SpectrumStyle(
    val enabled: Boolean, val automatic: Boolean, val bands: Int, val width: Int, val gap: Int,
    val height: Int, val gain: Int, val attack: Int, val gate: Int, val color: Boolean, val thin: Boolean
) {
    val capsules get() = CapsuleStyle(if (thin) .5f else width.toFloat(), gap.toFloat())
    fun count(widthDp: Float) = if (automatic) (widthDp / 18f).toInt().coerceIn(6, 36) else bands

    fun applyTo(view: CapsuleSpectrumView, theme: Theme) {
        view.color = theme.keyTextColor
        if (!color) view.voiceGlow = null
        else if (view.voiceGlow?.dark != theme.isDark) view.voiceGlow = VoiceGlow(theme.isDark)
        view.style = capsules
        view.animationEnabled = KeyboardMotion.shouldAnimate()
        view.bandCount = count(view.width / view.resources.displayMetrics.density)
    }
}

internal fun VoicePreferences.Wave.waveStyle(draft: Pair<ManagedPreference.PInt, Int>? = null): SpectrumStyle {
    fun read(field: ManagedPreference.PInt, min: Int, max: Int) =
        (if (draft != null && draft.first === field) draft.second else field.getValue()).coerceIn(min, max)
    return SpectrumStyle(spectrum.getValue(), automatic.getValue(), read(bands, 6, 36), read(width, 1, 12),
        read(gap, 0, 12), if (inline) read(height, 8, 64) else read(height, 24, 96),
        read(gain, 0, 400), read(attack, 0, 300), read(gate, 0, 300), color.getValue(), thin.getValue())
}
