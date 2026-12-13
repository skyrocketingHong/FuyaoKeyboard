// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.text.TextRunShaper
import android.os.LocaleList
import android.provider.Settings
import android.widget.TextView
import androidx.annotation.MainThread
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import kotlin.math.roundToInt

/** The platform adjustment, an already weighted default and the vendor slider are alternatives. */
internal fun resolveKeyboardWeight(
    adjustment: Int, defaultWeight: Int, axisWeight: Int?, miuiScale: Int?
): Int = when {
    adjustment != Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED && adjustment != 0 ->
        400 + adjustment.coerceIn(-399, 600)
    axisWeight != null && axisWeight in 1..1000 && axisWeight != 400 -> axisWeight
    defaultWeight in 1..1000 && defaultWeight != 400 -> defaultWeight
    // Approximate a 0..100 slider around its neutral midpoint when no actual weight is exposed.
    miuiScale != null && miuiScale in 0..100 -> 400 + (miuiScale - 50) * 4
    else -> 400
}

internal enum class KeyboardWeight(private val increment: Int) {
    Regular(0), Medium(100), Title(150);

    fun resolve(normal: Int) = (normal + increment).coerceIn(1, 1000)
}

internal data class KeyboardSystemFont(
    val base: Typeface,
    val weight: Int,
    val adjustment: Int,
    val locales: LocaleList,
    val configuredLocales: LocaleList
)

// Probe a constant sample, never editor text. A fallback CJK font can carry a different
// wght axis than the nominal weight reported by the default Latin family.
private fun renderedWeight(base: Typeface, locales: LocaleList): Int? = runCatching {
    val paint = Paint().apply {
        typeface = base
        textLocales = locales
    }
    val glyphs = TextRunShaper.shapeTextRun("字A", 0, 2, 0, 2, 0f, 0f, false, paint)
    for (i in 0 until glyphs.glyphCount()) {
        val font = glyphs.getFont(i)
        val override = glyphs.getWeightOverride(i).takeIf { it in 1f..1000f }
        val axis = font.axes?.firstOrNull { it.tag == "wght" }?.styleValue
        val weight = (override ?: axis)?.roundToInt() ?: font.style.weight
        if (weight in 1..1000 && weight != 400) return@runCatching weight
    }
    null
}.getOrNull()

// Snapshot once per keyboard, not once per key. The service and preview independently
// compare their last rendered snapshot when their window becomes active again.
private var cachedFont: KeyboardSystemFont? = null

@MainThread
internal fun keyboardSystemFont(context: Context, refresh: Boolean = false): KeyboardSystemFont? {
    if (!AppPrefs.getInstance().keyboard.useSystemFont.getValue()) {
        cachedFont = null
        return null
    }
    val config = context.resources.configuration
    val adjustment = config.fontWeightAdjustment.takeUnless {
        it == Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED
    } ?: 0
    cachedFont?.let {
        if (!refresh && it.adjustment == adjustment && it.configuredLocales == config.locales) return it
    }
    val locales = runCatching { context.getSystemService(LocaleManager::class.java)?.systemLocales }
        .getOrNull()?.takeUnless { it.isEmpty } ?: config.locales.takeUnless { it.isEmpty } ?: LocaleList.getDefault()
    val base = Typeface.DEFAULT
    val scale = runCatching {
        Settings.System.getInt(context.contentResolver, "key_miui_font_weight_scale", -1)
    }.getOrNull()
    val weight = resolveKeyboardWeight(adjustment, base.weight, renderedWeight(base, locales), scale)
    return KeyboardSystemFont(base, weight, adjustment, locales, config.locales).also { cachedFont = it }
}

@MainThread
internal fun TextView.applyKeyboardFont(
    role: KeyboardWeight = KeyboardWeight.Regular,
    skinStyle: TextView.() -> Unit = {}
) {
    val system = keyboardSystemFont(context)
    if (system == null) {
        skinStyle()
        return
    }
    val weight = role.resolve(system.weight)
    val italic = typeface?.isItalic == true
    // Android 17 TextView.setTypeface adds the configuration adjustment to its paint,
    // while getTypeface returns the original. Compensate once and verify the actual paint.
    val requested = (weight - system.adjustment.coerceIn(-999, 999)).coerceIn(1, 1000)
    typeface = Typeface.create(system.base, requested, italic)
    if (paint.typeface?.weight != weight) {
        paint.typeface = Typeface.create(system.base, weight, italic)
    }
    // Paint applies an absolute axis override without TextView's second adjustment.
    // Static fonts keep the weight selected by Typeface.create.
    runCatching { paint.fontVariationOverride = "'wght' $weight" }
    textLocales = system.locales
    setFallbackLineSpacing(true)
    requestLayout()
    invalidate()
}
