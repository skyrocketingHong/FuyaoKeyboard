// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import ing.fuyaoskyrocket.keyboard.core.NativeComposition
import ing.fuyaoskyrocket.keyboard.lm.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativeLatticeTest {
    @get:Rule val temp = TemporaryFolder()

    private suspend fun source(vararg rows: Pair<String, String>, boost: Int = 0): DecoderSource {
        val writer = DictionaryCompiler(temp.newFolder(), "pinyin")
        for ((code, text) in rows) writer.add(code.split(' '), text, 9000)
        val file = temp.newFile()
        writer.build(file)
        return DecoderSource(Dictionary.open(file, validate = true), boost)
    }

    @Test fun sentenceCanCrossDictionariesWithDifferentLabelOrders() = runBlocking {
        val first = source("ni hao" to "你好", "shi" to "是", "shi de" to "似的", boost = -850)
        val second = source("shi jie" to "世界", "shi de" to "是的", "shi" to "是", boost = 850)
        val decoder = NativeDecoder(listOf(first, second))
        fun decode(raw: String) = decoder.decode("pinyin", raw, emptySet(), true, false, 128)
        val sentence = decode("nihaoshijie").first()
        assertEquals("你好世界", sentence.text)
        assertFalse(sentence.inDictionary)
        assertEquals(listOf(0, 2, 5, 8), sentence.boundaries)
        assertEquals("是的", decode("shide").first().text)
        assertEquals(1, decode("shi").count { it.text == "是" && it.consumed == 3 })
        assertEquals("似的", NativeDecoder(listOf(first.copy(boost = 850), second.copy(boost = -850)))
            .decode("pinyin", "shide", emptySet(), true, false, 128).first().text)
    }

    @Test fun personalWordsCanConnectBaseTermsOnlyWithinTheAuthorizedComposition() = runBlocking {
        val decoder = NativeDecoder(listOf(source("qu" to "去", "lv you" to "旅游")))
        val term = WordDetail("pinyin", listOf("xi an"), true, false, 1, Stamp())
        val hit = Recall("西安", true, 0, manual = true)
        val personal = PersonalSource(1) { prefix, starts -> term.sentenceEdges(hit, "pinyin", prefix, starts) }
        val session = NativeDecoder.Session()
        fun decode(code: String, source: PersonalSource?) = decoder.decode("pinyin", code, emptySet(),
            false, false, 64, session = session, personal = source)
        val code = "quxi'anlvyou"
        for (end in 1 until code.length) decode(code.take(end), personal)
        val sentence = decode(code, personal).first()
        assertEquals("去西安旅游", sentence.text)
        assertEquals(listOf(0, 2, 5, 7, 9), sentence.boundaries)
        assertEquals("qu xi an lv you", sentence.reading)
        assertFalse(sentence.inDictionary)
        assertFalse(decode(code, null).any { "西安" in it.text })
        assertEquals("去西安旅游", decode(code, personal).first().text)
        assertFalse(decode(code, PersonalSource(2) { _, _ -> emptyList() }).any { "西安" in it.text })
        assertEquals("西安旅游", decode("xianlvyou", personal).first().text)
        assertEquals("去西安", decode("quxian", personal).first().text)
    }

    @Test fun editsAndProfileChangesMatchFreshSearch() = runBlocking {
        val base = source("zhong guo" to "中国", "shi de" to "是的", "shi" to "是", "ni hao" to "你好",
            "xian" to "先", "xi an" to "西安")
        val session = NativeDecoder.Session()
        val decoder = NativeDecoder(listOf(base))
        for (raw in listOf("shid", "shide", "shidezhong", "shidezhongg", "shidezhonggu", "shidezhongguo",
            "shidezhongg", "shide'zhongguo", "shide'zhonggu", "shi", "xian", "xi'an", "nihao", "nihoa")) {
            val fresh = decoder.decode("pinyin", raw, emptySet(), true, true, 32)
            assertEquals(raw, fresh, decoder.decode("pinyin", raw, emptySet(), true, true, 32, session = session))
        }
        session.clear()
        for (raw in listOf("zhongg", "zhonggu", "zg", "zhg")) {
            assertEquals(raw, "中国", decoder.decode("pinyin", raw, emptySet(), true, true, 32, session = session).first().text)
        }
        assertTrue(decoder.decode("pinyin", "zg", emptySet(), false, false, 32, session = session).isEmpty())
        assertEquals("先", decoder.decode("pinyin", "xian", emptySet(), true, true, 32).first().text)
        assertEquals("西安", decoder.decode("pinyin", "xi'an", emptySet(), true, true, 32).first().text)
    }

    @Test fun preeditTracksTypedKeysAcrossAmbiguityAndPartialSelections() = runBlocking {
        val decoder = NativeDecoder(listOf(source("shi de" to "是的", "shi" to "是", "ni hao" to "你好",
            "xian" to "先", "xian" to "显", "xian" to "现", "xi an" to "西安")))
        val composition = NativeComposition()
        fun refresh() {
            composition.replace(decoder.decode("pinyin", composition.raw, emptySet(), true, true, 48,
                context = composition.prefix, session = composition.session))
        }
        fun type(keys: String) = keys.forEach {
            assertTrue(composition.insert(it))
            refresh()
        }
        type("shid")
        assertEquals("shi d", composition.preedit)
        type("e")
        assertEquals("shi de", composition.preedit)
        type("nihao")
        assertEquals("shi de ni hao", composition.preedit)
        assertNull(composition.choose(composition.words.first { it.text == "是的" && it.consumed == 5 }))
        refresh()
        assertEquals("是的 ni hao", composition.preedit)
        assertEquals("是的nihao", composition.literal)
        composition.backspace()
        refresh()
        assertEquals("shi de ni hao", composition.preedit)
        composition.clear()
        type("xian")
        assertEquals("xian", composition.preedit)
        assertTrue(composition.words.take(3).any { it.text == "西安" })
        composition.move(2)
        type("'")
        assertEquals("xi an", composition.preedit)
        assertEquals("xi'an", composition.literal)
        assertEquals("西安", composition.words.first().text)
    }

    @Test fun mixedEntriesAndLiteralSpansRespectTheSwitch() = runBlocking {
        val base = source("zhu shou" to "助手", "a i zhu shou" to "AI助手", "5 g wang luo" to "5G网络",
            "shi" to "是")
        val decoder = NativeDecoder(listOf(base))
        fun words(raw: String, mixed: Boolean) = decoder.decode("pinyin", raw, emptySet(), true, true, 48, mixed = mixed)
        assertEquals("AI助手", words("AIzhushou", true).first().text)
        assertEquals(listOf(0, 2, 5), words("AIzhushou", true).first().boundaries)
        assertFalse(words("AIzhushou", false).any { it.text == "AI助手" })
        assertEquals("5G网络", words("5Gwangluo", true).first().text)
        assertEquals("是GPT助手", words("shiGPTzhushou", true).first().text)
        val session = NativeDecoder.Session()
        for (keys in listOf("A", "Az", "Azh", "Azhu", "Azhushou")) {
            assertEquals(keys, words(keys, true),
                decoder.decode("pinyin", keys, emptySet(), true, true, 48, mixed = true, session = session))
        }
        assertTrue(decoder.decode("t9", "744", emptySet(), true, false, 8).any { it.text == "是" })
    }
}
