// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.input.voice.sha256
import ing.fuyaoskyrocket.keyboard.lm.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KnowledgeLexiconTest {
    @get:Rule val temp = TemporaryFolder()

    private fun graph(lexicon: KnowledgeLexicon? = null) = PinyinPaths.read(
        File("../../shared/GateTerms.tsv"),
        temp.newFile().apply { writeBytes(ByteArray(PinyinPaths.SEARCH_BYTES)) }, lexicon, experiment = true)

    @Test fun sharedSpellingCasesAndCompletionsAreBounded() {
        val graph = graph()
        graph.bind(1L)
        for (line in File("../../shared/GateCases.tsv").readLines()) {
            val (raw, text, grade) = line.split('\t')
            val expected = text.split(',')
            val paths = graph.search(raw).take(expected.size)
            assertEquals(expected, paths.map { it.text })
            assertEquals(grade.split(',').map(String::toInt), paths.map { it.grade })
        }
        assertTrue(graph.search("fuyaojianpa").any { it.text == "扶摇键盘" && it.grade == 2 })
        assertTrue(graph.search("fuyaojian").any { it.text == "扶摇键盘" && it.grade == 4 })
        assertEquals(0, graph.search("fuyaojianpan").first().grade)
        assertTrue(graph.search("wdnw").none { it.singles > 3 || it.text == "我等你我" })
        assertThrows(IllegalArgumentException::class.java) { graph.search("xa",query = FloatArray(16) { Float.NaN }) }
    }

    @Test fun onlyFullyAlignedConfidentInitialsMayWin() {
        val words = listOf("放眼江畔", "扶摇键盘")
        val scores = mapOf(words[0] to -5f, words[1] to -1f)
        fun first(grade: Int, reject: Float = -6f, context: String = "安装", pinned: Boolean = false): String? {
            val input = JointInput(words, LongArray(HybridCodec.WIDTH))
            val decision = JointDecision(input, FloatArray(48).apply { this[1] = reject }, scores)
            val item = rankCandidates(arrayOf(CandidateWord("",words[0],"")),context,scores,emptyMap(),
                listOf(words[1]),emptyList(),true,decision = decision,
                abbreviated = mapOf(words[1] to 5000), grades = mapOf(words[1] to grade)) {
                if (it == words[1]) 24.0 else if (pinned) 20.0 else 0.0
            }
            return item?.words?.first()?.text
        }
        assertEquals(words[1], first(1))
        for (grade in 2..4) assertEquals(words[0], first(grade))
        assertEquals(words[0], first(1,reject = 0f))
        assertEquals(words[0], first(1,context = ""))
        assertEquals(words[0], first(1,pinned = true))
    }

    @Test fun browseMatchesTextAndSpellingWithTheSameDynamicWeightsAsSearch() = runBlocking {
        val rows = listOf(
            Triple("接口", "jie kou", 1200),
            Triple("你好", "ni hao", 1000),
            Triple("你们", "ni men", 1100),
            Triple("USB3.0接口", "u s b 3 . 0 jie kou", 900)
        )
        val data = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN)
        data.put("FYKNOW02".encodeToByteArray()).putInt(1).putInt(rows.size)
        data.position(16 + (rows.size + 1) * 4)
        val today = (System.currentTimeMillis() / 86_400_000L).toInt()
        rows.forEachIndexed { i, (word, reading, base) ->
            val utf8 = word.encodeToByteArray()
            val code = reading.encodeToByteArray()
            data.putInt(16 + i * 4, data.position())
            data.putShort(utf8.size.toShort()).putShort(code.size.toShort()).putInt(base)
            data.put(if (word == "你好") 2.toByte() else 1.toByte()).put(1)
            data.putShort(1000).putInt(1).putInt(today + 1).putInt(1).put(utf8).put(code)
        }
        data.putInt(16 + rows.size * 4, data.position())
        val lexicon = KnowledgeLexicon.open(temp.newFile().apply { writeBytes(data.array().copyOf(data.position())) })
        val exact = lexicon.exact("USB3.0jiekou")
        val all = lexicon.browse("  ")
        assertEquals(listOf("你好", "接口", "你们", "USB3.0接口"), all.map { it.text })
        assertEquals(1250, all.first().weight)
        val weights = mutableMapOf<String, Int>()
        lexicon.visit { _, weight, at -> weights[lexicon.word(at)] = weight }
        assertEquals(weights, all.associate { it.text to it.weight })
        assertEquals("ni hao", lexicon.browse("NI'hao").single().reading)
        assertEquals(listOf("你好", "你们"), lexicon.browse("你").map { it.text })
        assertEquals(lexicon.browse("接口"), lexicon.browse(" jie KOU "))
        assertEquals("USB3.0接口", lexicon.browse("usb3.0jie").single().text)
        assertTrue(lexicon.browse("missing").isEmpty())
        assertTrue(lexicon.browse("'").isEmpty())
        assertEquals(listOf("USB3.0接口"), exact)
        assertEquals(exact, lexicon.exact("USB3.0jiekou"))
    }

    @Test fun signedUpdatesRejectTamperingAndRollbackDoesNotLowerHighWaterMark() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val store = KnowledgeStore(temp.newFolder(), key.public.encoded.sha256())
        fun zip(version: Int, tamper: Boolean = false): File {
            val word = "USB3.0接口".encodeToByteArray()
            val sounds = "u s b 3 . 0 jie kou".encodeToByteArray()
            val data = ByteBuffer.allocate(48 + word.size + sounds.size).order(ByteOrder.LITTLE_ENDIAN)
            data.put("FYKNOW02".encodeToByteArray()).putInt(version).putInt(1).putInt(24).putInt(data.capacity())
            data.putShort(word.size.toShort()).putShort(sounds.size.toShort()).putInt(1800).put(4).put(1)
                .putShort(0).putInt(1).putInt(1).putInt(1).put(word).put(sounds)
            val message = """{"format":2,"language":"zh-Hans","version":$version,"entries":1,"bytes":${data.capacity()},"sha256":"${data.array().sha256()}"}""".encodeToByteArray()
            val sig = Signature.getInstance("SHA256withRSA").run { initSign(key.private); update(message); sign() }
            if (tamper) data.putInt(32, -1)
            return temp.newFile().also { target ->
                ZipOutputStream(target.outputStream()).use { archive ->
                    for ((name, bytes) in mapOf("manifest.json" to message, "manifest.sig" to sig,
                        "publisher.der" to key.public.encoded, "lexicon.bin" to data.array())) {
                        archive.putNextEntry(ZipEntry(name))
                        archive.write(bytes)
                        archive.closeEntry()
                    }
                }
            }
        }
        val first = zip(1)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { KnowledgeStore(temp.newFolder()).install(first) } }
        runBlocking {
            val firstSnapshot = store.install(first)
            assertFalse(firstSnapshot.rollback)
            val old = KnowledgeStore(temp.newFolder(), key.public.encoded.sha256())
            old.install(first)
            old.checkArchive()
            val second = store.install(zip(2))
            store.checkArchive(old)
            assertEquals(9, store.files().size)
            assertTrue(runCatching { old.checkArchive(store) }.isFailure)
            assertTrue(second.rollback)
            assertEquals(2, second.lexicon.version)
            assertEquals(1, firstSnapshot.lexicon.version)
        }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.install(zip(3, true)) } }
        runBlocking {
            assertEquals(2,store.load()?.lexicon?.version)
            val restored = store.rollback()
            store.checkArchive()
            assertEquals(1, restored.lexicon.version)
            assertTrue(restored.rollback)
            val current = checkNotNull(store.load())
            assertEquals(1,current.lexicon.version)
            assertEquals("USB3.0接口",graph(current.lexicon).search("USB3.0jiekou").first().text)
        }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.install(zip(2)) } }
    }

    @Test fun externalSignedFixtureWithMixedEntries() {
        val path = System.getenv("FUYAO_TEST_KNOWLEDGE")
        assumeTrue(path != null)
        val archive = File(checkNotNull(path))
        val key = archive.resolveSibling("publisher.der").readBytes().sha256()
        val store = KnowledgeStore(temp.newFolder(),key)
        val graph = graph(runBlocking { store.install(archive); checkNotNull(store.load()).lexicon })
        for ((raw, expected) in mapOf("USB3.0jiekou" to "USB3.0接口", "5Gwangluo" to "5G网络",
            "3Ddayin" to "3D打印", "AImoxing" to "AI模型", "qxjz" to "情绪价值",
            "dzzc" to "电子榨菜", "scg" to "松弛感", "rgznt" to "人工智能体", "dmt" to "多模态")) {
            assertTrue(raw, graph.search(raw).any { it.text == expected })
        }
    }
}
