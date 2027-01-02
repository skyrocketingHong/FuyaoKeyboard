// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativeDecoderTest {
    @get:Rule val temp = TemporaryFolder()

    private class Node(val id: Int = 65535) {
        val children = sortedMapOf<Int, Node>()
        val words = mutableListOf<String>()
    }

    // Independently encode a tiny four-language file. No scheme, model or network access.
    private fun fixture(): ByteArray {
        val labels = mutableListOf<String>()
        val nodes = MutableList(4) { Node() }
        fun add(root: Int, spelling: String, word: String) {
            var node = nodes[root]
            for (part in spelling.split(' ')) {
                if (part !in labels) labels.add(part)
                val id = labels.indexOf(part)
                node = node.children.getOrPut(id) { Node(id) }
            }
            node.words.add(word)
        }
        add(0, "ni", "你")
        add(0, "hao", "好")
        add(0, "ni hao", "你好")
        add(0, "shi jie", "世界")
        add(0, "zhong guo", "中国")
        add(0, "yin hang", "银行")
        add(0, "xing", "行")
        add(0, "hang", "行")
        add(1, "nei5 hou2", "你好")
        add(2, "に ほ ん", "日本")
        add(3, "h e l l o", "hello")
        val buffer = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
        val words = ByteBuffer.allocate(2048).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(Dictionary.FORMAT.toByteArray()).putInt(labels.size).putInt(0).putInt(0).putInt(1).put(32)
        for (part in labels) {
            val data = part.toByteArray()
            buffer.put(data.size.toByte()).put(data)
        }
        var records = 0
        var pos = 0
        while (pos < nodes.size) {
            val node = nodes[pos++]
            buffer.putInt(nodes.size).putInt(words.position())
                .putShort(node.children.size.toShort()).putShort(node.words.size.toShort())
                .putShort(node.id.toShort()).putShort(9500)
            nodes.addAll(node.children.values)
            for (word in node.words) {
                val data = word.toByteArray()
                words.putShort(9500).put(data.size.toByte()).put(data)
                records++
            }
        }
        buffer.putInt(12, nodes.size).putInt(16, records)
        buffer.put(words.array(), 0, words.position())
        val data = buffer.array().copyOf(buffer.position())
        return data + MessageDigest.getInstance("SHA-256").digest(data)
    }

    private fun store() = DictionaryStore(temp.root).also {
        assertFalse(it.available("pinyin"))
        assertEquals(METHODS.keys, it.install(fixture().inputStream()))
        assertFalse(it.available("unknown"))
    }

    @Test fun nineKeyLayoutKeepsToneFreePinyinBoundariesAndFuzzyPreferences() {
        val decoder = store().current()!!
        fun keys(raw: String, fuzzy: Set<String> = emptySet()) =
            decoder.decode("t9", raw, fuzzy, true, false, 48)
        assertEquals("你好", keys("64'426").first().text)
        assertTrue(keys("9664486", setOf("z>zh")).any { it.text == "中国" && it.fuzzy && !it.correction })
        assertFalse(keys("9664486").any { it.text == "中国" && it.fuzzy })
    }

    @Test fun indexedBrowsingKeepsReadingsWeightsAndLanguageBoundaries() = runBlocking {
        val store = store()
        suspend fun rows(method: String, query: String = "") = checkNotNull(store.browse(method, query))
        val all = rows("pinyin")
        assertEquals(8, all.total)
        assertEquals(8, all.size)
        assertFalse(all.isEmpty())
        assertThrows(IndexOutOfBoundsException::class.java) { all[all.size] }
        val homographs = rows("pinyin", "行")
        assertEquals(3, homographs.size)
        assertEquals(8, homographs.total)
        assertEquals("行", homographs[0].text)
        assertEquals("银行", homographs[2].text)
        assertEquals(setOf("yin hang", "hang", "xing"), (0 until homographs.size).map { homographs[it].reading }.toSet())
        val expected = NativeLexiconEntry("你好", "ni hao", 9500)
        assertEquals(expected, rows("pinyin", "Ni'Hao")[0])
        assertEquals(expected, rows("pinyin", "ni hao")[0])
        assertEquals(expected, rows("t9", "64426")[0])
        assertEquals(expected, rows("flypy", "nihc")[0])
        assertTrue(rows("pinyin", "日本").isEmpty())
        for (term in listOf("nei5 hou2", "neihou", "好")) {
            assertEquals(NativeLexiconEntry("你好", "nei5 hou2", 9500), rows("jyutping", term)[0])
        }
        for (term in listOf("にほん", "ニホン", "nihon", "日")) {
            assertEquals(NativeLexiconEntry("日本", "にほん", 9500), rows("romaji", term)[0])
        }
        assertEquals(NativeLexiconEntry("hello", "hello", 9500), rows("english", "ELL")[0])
        assertNull(store.browse("unknown", ""))
    }

    @Test fun missingAndReplacedDictionaryDoesNotInvalidateExistingRows() = runBlocking {
        val store = DictionaryStore(temp.root)
        assertNull(store.browse("pinyin", ""))
        assertNull(store.checksum())
        val file = fixture()
        store.install(file.inputStream())
        assertEquals(MessageDigest.getInstance("SHA-256").digest(file).toHexString(),store.checksum())
        val rows = checkNotNull(store.browse("pinyin", "你好"))
        store.install(fixture().inputStream())
        assertEquals("你好", rows[0].text)
        assertEquals(rows[0], store.browse("pinyin", "你好")?.get(0))
    }

    @Test fun readOnlyLookupUsesOriginalOffsetsAcrossMethods() {
        val decoder = store().current()!!
        fun words(raw: String, method: String = "pinyin", abbreviate: Boolean = true) =
            decoder.decode(method, raw, emptySet(), abbreviate, false, 48)
        assertEquals("你好世界", words("nihaoshijie").first().text)
        assertEquals(listOf(0, 2, 5, 8), words("nihaoshijie").first().boundaries)
        assertEquals(listOf(0, 3), words("ni'hao").first().boundaries)
        assertEquals(listOf(0, 1), words("nh").first().boundaries)
        assertEquals(listOf(0, 2), words("nih").first().boundaries)
        assertFalse(words("nihaoshijie").first().inDictionary)
        val entry = words("nihao").first { it.text == "你好" }
        assertTrue(entry.inDictionary)
        val repeated = ing.fuyaoskyrocket.keyboard.core.NativeCandidates.distinctCandidates(
            listOf(NativeWord("你好", 5), entry)).single()
        assertTrue(repeated.inDictionary)
        assertEquals("ni hao", repeated.reading)
        assertTrue(words("ni'haoshijie").any { it.text == "你好" && it.consumed == 6 })
        assertTrue(words("n").any { it.text == "你" && it.consumed == 1 })
        assertTrue(words("nh").any { it.text == "你好" })
        assertFalse(words("nh", abbreviate = false).any { it.text == "你好" })
        assertTrue(words("nihao").any { it.text == "你" && it.consumed == 2 })
        assertEquals("行", words("hang").first().text)
        assertEquals("行", words("xing").first().text)
        assertEquals("银行", words("yinhang").first().text)
        assertEquals("你好", words("nihc", "flypy").first().text)
        assertEquals("你好", words("64426", "t9").first().text)
        assertEquals("你好", words("nei5hou2", "jyutping").first().text)
        assertEquals("你好", words("neihou", "jyutping").first().text)
        assertEquals("你好", words("nh", "jyutping").first().text)
        assertFalse(words("nh", "jyutping", abbreviate = false).any { it.text == "你好" })
        assertEquals("日本", words("nihon", "romaji").first().text)
        assertTrue(words("gakkou", "romaji").any { it.text == "がっこう" })
        assertTrue(words("kyo", "romaji").any { it.text == "キョ" && it.consumed == 3 })
        assertEquals("Hello", words("Hel", "english").first().text)
        assertTrue(words("a".repeat(129)).isEmpty())
    }

    @Test fun fuzzyReadingIsDirectionalAndCorrectionsRemainExplicit() {
        val decoder = store().current()!!
        fun words(raw: String, rule: String, correct: Boolean = false) =
            decoder.decode("pinyin", raw, setOf(rule), true, correct, 20)
        assertTrue(words("zongguo", "z>zh", true).any { it.text == "中国" && it.fuzzy && !it.correction })
        assertTrue(words("zongguonihao", "z>zh", true).any { it.text == "中国你好" && it.fuzzy && !it.correction })
        assertFalse(words("zhongguo", "z>zh", true).first().fuzzy)
        assertFalse(words("zongguo", "zh>z").any { it.text == "中国" })
        assertFalse(words("nihoa", "").any { it.correction })
        assertTrue(words("nihoa", "", true).any { it.correction && it.text == "你好" })
    }

    @Test fun missingAndExtraLettersNeedConfirmationAndBrokenSpellingKeepsTheTail() {
        val decoder = store().current()!!
        fun words(raw: String, correct: Boolean = true) =
            decoder.decode("pinyin", raw, emptySet(), false, correct, 32)
        for (raw in listOf("niihao", "nihaao", "niho", "niqhao")) {
            assertTrue(raw, words(raw).any { it.text == "你好" && it.consumed == raw.length && it.correction && !it.fuzzy })
            assertFalse(raw, words(raw, false).any { it.correction })
        }
        assertFalse(words("nihao").any { it.correction })
        assertFalse(words("niha").any { it.correction && it.text == "你好" })
        assertFalse(words("niihhoa").any { it.correction && it.text == "你好" })
        assertFalse(words("ni'h'ao").any { it.text == "你好" })
        val broken = words("nihaoshijieqqq").first()
        assertEquals("你好世界", broken.text)
        assertEquals(11, broken.consumed)
    }

    @Test fun malformedImportNeverReplacesTheLastGoodMapping() {
        val store = store()
        val data = fixture()
        val broken = data.copyOf().also { it[it.lastIndex] = 0; it[it.lastIndex - 1] = 0 }
        val invalid = data.dropLast(32).toByteArray()
        ByteBuffer.wrap(invalid).order(ByteOrder.LITTLE_ENDIAN).putInt(12, Int.MAX_VALUE)
        val rehashed = invalid + MessageDigest.getInstance("SHA-256").digest(invalid)
        for (bad in listOf(broken, data.copyOf(12), rehashed)) {
            assertTrue(runCatching { store.install(bad.inputStream()) }.isFailure)
            assertTrue(store.available("pinyin"))
        }
        assertTrue(DictionaryStore(temp.root).available("pinyin"))
        assertEquals(1, temp.root.list()!!.size)
    }
}
