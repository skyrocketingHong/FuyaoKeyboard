// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.fonts.FontFamily
import android.graphics.fonts.FontStyle
import android.graphics.fonts.SystemFonts
import android.os.LocaleList
import android.provider.Settings
import android.widget.TextView
import androidx.annotation.MainThread
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs

/** Logical weights. TextView and the device font manager apply accessibility and vendor adjustments. */
internal enum class KeyboardWeight(val system: Int, val skin: Int = system) {
    Regular(400), Medium(500), Title(550, 700)
}

internal data class KeyboardSystemFont(
    private val faces: Map<KeyboardWeight, Typeface>,
    val locales: LocaleList,
    val configuredLocales: LocaleList,
    val adjustment: Int,
    val nightMode: Int,
    val vendorScale: Int?,
    val fallback: Typeface?
) {
    operator fun get(role: KeyboardWeight) = faces.getValue(role)
}

internal fun isRobotoFace(name: String) = name.startsWith("Roboto-") || name.startsWith("RobotoStatic-") ||
    name.startsWith("Roboto[") || name == "Roboto.ttf"

// HyperOS may replace named sans-serif faces with the selected theme font. For skin
// typography use the platform's Roboto family, keeping Android's fallback for missing glyphs.
private val skinBase by lazy {
    runCatching {
        val fonts = SystemFonts.getAvailableFonts().filter { font ->
            val name = font.file?.name ?: return@filter false
            font.style.slant == FontStyle.FONT_SLANT_UPRIGHT && isRobotoFace(name)
        }
        val regular = fonts.firstOrNull { it.style.weight == 400 } ?: return@runCatching null
        val builder = FontFamily.Builder(regular)
        val family = builder.buildVariableFamily() ?: run {
            fonts.distinctBy { it.style.weight }.filter { it.style.weight != 400 }.forEach(builder::addFont)
            builder.build()
        }
        Typeface.CustomFallbackBuilder(family).setSystemFallback("sans-serif").build()
    }.getOrNull() ?: Typeface.SANS_SERIF
}

// The service and preview independently compare their last rendered snapshot on return.
private var cachedFont: KeyboardSystemFont? = null

@MainThread
internal fun keyboardSystemFont(context: Context, refresh: Boolean = false): KeyboardSystemFont? {
    if (!AppPrefs.getInstance().keyboard.useSystemFont.getValue()) {
        cachedFont = null
        return null
    }
    val config = context.resources.configuration
    val night = config.uiMode and Configuration.UI_MODE_NIGHT_MASK
    cachedFont?.let {
        if (!refresh && it.adjustment == config.fontWeightAdjustment &&
            it.nightMode == night && it.configuredLocales == config.locales && it.fallback === KeyboardFallback.face.value
        ) return it
    }
    val locales = runCatching { context.getSystemService(LocaleManager::class.java)?.systemLocales }
        .getOrNull()?.takeUnless { it.isEmpty } ?: config.locales.takeUnless { it.isEmpty } ?: LocaleList.getDefault()
    // A slider change invalidates the window. Its value is not an OpenType weight.
    val scale = runCatching {
        Settings.System.getInt(context.contentResolver, "key_miui_font_weight_scale", -1)
    }.getOrNull()
    val faces = KeyboardWeight.entries.associateWith { Typeface.create(Typeface.SANS_SERIF, it.system, false) }
    return KeyboardSystemFont(faces, locales, config.locales, config.fontWeightAdjustment, night, scale,
        KeyboardFallback.face.value)
        .also { cachedFont = it }
}

@MainThread
internal fun TextView.applyKeyboardFont(
    role: KeyboardWeight = KeyboardWeight.Regular,
    skinWeight: Int = role.skin
) {
    val system = keyboardSystemFont(context)
    typeface = system?.get(role) ?: Typeface.create(skinBase, skinWeight, false)
    if (system != null) {
        textLocales = system.locales
        setFallbackLineSpacing(true)
    }
    if (this is AutoScaleTextView) {
        fallback = system?.fallback
    } else if (system?.fallback != null) {
        filters = filters + android.text.InputFilter { source, start, end, _, _, _ ->
            paint.withFallback(source.subSequence(start, end), system.fallback)
        }
        if (text.isNotEmpty()) text = text
    }
}
