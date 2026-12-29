// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.data.modelAsset
import ing.fuyaoskyrocket.keyboard.lm.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PinyinPathsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun paths(rows: String) = PinyinPaths.read(temp.newFile().apply { writeText(rows) })
    private val sample = "今晚\tjin wan\t4000\n一起\tyi qi\t8000\n吃饭\tchi fan\t6000\n出发\tchu fa\t5500\n" +
        "中国\tzhong guo\t6000\n西安\txi an\t5000\n上海\tshang hai\t3000\n扶摇键盘\tfu yao jian pan\t800\n"

    @Test fun wholeWordsAndSegmentedPathsKeepAmbiguityWithoutInventingCounts() {
        val graph = paths(sample)
        val both = listOf("今晚一起吃饭", "今晚一起出发")
        val abbreviated = graph.search("jwyqcf")
        assertEquals(both, abbreviated.map { it.text })
        assertTrue(abbreviated.all { it.short && it.frequency == 0 })
        assertEquals("今晚一起吃饭", graph.search("jinwyqchifan").first().text)
        assertFalse(graph.search("jinwanyiqichifan").first().short)
        for ((code, word) in mapOf("xa" to "西安", "zhg" to "中国", "shh" to "上海",
            "fyjp" to "扶摇键盘", "fuyjpan" to "扶摇键盘", "chf" to "吃饭")) {
            assertEquals(word, graph.search(code).first().text)
        }
        assertEquals(800, graph.search("fyjp").single().frequency)
        for (code in listOf("fyj", "fyjpx", "1234", "'xa", "FYJP", "a".repeat(129)))
            assertTrue(graph.search(code).isEmpty())
        assertThrows(IllegalStateException::class.java) { graph.search("fyjp") { error("cancelled") } }
    }

    @Test fun aRareFullReadingSurvivesTheInitialBeamLimit() {
        val many = (0..99).joinToString("") { i ->
            val syllable = "b" + ('a' + i / 26) + ('a' + i % 26)
            "北京\t$syllable jing\t1000\n"
        }
        val graph = paths(many + "北京\tbei jing\t1\n")
        assertEquals("北京", graph.search("beijing").single().text)
        assertEquals("北京", graph.search("bj").single().text)
    }

    @Test fun malformedRowsAndUnboundedGraphsAreRejected() {
        for (text in listOf("", "扶摇\tfu yao\t8", "扶摇\tfu\t8\n", "扶摇\tfu  yao\t8\n",
            "扶摇\tFu yao\t8\n", "x\tx\t8\n", "甲\tabcdefg\t8\n", "甲\ta\t10000001\n",
            "甲\ta\t0\n", "甲\ta\t1\n甲\ta\t2\n", "甲".repeat(13) + "\t" + "a ".repeat(12) + "a\t1\n"))
            assertTrue(runCatching { paths(text) }.isFailure)
        assertTrue(runCatching { PinyinPaths.read(temp.newFile().apply { writeBytes(byteArrayOf(-1, 10)) }) }.isFailure)
        assertTrue(runCatching { paths("x".repeat(PinyinPaths.LIMIT + 1)) }.isFailure)
        assertTrue(modelAsset(PinyinPaths.FILE))
    }

    @Test fun abbreviationsAreExplicitChoicesAndNeverReportedAsMissedKeystrokes() {
        val dict = PinyinLexicon.load(temp.newFolder())
        val graph = paths(sample + "安卓\tao pp\t3000\n")
        fun pool(raw: String) = LocalCandidates.pool("", raw, listOf("原生", "候选"),
            dict, true, true, true, { 0.0 }, unified = true, graph = graph) {}
        val result = pool("fyjp")
        assertTrue("扶摇键盘" in result.abbreviated)
        assertNull(result.repairs)
        assertEquals(800, result.frequencies["扶摇键盘"])
        assertTrue("扶摇键盘" in result.shortlist())
        assertEquals(listOf("APP", "app", "App"), pool("app").paths)
        assertTrue(pool("app").abbreviated.isEmpty())
        val menu = checkNotNull(rankCandidates(arrayOf(CandidateWord("", "原生", "")), "测试",
            mapOf("原生" to -8f, "扶摇键盘" to -1f), result.frequencies, result.paths,
            emptyList(), true, abbreviated = result.abbreviated) { 0.0 })
        assertEquals(0, menu.engineIndex(0))
        assertFalse(menu.canConfirmImplicitly(1))
        assertFalse(menu.items[1].correction)
    }

    @Test fun aWholeAbbreviationKeepsOneTapSlotWithoutRerankingNativeOrComposedPhrases() {
        val original = listOf("放眼江畔", "风云纪片", "发言奖品")
        val generated = listOf("反应键盘", "方言键盘", "法语键盘", "扶摇键盘", "翻译键盘")
        val scores = (original + generated).mapIndexed { index, text -> text to -index.toFloat() }.toMap()
        val joint = JointDecision(JointInput(scores.keys.toList(), LongArray(HybridCodec.WIDTH)), FloatArray(48), scores)
        val singles = mapOf("扶摇键盘" to 60000, "翻译键盘" to 1000)
        val composed = generated.take(3).associateWith { 0 }
        fun show(abbreviated: Map<String, Int>, native: List<String> = original, paths: List<String> = generated) =
            checkNotNull(rankCandidates(native.map { CandidateWord("", it, "") }.toTypedArray(),
                "", scores, mapOf("法语键盘" to 1000000), paths, emptyList(), true,
                decision = joint, abbreviated = abbreviated) { 0.0 })
        val order = show(singles + composed)
        assertEquals(original + generated.take(2) + "扶摇键盘", order.words.map { it.text })
        assertEquals(0, order.engineIndex(0))
        assertNull(order.engineIndex(5))
        assertFalse(order.canConfirmImplicitly(5))
        assertEquals(3, order.engineIndex(6))
        assertEquals(1, show(singles, original + "扶摇键盘").words.count { it.text == "扶摇键盘" })
        assertEquals(original + generated.take(3), show(composed).words.map { it.text })
        assertEquals(original + generated.take(3), show(emptyMap()).words.map { it.text })
        assertEquals(original + generated.take(2) + "扶摇键盘",
            show(singles, paths = generated.take(3)).words.map { it.text })
    }

    @Test fun coldPromotionNeedsFullCoverageMarginAndNoUserOrNativeProtection() {
        fun first(allow: Boolean = true, comment: String = "", preferred: Boolean = false,
                  complete: Boolean = true, score: Float = -1f, reject: Float = -9f,
                  pair: List<String> = listOf("扶摇减盘", "扶摇键盘")): String {
            val scores = mapOf(pair[0] to -5f, pair[1] to score)
            val input = JointInput(pair, LongArray(HybridCodec.WIDTH))
            val joint = JointDecision(input, FloatArray(48).apply { this[1] = reject }, scores)
            val menu = rankCandidates(arrayOf(CandidateWord("", pair[0], comment)), "", scores, emptyMap(),
                listOf(pair[1]), emptyList(), allow, decision = joint,
                complete = if (complete) setOf(pair[1]) else emptySet()) {
                if (it == pair[0] && preferred) 1.0 else 0.0
            }
            return menu?.words?.first()?.text ?: pair[0]
        }
        assertEquals("扶摇键盘", first())
        assertEquals("扶摇减盘", first(false))
        assertEquals("扶摇减盘", first(comment = "固定"))
        assertEquals("扶摇减盘", first(preferred = true))
        assertEquals("扶摇减盘", first(complete = false))
        assertEquals("扶摇减盘", first(score = -4.2f))
        assertEquals("扶摇减盘", first(reject = 0f))
        assertEquals("西岸", first(pair = listOf("西岸", "西安")))
    }

    @Test fun latticeEmbeddingsAffectBoundariesAndEditingMatchesColdDecoding() {
        val weights = ByteBuffer.allocate(PinyinPaths.SEARCH_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        fun weight(c: Char, right: Boolean) = (c.code % 4096 + if (right) 4096 else 0) * 16 * Float.SIZE_BYTES
        weights.putFloat(weight('起', false), 1f)
        weights.putFloat(weight('出', true), 1f)
        val table = temp.newFile().apply { writeText(sample) }
        val file = temp.newFile().apply { writeBytes(weights.array()) }
        fun graph() = PinyinPaths.read(table, file)
        val warm = graph()
        warm.bind(1)
        assertEquals("今晚一起出发", warm.search("jwyqcf").first().text)
        assertEquals("吃饭", warm.search("cf").first().text)
        assertEquals("出发", warm.search("cf", "一起").first().text)
        assertEquals("吃饭", warm.search("cf", "请").first().text)
        val cold = graph()
        for (code in listOf("jw", "jwy", "jwyq", "jwyqcf", "jwyqc", "jw", "jwyiqicf", "zhg", "xa")) {
            assertEquals(cold.search(code), warm.search(code))
        }
        warm.forget(1)
        warm.bind(2, true)
        assertEquals("扶摇键盘", warm.search("fyjp").single().text)
        assertTrue(modelAsset(PinyinPaths.SEARCH))
        for (invalid in listOf(Float.NaN, Float.NEGATIVE_INFINITY, 8.1f, -9f)) {
            file.writeBytes(weights.putFloat(0, invalid).array())
            assertThrows(IllegalArgumentException::class.java) { graph() }
        }
        file.writeBytes(ByteArray(PinyinPaths.SEARCH_BYTES - 1))
        assertThrows(IllegalArgumentException::class.java) { graph() }
    }

    @Test fun formatSixOnlyAcceptsTheThreeCompleteProfiles() {
        for ((layers, ffn, params) in listOf(Triple(6, 1408, 29109232), Triple(12, 1344, 45630448),
            Triple(16, 1472, 60183536))) {
            val descriptor = """{"format":6,"opset":18,"input":"test","output":"test","active_vocab":16384,
                "modelVersion":"6.1.0","runtime":"fuyao-gqa-v2","ranker":"v61","maxCandidates":16,
                "capabilities":["ranking","prediction","correction","generation","abbreviation","lattice"],
                "architecture":{"vocab_size":16384,"context_length":256,"layers":$layers,"width":512,
                "heads":8,"kv_heads":4,"ffn_width":$ffn},"parameters":$params,"files":{}}"""
            extract(descriptor)
            for (invalid in listOf(descriptor.replace("lattice", "other"), descriptor.replace("gqa-v2", "gqa-v1"),
                descriptor.replace(ffn.toString(), "1536"), descriptor.replace(params.toString(), "1"))) {
                assertThrows(IllegalArgumentException::class.java) { extract(invalid) }
            }
        }
    }

    @Test fun formatFiveSelectsAnAbiNotAFixedWeightRelease() {
        val descriptor = """{"format":5,"opset":18,"input":"test","output":"test","active_vocab":16384,
            "modelVersion":"6.0.0","runtime":"fuyao-gqa-v1","ranker":"v6","maxCandidates":16,
            "capabilities":["ranking","prediction","correction","generation","abbreviation"],
            "architecture":{"vocab_size":16384,"context_length":256,"layers":6,"width":512},
            "parameters":28978160,"files":{}}"""
        extract(descriptor)
        extract(descriptor.replace("6.0.0","6.2.3-beta.2+v1").replace("28978160","29111000"))
        for ((from, to) in listOf("6.0.0" to "06.0.0", "6.0.0" to "6.0.0-beta.01",
            "fuyao-gqa-v1" to "other", "v6" to "v7", "generation" to "ranking",
            "prediction" to "other", "Candidates\":16" to "Candidates\":7", "format\":5" to "format\":4")) {
            assertThrows(IllegalArgumentException::class.java) { extract(descriptor.replace(from, to)) }
        }
    }

    private fun extract(description: String) {
        val zip = temp.newFile()
        ZipOutputStream(zip.outputStream()).use { out ->
            for (name in listOf("manifest.json","model.cpu.onnx","model.gpu.fp16","model.npu.int8",
                "joint.onnx","vocabulary.json","costs.json","terms.zip","future.onnx","syllables.json","paths.tsv","search.bin")) {
                out.putNextEntry(ZipEntry(name))
                out.write((if (name == "manifest.json") description else "fixture").encodeToByteArray())
                out.closeEntry()
            }
        }
        val stage = temp.newFolder()
        extractModel(zip, stage)
        assertTrue(stage.resolve("paths.tsv").isFile)
    }
}
