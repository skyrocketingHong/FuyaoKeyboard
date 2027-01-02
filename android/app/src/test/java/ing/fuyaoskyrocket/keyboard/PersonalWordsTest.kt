// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.profiles.KeyboardProfile
import ing.fuyaoskyrocket.keyboard.profiles.learningDictionary
import org.junit.Assert.*
import org.junit.Test

class PersonalWordsTest {
    private val device = newSource()
    private fun stamp(n: Long) = Stamp(n,device)
    private fun detail(language: String, vararg sounds: String) =
        WordDetail(language,sounds.toList(),true,false,12,stamp(1)).apply { validate() }

    @Test fun realSelectionsClassifyLegacyWordsWithoutOverwritingManualReadings() {
        val legacy = detail("pinyin","yin hang")
        assertNull(legacy.inDictionary)
        val selected = WordDetail.learned("pinyin","yin xing",false,10,stamp(2), true)
        val updated = legacy.usedAs(selected)
        assertEquals(true,updated.inDictionary)
        assertEquals(legacy.readings,updated.readings)
        assertSame(updated,updated.usedAs(selected))
        assertEquals(false,updated.usedAs(selected.copy(inDictionary=false)).inDictionary)
        assertNull(PersonalWord("id","银行",updated,0,0,Choice.Normal,emptySet()).inDictionary)
    }

    @Test fun migrateLegacyMixedFlagsWithoutLosingUserEditsOrPromotingPins() {
        val id = learningId("银行")
        val legacy = detail("pinyin","yin hang").copy(frequency=7)
        val history = legacy.migrate(id,Preferences())
        assertFalse(history.manual)
        assertFalse(history.review)
        assertTrue(history.rime?.enabled == true)
        assertEquals(legacy.aliases("银行"),history.aliases("银行"))
        assertSame(history,history.migrate(id,Preferences()))
        val user = legacy.copy(editedReadings=true).migrate(id,Preferences())
        assertTrue(user.manual)
        assertEquals(legacy.readings,user.withoutHistory(stamp(3)).readings)
        val pinned = Preferences().change(id,Choice.Pin,stamp(3))
        val ambiguous = legacy.migrate(id,pinned)
        assertFalse(ambiguous.manual)
        assertTrue(ambiguous.review)
        assertEquals(legacy.readings,ambiguous.withoutHistory(stamp(4)).readings)
        val kept = ambiguous.withReadings(legacy.readings,true,emptySet(),stamp(5))
        assertTrue(kept.manual)
        assertFalse(kept.review)
        assertFalse(legacy.copy(manual=false).migrate(id,Preferences()).rime!!.enabled)
        val automatic = WordScope("pinyin",false,WordDetail.IMPORT,false)
        assertTrue(automatic.history)
        assertFalse(automatic.keep(WordClear.All,Choice.Pin))
        assertTrue(automatic.keep(WordClear.All,Choice.Ignore))
        assertTrue(automatic.copy(manual=true).keep(WordClear.All,Choice.Normal))
        assertFalse(automatic.copy(manual=true,sources=0).history)
        assertTrue(automatic.copy(manual=true,sources=0,selected=true).history)
    }

    @Test fun dictionaryIdentityDoesNotFollowLocaleOrKeyboard() {
        val pinyin = KeyboardProfile("a","A")
        assertEquals(pinyin.learningDictionary, pinyin.copy(method="flypy",language="ja-JP").learningDictionary)
        assertEquals(pinyin.learningDictionary, pinyin.copy(outputScript="Hant",layout="nine").learningDictionary)
        assertNotEquals(pinyin.learningDictionary, pinyin.copy(method="jyutping").learningDictionary)
        assertEquals(learningId("你好"),wordId("pinyin","你好"))
        assertNotEquals(wordId("pinyin","你好"),wordId("jyutping","你好"))
    }

    @Test fun oneManualTermCanMatchDifferentEncodingsWithoutTrainingEvents() {
        val word = "你好"
        val value = detail("pinyin","ni hao")
        val keys = value.aliases(word)
        for ((method,code) in mapOf("pinyin" to "ni'hao","flypy" to "nihc","t9" to "64426"))
            assertTrue(keys.intersect(queryAliases(method,code)).isNotEmpty())
        assertTrue(keys.intersect(queryAliases("jyutping","nihao")).isEmpty())
        assertTrue(detail("pinyin","nihao").aliases(word).intersect(queryAliases("flypy","nihc")).isEmpty())
        val row = PersonalWord(learningId(word),word,value,0,0,Choice.Normal,emptySet())
        assertTrue(row.matches("64426"))
        assertEquals(0L,row.count)
        assertFalse(row.matches("nei5hou2"))
    }

    @Test fun aSecondImportedReadingOnlyGetsPriorityWhenExplicitlySaved() {
        val text = "重庆"
        val imported = ImportedHistory.Entry(text).apply {
            readings.addAll(listOf("chong qing", "zhong qing"))
            frequency = 2
        }
        val saved = detail("pinyin","chong qing")
        val both = imported.merge(saved,stamp(2),10,true)
        val aliases = both.aliases(text)
        val history = both.historyAliases(text,aliases)
        for ((method,code) in mapOf("pinyin" to "chongqing","flypy" to "isqk","t9" to "246647464")) {
            assertTrue(queryAliases(method,code).intersect(aliases - history).isNotEmpty())
        }
        for ((method,code) in mapOf("pinyin" to "zhongqing","flypy" to "vsqk","t9" to "946647464")) {
            assertTrue(queryAliases(method,code).intersect(history).isNotEmpty())
            assertTrue(queryAliases(method,code).intersect(aliases - history).isEmpty())
        }
        assertSame(both,imported.merge(both,stamp(3),15,true))
        val edited = both.withReadings(listOf("zhong qing"),false,emptySet(),stamp(4))
        assertTrue(edited.historyAliases(text,edited.aliases(text)).isEmpty())
        val cleared = both.withoutHistory(stamp(5))
        assertEquals(saved.aliases(text),cleared.aliases(text))
        assertTrue(cleared.historyAliases(text,cleared.aliases(text)).isEmpty())
    }

    @Test fun importedReadingsMatchOnlyPermittedSyllableBoundariesAndLayouts() {
        val hit = Recall("西安", true, 2, importedCount = 2)
        val imported = detail("pinyin").copy(manual = false, rime = RimeReadings(listOf("xi an")))
        val aligned = imported.alignedRecall(hit, "pinyin", "xi'an")!!
        assertEquals(listOf(0, 3), aligned.nativeWord!!.boundaries)
        assertFalse(aligned.manual)
        assertNull(detail("pinyin", "xian").alignedRecall(Recall("先", true, 1), "pinyin", "xi'an"))
        assertEquals(2, imported.sentenceEdges(hit, "pinyin", "quxian", listOf(2)).single().start)
        assertEquals(2, imported.sentenceEdges(hit, "flypy", "quxian", listOf(2)).single().start)
        assertEquals(2, imported.sentenceEdges(hit, "t9", "789426", listOf(2)).single().start)
        assertTrue(imported.sentenceEdges(hit, "pinyin", "quxia'n", listOf(2)).isEmpty())
        assertTrue(imported.copy(rime = RimeReadings(listOf("xi an"), enabled = false))
            .sentenceEdges(hit, "pinyin", "quxian", listOf(2)).isEmpty())
    }

    @Test fun languageSpecificReadingsAndPrivateInput() {
        val yue = detail("jyutping","nei5 hou2").aliases("你好")
        for (q in listOf("nei5hou2","neihou")) assertTrue(yue.intersect(queryAliases("jyutping",q)).isNotEmpty())
        assertTrue(yue.intersect(queryAliases("jyutping","nei1hou2")).isEmpty())
        assertTrue(detail("romaji","ニホン").aliases("日本").intersect(queryAliases("romaji","nihon")).isNotEmpty())
        assertTrue(detail("english").aliases("Robot").intersect(queryAliases("english","robot")).isNotEmpty())
        assertTrue(wordAllowed("romaji","ありがとう"))
        assertFalse(wordAllowed("english","hello@example.org"))
        assertFalse(wordAllowed("pinyin","验证码"))
        assertFalse(wordAllowed("english","1234"))
        assertTrue(runCatching { detail("jyutping","nei9") }.isFailure)
    }

    private fun packet(): PersonalBackup {
        val terms = mutableMapOf<String,String>()
        val info = mutableMapOf<String,WordDetail>()
        val rows = mutableListOf<Receipt>()
        val uses = mutableListOf<WordUse>()
        var prefs = Preferences()
        for ((index,lang) in wordLanguages.withIndex()) {
            val word = if (lang == "english") "Hello" else "你好"
            val id = wordId(lang,word)
            val rev = stamp(index+1L)
            terms[id] = word
            info[id] = detail(lang)
            rows += Receipt(rev,123,id,language=lang)
            uses += WordUse(id,"",rev,1,123)
            prefs = prefs.change(id,Choice.Pin,rev,lang)
        }
        return PersonalBackup(3,Ledger(prefs,rows),terms,emptyList(),uses=uses,details=info)
    }

    @Test fun languageBackupRestoresOnceAndKeepsOtherIdenticalSpellings() {
        val packet = packet()
        val whole = PersonalBackup.decode(packet.encode())
        assertEquals(packet,whole)
        val subsets = wordLanguages.map { lang ->
            whole.selectLanguages(setOf(lang)).also { part ->
                assertEquals(lang,part.details.values.single().language)
                assertEquals(lang,part.ledger.receipts.single().language)
                assertEquals(part.terms.keys,part.ledger.preferences.decisions.keys)
                assertEquals(part.terms.keys.single(),part.uses.single().word)
            }
        }
        val merged = subsets.reduce { a,b -> a.combine(b,b,null) }
        assertEquals(whole.terms,merged.terms)
        assertEquals(whole.details,merged.details)
        assertEquals(whole.uses.toSet(),merged.uses.toSet())
        assertEquals(merged,merged.combine(whole,whole,null))
        assertTrue(whole.modelSnapshot().details.isEmpty())
        val bad = whole.copy(details=whole.details.filterValues { it.language != "jyutping" })
        assertTrue(runCatching { PersonalBackup.validate(bad) }.isFailure)
    }

    @Test fun staleBackupsCannotUndoScopedDeletionOrAffectOtherLanguages() {
        val old = packet()
        for (lang in wordLanguages) {
            val reset = old.ledger.preferences.resetLanguages(setOf(lang),stamp(9)).select(setOf(lang))
            val purge = PersonalBackup(3,Ledger(reset),emptyMap(),emptyList())
            val fresh = old.combine(purge,purge,null)
            assertEquals(old.selectLanguages(wordLanguages-lang).terms, fresh.terms)
            assertEquals(fresh, fresh.combine(old,old,null))
            assertEquals(fresh, old.combine(fresh,fresh,null))
            assertEquals(3, fresh.ledger.receipts.size)
            assertEquals(3, fresh.uses.size)
            assertEquals(3, fresh.details.size)
        }
    }

    @Test fun v2ReceiptsKeepTheirOriginalIdsAndAreNotCopiedToOtherLanguages() {
        val old = PersonalBackup(2,Ledger(),mapOf(learningId("测试") to "测试"),emptyList(),"zh-Hans")
        val data = PersonalBackup.decode(old.encode())
        val now = packet().combine(data,data,null)
        assertEquals("测试", now.selectLanguages(setOf("pinyin")).terms[learningId("测试")])
        assertFalse("测试" in now.selectLanguages(setOf("jyutping")).terms.values)
        assertEquals(now,now.combine(old,old,null))
    }

    @Test fun manualReadingReplacesOldCodesButPinnedLegacyTermsKeepTheirOnlyKey() {
        val code = actualId("native:pinyin","native:zh-Hans","yinhang")
        val old = WordDetail("pinyin", emptyList(),false,false,0,stamp(1),setOf(code))
        assertEquals(setOf(code),old.aliases("银行"))
        assertTrue(PersonalWord(learningId("银行"),"银行",old,0,0,Choice.Pin,emptySet()).matches("yinhang"))
        val edited = detail("pinyin","yin xing")
        val row = PersonalWord(learningId("银行"),"银行",edited,3,123,Choice.Pin,setOf(code))
        assertTrue(row.matches("yinxing"))
        assertFalse(row.matches("yinhang"))
    }

    @Test fun automaticReadingsAreAttachedToTheOriginalSelectionAndCanBeUndone() {
        val text = "你好"
        val detail = WordDetail.learned("pinyin","ni hao",true,120,stamp(1))
        val keys = detail.aliases(text)
        val row = Receipt(stamp(1),120,learningId(text),position=1,memory=PhraseEvidence(aliases=keys))
        row.validate()
        assertTrue(row.indexKeys().containsAll(keys))
        val undo = row.copy(key=stamp(2),undo=true,undoOf=row.key,memory=null)
        assertTrue(effectiveReceipts(listOf(row, undo)).isEmpty())
        assertTrue(FrequencyWeights.native(listOf(row,undo),emptyMap(),emptySet()).weights.isEmpty())
    }
}
