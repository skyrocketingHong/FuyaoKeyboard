// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.rime.RimeMenuSwitch
import org.junit.Assert.*
import org.junit.Test

class LanguageBindingTest {
    @Test fun denyUnknownAndConflictingLanguages() {
        for (id in listOf("english","jyut6ping3","romaji","cangjie5","luna_pinyin","hangul","zh_Hant")) {
            assertFalse(LanguageBinding.eligible(id, "", mapOf(id to "Simplified")))
        }
        assertFalse(LanguageBinding.eligible("untrusted_pinyin","拼音",emptyMap()))
        assertFalse(LanguageBinding.eligible("fuyao_rime","",mapOf("fuyao_rime" to "Traditional")))
        for (id in listOf("fuyao_rime", "rime_ice", "wanxiang", "double_pinyin_flypy", "t9", "wubi86"))
            assertTrue(LanguageBinding.eligible(id,"",emptyMap()))
    }
    @Test fun sameIdCanChangeScriptAndInvalidateMemory() {
        val switch = RimeMenuSwitch("zh_cn",listOf("zh_cn","zh_tw"),listOf("简","繁"),0,"")
        assertTrue(LanguageBinding.simplifiedOutput(listOf(switch)))
        assertFalse(LanguageBinding.simplifiedOutput(listOf(switch.copy(index=1))))
        val editor = ModelEditor { "" }
        editor.bind(true)
        val original = editor.cacheId
        editor.remember("声纹")
        assertTrue(editor.recentBonus("声纹") > 0)
        editor.bind(false)
        editor.bind(true)
        assertNotEquals(original,editor.cacheId)
        assertEquals(0.0,editor.recentBonus("声纹"),0.0)
    }

    @Test fun adaptersNeverTreatUnmappedKeysAsPinyin() {
        val adapter = SpellingAdapter(setOf("ni","hao","zhong","guo","shi","jian","xi","an","xian"))
        assertEquals(listOf("nihao"),adapter.paths("double_pinyin_flypy","nihc"))
        assertEquals(listOf("zhongguo"),adapter.paths("double_pinyin_flypy","vsgo"))
        assertTrue("nihao" in adapter.paths("t9","64426"))
        assertTrue(adapter.paths("wubi86","nihc").isEmpty())
        assertTrue(adapter.paths("double_pinyin_flypy","nih").isEmpty())
    }
}
