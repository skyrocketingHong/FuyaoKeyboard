// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.profiles

import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.nativeime.METHODS

internal val nativeMethods get() = METHODS.keys

internal fun nativeLanguage(method: String) = when (method) {
    "pinyin", "flypy", "t9" -> "zh-Hans"
    "jyutping" -> "yue"
    "romaji" -> "ja"
    "english" -> "en"
    else -> "und"
}

@StringRes
internal fun methodLabel(method: String) = when (method) {
    "pinyin" -> R.string.profiles_pinyin
    "flypy" -> R.string.profiles_flypy
    "t9" -> R.string.profiles_t9
    "jyutping" -> R.string.profiles_jyutping
    "romaji" -> R.string.profiles_romaji
    "english" -> R.string.profiles_english
    else -> R.string.rime_title
}
