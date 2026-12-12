// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import android.app.LocaleManager
import android.content.Context
import android.graphics.Typeface
import android.os.LocaleList
import android.widget.TextView
import androidx.annotation.MainThread
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs

// The app UI language may differ from the user's preferred glyph order. Avoid an IPC
// for each individual key when a keyboard or a row of candidates is constructed.
private var cachedLocales: Pair<LocaleList, LocaleList>? = null

@MainThread
internal fun keyboardSystemLocales(context: Context): LocaleList {
    val configured = context.resources.configuration.locales
    cachedLocales?.let { (previous, system) -> if (previous == configured) return system }
    val system = try {
        context.getSystemService(LocaleManager::class.java)?.systemLocales
    } catch (_: RuntimeException) {
        null
    }
    val preferred = system?.takeUnless { it.isEmpty } ?: configured.takeUnless { it.isEmpty }
        ?: LocaleList.getDefault()
    cachedLocales = configured to preferred
    return preferred
}

@MainThread
internal fun TextView.applyKeyboardFont(skinStyle: TextView.() -> Unit = {}) {
    if (!AppPrefs.getInstance().keyboard.useSystemFont.getValue()) {
        skinStyle()
        return
    }
    // TextView applies Configuration.fontWeightAdjustment to the default family and
    // retains the device's fallback chain. Avoid adding our own synthetic weight.
    setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
    textLocales = keyboardSystemLocales(context)
    setFallbackLineSpacing(true)
}
