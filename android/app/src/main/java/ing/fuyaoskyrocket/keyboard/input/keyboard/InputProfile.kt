// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.content.Context
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import java.util.Locale
import kotlinx.serialization.json.Json

/** Layout describes the physical keys only. Transliteration is owned by the installed schema. */
internal enum class InputProfile(
    val tag: String, val mark: String, val keyboard: String = TextKeyboard.Name,
    val method: Int? = null
) {
    Simplified("zh-Hans", "拼"),
    Traditional("zh-Hant", "繁"),
    Cantonese("yue", "粵", method = R.string.profile_jyutping),
    Japanese("ja", "あ", method = R.string.profile_romaji),
    English("en", "En"),
    Numeric("zh-Hans", "九", NumberKeyboard.Name),
    Other("und", "Rime");

    fun language(context: Context): String = if (this == Other) context.getString(R.string.rime_title)
        else Locale.forLanguageTag(tag).getDisplayName(context.resources.configuration.locales[0])

    fun layoutLabel(context: Context): String = listOfNotNull(
        method?.let(context::getString),
        context.getString(if (keyboard == NumberKeyboard.Name) R.string.profile_number else R.string.profile_qwerty)
    ).joinToString("  ")

    companion object : ManagedPreference.StringLikeCodec<Map<String, String>> {
        override fun encode(x: Map<String, String>) = Json.encodeToString(x)
        override fun decode(raw: String): Map<String, String>? =
            runCatching { Json.decodeFromString<Map<String, String>>(raw) }.getOrNull()

        fun resolve(id: String, name: String, overrides: Map<String, String>): InputProfile {
            entries.firstOrNull { it.name == overrides[id] }?.let { return it }
            val key = id.lowercase().replace('-', '_')
            return when {
                key.startsWith("jyut") || key.startsWith("yue") || "cantonese" in key ||
                    "粤" in name || "粵" in name -> Cantonese
                key.startsWith("japan") || "romaji" in key || "nihongo" in key || "日语" in name ||
                    "日語" in name || "日本語" in name -> Japanese
                key == "t9" || key.endsWith("_t9") || "九键" in name -> Numeric
                key == "melt_eng" || key == "english" -> English
                key.startsWith("luna_pinyin") && "simpl" !in key || "繁體" in name -> Traditional
                key.startsWith("fuyao") || key == "rime_ice" || "pinyin" in key ||
                    "拼音" in name || "双拼" in name -> Simplified
                else -> Other
            }
        }
    }
}

internal fun InputMethodEntry.profile(): InputProfile {
    if (ascii) return InputProfile.English
    if (language.isEmpty()) return InputProfile.resolve(
        schemaId, schemaName, AppPrefs.getInstance().keyboard.schemaProfiles.getValue())
    val locale = Locale.forLanguageTag(language)
    return when (locale.language) {
        "zh" -> if (locale.script == "Hant" || locale.script.isEmpty() && locale.country in setOf("HK", "MO", "TW"))
            InputProfile.Traditional else InputProfile.Simplified
        "yue" -> InputProfile.Cantonese
        "ja" -> InputProfile.Japanese
        "en" -> InputProfile.English
        else -> InputProfile.Other
    }
}

internal fun layoutForInput(ime: InputMethodEntry, numericEditor: Boolean) = when {
    numericEditor -> NumberKeyboard.Name
    ime.ascii -> TextKeyboard.Name
    ime.layout == "nine" -> NineKeyKeyboard.Name
    else -> TextKeyboard.Name
}
