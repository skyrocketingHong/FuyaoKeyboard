// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.profiles

import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.lm.wordLanguage
import ing.fuyaoskyrocket.keyboard.lm.wordDictionary
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.nativeime.METHODS
import java.util.IllformedLocaleException
import java.util.Locale

// T9 is the digit decoder for the Mandarin keypad, never an additional language or template.
internal val nativeMethods = METHODS.keys.filterNot { it == "t9" }

internal fun nativeLanguage(method: String) = when (method) {
    "pinyin", "flypy", "t9" -> "zh-Hans-CN"
    "jyutping" -> "yue-Hant-HK"
    "romaji" -> "ja-JP"
    "english" -> "en-US"
    else -> "und"
}

@StringRes
internal fun methodLabel(method: String) = when (method) {
    "pinyin" -> R.string.profiles_pinyin
    "flypy" -> R.string.profiles_flypy
    "jyutping" -> R.string.profiles_jyutping
    "romaji" -> R.string.profiles_romaji
    "english" -> R.string.profiles_english
    else -> R.string.profiles_other
}

/** Canonicalize UI bindings only. Model, backup and personal-dictionary identifiers stay stable. */
internal fun inputLanguageTag(value: String): String? {
    val tag = value.trim().replace('_', '-')
    if (tag.length !in 2..63) return null
    val normalized = when (tag.lowercase(Locale.ROOT)) {
        "zh", "zh-cn", "zh-hans", "zh-cn-hans", "zhcnhans", "zhhanscn" -> "zh-Hans-CN"
        "zh-hant", "zh-tw", "zh-tw-hant" -> "zh-Hant-TW"
        "zh-hk", "zh-hk-hant" -> "zh-Hant-HK"
        "zh-mo" -> "zh-Hant-MO"
        "zh-sg" -> "zh-Hans-SG"
        "yue", "yue-hk", "yue-hant" -> "yue-Hant-HK"
        "yue-cn", "yue-hans" -> "yue-Hans-CN"
        "ja" -> "ja-JP"
        "en" -> "en-US"
        "und" -> return "und"
        else -> tag
    }
    return try {
        val locale = Locale.Builder().setLanguageTag(normalized).build()
        locale.toLanguageTag().takeIf {
            locale.language.length in 2..3 && locale.extensionKeys.isEmpty()
        }
    } catch (_: IllformedLocaleException) {
        null
    }
}

internal fun KeyboardProfile.normalized(): KeyboardProfile {
    val scheme = when {
        !native -> "rime"
        method == "t9" -> "pinyin"
        else -> method
    }
    return copy(
        method = scheme,
        language = inputLanguageTag(language) ?: nativeLanguage(scheme),
        layout = if (method == "t9" || layout == "nine") "nine" else "qwerty",
        outputScript = outputScript.takeIf { it == "Hans" || it == "Hant" } ?: "auto"
    )
}

internal val KeyboardProfile.isMandarin get() = native && (method == "pinyin" || method == "flypy")
internal val KeyboardProfile.traditionalOutput get() = isMandarin &&
    (outputScript == "Hant" || outputScript == "auto" && language.startsWith("zh-Hant"))

internal val KeyboardProfile.supportsMandarinModel get() =
    (language == "zh-Hans" || language.startsWith("zh-Hans-")) &&
        (!native || isMandarin && !traditionalOutput)

/** A physical keyboard can still enter letters while the touch keyboard is set to nine keys. */
internal fun KeyboardProfile.decoderMethod(raw: String): String =
    if (native && method == "pinyin" && layout == "nine" && raw.isNotEmpty() && raw.first() in '2'..'9') "t9"
    else method

internal val KeyboardProfile.learningDictionary: String get() =
    wordDictionary(wordLanguage(method))

internal fun isDigitSchema(id: String) = id == "t9" || id.endsWith("_t9") || id.startsWith("t9_")
internal val KeyboardProfile.usesDigitKeys get() =
    if (native) method == "pinyin" else isDigitSchema(schemaId)
