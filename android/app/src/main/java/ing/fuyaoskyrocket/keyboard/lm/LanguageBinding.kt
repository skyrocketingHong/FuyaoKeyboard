// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.input.keyboard.InputProfile
import ing.fuyaoskyrocket.keyboard.rime.RimeMenuSwitch

/** Language identity is separate from spelling capability. A layout is never evidence of a language. */
internal object LanguageBinding {
    private val simplified = setOf("fuyao_rime", "rime_ice", "wanxiang", "luna_pinyin_simp",
        "double_pinyin", "double_pinyin_flypy", "t9", "wubi86", "wubi_pinyin")
    private val excluded = Regex("^(?:yue|jyut|cantonese|nihongo|japan|romaji|korean|hangul|english|melt_eng|cangjie|bopomofo|zhuyin|zh_hant|luna_pinyin(?:$|_tw))")

    fun eligible(id: String, name: String, overrides: Map<String,String>): Boolean {
        val key = id.lowercase().replace('-', '_')
        if (key.isBlank() || excluded.containsMatchIn(key)) return false
        val detected = InputProfile.resolve(id, name, emptyMap())
        if (detected in setOf(InputProfile.Cantonese, InputProfile.Japanese, InputProfile.English, InputProfile.Traditional) ||
            "繁体" in name || "繁體" in name) return false
        val saved = overrides[id]
        return if (saved != null) saved == InputProfile.Simplified.name || saved == InputProfile.Numeric.name
            else key in simplified
    }

    fun simplifiedOutput(switches: List<RimeMenuSwitch>): Boolean = switches.none { sw ->
        val active = sw.options.getOrNull(sw.index) ?: sw.name.takeIf { sw.index != 0 }
        active in setOf("traditionalization","zh_hant","zh_tw","zh_hk","s2t","s2tw","s2hk") ||
            (sw.name == "simplification" && sw.index == 0 && sw.options.isEmpty()) ||
            sw.label.contains("繁") || sw.label in setOf("臺","台灣","臺灣","香港","港","臺灣正體","正體")
    }
}
