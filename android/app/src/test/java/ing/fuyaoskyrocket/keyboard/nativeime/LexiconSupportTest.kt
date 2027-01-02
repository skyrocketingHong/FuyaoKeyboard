// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LexiconSupportTest {
    private val index = LexiconIndex("sha-a", "src-a", "表头名", 9)
    private val next = LexiconIndex("sha-b", "src-b", "新表头名", 12)
    private val oldJson = """{"id":"base","method":"pinyin","active":{"sha256":"s","sourceHash":"h","name":"雾凇","count":3},"category":"base"}"""
    private val newJson = """{"id":"wiki","method":"pinyin","active":{"sha256":"s","sourceHash":"h","name":"维基","count":3},"customName":"百科","autoUpdate":false}"""

    @Test fun oldAndNewJsonStayCompatible() {
        val old = Json.decodeFromString<Lexicon>(oldJson)
        assertEquals("", old.customName)
        assertTrue(old.autoUpdate)
        assertEquals("雾凇", old.displayName)
        val fresh = Json.decodeFromString<Lexicon>(newJson)
        assertEquals("百科", fresh.customName)
        assertFalse(fresh.autoUpdate)
        assertEquals("百科", fresh.displayName)
        assertEquals(fresh, Json.decodeFromString<Lexicon>(Json.encodeToString(Lexicon.serializer(), fresh)))
    }

    @Test fun customNameSurvivesIndexSwitchAndRename() {
        val lex = Lexicon("id", "pinyin", index, customName = "我的词库")
        val updated = lex.copy(active = next, previous = lex.active)
        assertEquals("我的词库", updated.displayName)
        val rolledBack = updated.copy(active = updated.previous!!, previous = null, paused = true)
        assertEquals("我的词库", rolledBack.displayName)
        val renamed = rolledBack.copy(customName = "")
        assertEquals("表头名", renamed.displayName)
        assertEquals(rolledBack.id, renamed.id)
        assertEquals(rolledBack.table, renamed.table)
        assertEquals(rolledBack.active.sha256, renamed.active.sha256)
    }

    @Test fun validDictionaryNameRules() {
        assertTrue(validDictionaryName(""))
        assertTrue(validDictionaryName("   "))
        assertTrue(validDictionaryName("字".repeat(64)))
        assertFalse(validDictionaryName("字".repeat(65)))
        assertTrue(validDictionaryName("𠀀".repeat(64)))
        assertFalse(validDictionaryName("𠀀".repeat(65)))
        assertTrue(validDictionaryName("  " + "x".repeat(64) + "  "))
        assertFalse(validDictionaryName("坏\u0000名"))
    }

    @Test fun canAutoUpdateRequiresEveryGate() {
        val lex = Lexicon("id", "pinyin", index)
        assertTrue(lex.canAutoUpdate(subscribed = true, automatic = true))
        assertFalse(lex.canAutoUpdate(subscribed = false, automatic = true))
        assertFalse(lex.canAutoUpdate(subscribed = true, automatic = false))
        assertFalse(lex.copy(autoUpdate = false).canAutoUpdate(true, true))
        assertFalse(lex.copy(enabled = false).canAutoUpdate(true, true))
        assertFalse(lex.copy(paused = true).canAutoUpdate(true, true))
    }

    @Test fun recognizesOfficialLatestAndFixedUrls() {
        val latest = "https://github.com/skyrocketingHong/FuyaoRime/releases/latest/download/fuyaorime-dict-"
        assertEquals("base", fuyaoDictionaryKind(latest + "base.zip"))
        assertEquals("trending", fuyaoDictionaryKind(latest + "popular-new-words.zip"))
        assertEquals("slang", fuyaoDictionaryKind(latest + "web-slang.zip"))
        assertEquals("wiki", fuyaoDictionaryKind(latest + "zhwiki.zip"))
        assertEquals("moegirl", fuyaoDictionaryKind(latest + "moegirl.zip"))
        val fixed = "https://github.com/skyrocketingHong/FuyaoRime/releases/download/"
        assertEquals("moegirl", fuyaoDictionaryKind(fixed + "v20270102-v2/fuyaorime-dict-moegirl.zip"))
        assertEquals("base", fuyaoDictionaryKind(fixed + "v20270102/fuyaorime-dict-base.zip"))
        assertEquals(latest + "base.zip", latestDictionaryLink(fixed + "v20270102-v2/fuyaorime-dict-base.zip"))
        assertNull(latestDictionaryLink(latest + "base.zip"))
        assertNull(latestDictionaryLink("https://example.org/release.zip"))
    }

    @Test fun rejectsFakeHostsPathsCredentialsAndEncodings() {
        val tail = "/skyrocketingHong/FuyaoRime/releases/latest/download/fuyaorime-dict-base.zip"
        assertNull(fuyaoDictionaryKind("http://github.com" + tail))
        assertNull(fuyaoDictionaryKind("https://evil.example" + tail))
        assertNull(fuyaoDictionaryKind("https://github.com.evil.example" + tail))
        assertNull(fuyaoDictionaryKind("https://user:pass@github.com" + tail))
        assertNull(fuyaoDictionaryKind("https://github.com/skyrocketingHong/Other/releases/latest/download/fuyaorime-dict-base.zip"))
        assertNull(fuyaoDictionaryKind("https://github.com/skyrocketingHong/FuyaoRime/releases/latest/download/fuyaorime-dict-unknown.zip"))
        assertNull(fuyaoDictionaryKind("https://github.com/skyrocketingHong/FuyaoRime/releases/download/v2027010/fuyaorime-dict-base.zip"))
        assertNull(fuyaoDictionaryKind("https://github.com/skyrocketingHong/FuyaoRime/releases/latest/download/fuyaorime-dict-b%61se.zip"))
        assertNull(fuyaoDictionaryKind("https://github.com/skyrocketingHong/FuyaoＲime/releases/latest/download/fuyaorime-dict-base.zip"))
    }
}
