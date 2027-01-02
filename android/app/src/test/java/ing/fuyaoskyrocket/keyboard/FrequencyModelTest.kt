// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import java.io.File
import java.nio.file.Files
import kotlin.math.ln1p
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class FrequencyModelTest {
    private val id = learningId("巡检")
    private val source = newSource()
    private fun choice(n: Long) = Receipt(Stamp(n, source), n, id, position = 1)
    private fun snapshot(dir: File, dictionary: String, body: String) =
        dir.resolve("$dictionary.userdb.txt").apply {
            writeText("#@/db_name\t$dictionary\n#@/db_type\tuserdb\n#@/tick\t123\n$body")
        }

    @Test fun noRimeOrRivalIsRequiredAndCountsAreNeverReplayed() {
        val rows = listOf(choice(1), choice(2), choice(1), choice(3).copy(undo = true, undoOf = choice(2).key),
            choice(4).copy(derived = true, position = 0), choice(5).copy(position = 0, retained = choice(1).key),
            choice(6).copy(position = 0), choice(7).copy(language = "jyutping", word = wordId("jyutping", "巡检"), rival = learningId("尋見")))
        assertTrue(personalPairs(rows).isEmpty())
        val fit = FrequencyWeights.native(rows, emptyMap(), emptySet())
        assertEquals(2, fit.terms)
        assertEquals(ln1p(1.0), fit.weights.getValue(wordId("jyutping", "巡检")), 0.0)
        assertEquals(ln1p(1.0), fit.weights.getValue(id), 0.0)
        val durable = FrequencyWeights.native(rows, mapOf(id to 9), emptySet())
        assertEquals(ln1p(9.0), durable.weights.getValue(id), 0.0)
        assertSame(durable, FrequencyWeights.native(rows, mapOf(id to 9), emptySet(), durable))
        val ignored = FrequencyWeights.native(rows, mapOf(id to 9), setOf(id))
        assertEquals(setOf(wordId("jyutping", "巡检")), ignored.weights.keys)
        assertEquals(FrequencyWeights(), FrequencyWeights.rime(emptyList()))
    }

    @Test fun rimeOnlyAndCombinedPriorsStayBoundedAndNeverInventSelections() {
        val dir = Files.createTempDirectory("personal-prior").toFile()
        try {
            val file = snapshot(dir, "fuyao_rime",
                "xun jian\t巡检\tc=7 d=1 t=101\nother\t巡检\tc=5\n" +
                    "xun jian\t寻见\tc=-4\ncode\t验证码\tc=50\nphone\t13900000000\tc=70\n")
            val duplicate = snapshot(dir, "luna_pinyin", "xun jian\t巡检\tc=3\n")
            val fitted = FrequencyWeights.rime(listOf(file, duplicate, file))
            assertEquals(1, fitted.terms)
            assertEquals(ln1p(7.0), fitted.weights.getValue(id), 0.0)
            assertSame(fitted, FrequencyWeights.rime(listOf(duplicate, file), fitted))
            val onlyRime = FrequencyModel(1, FrequencyWeights(), fitted)
            val native = FrequencyWeights.native(listOf(choice(1)), mapOf(id to 5), emptySet())
            val both = onlyRime.copy(native = native)
            both.validate()
            assertEquals(ln1p(7.0), onlyRime.weight("fuyao_rime", "巡检"), 0.0)
            assertEquals(ln1p(7.0), both.weight("native:zh-Hans", "巡检"), 0.0)
            assertEquals(0.0, both.weight("native:jyutping", "巡检"), 0.0)
            assertEquals(0.0, both.weight("wubi", "巡检"), 0.0)
            assertEquals(0.0, both.copy(rime = FrequencyWeights()).weight("fuyao_rime", "巡检"), 0.0)
            assertEquals(fitted, FrequencyWeights.rime(listOf(file)))
            val json = Json.encodeToString(both)
            assertFalse(json.contains("巡检"))
            assertFalse(json.contains("xun jian"))
            assertEquals(both, Json.decodeFromString<FrequencyModel>(json))
        } finally { dir.deleteRecursively() }
    }

    @Test fun importedWordsInTheDictionaryRemainOneObservationWhenRimeIsReadAgain() {
        val directory = Files.createTempDirectory("dictionary-first").toFile()
        try {
            val file = snapshot(directory, "fuyao_rime",
                "xun jian\t巡检\tc=7\nxun jian\t巡检\tc=5\n")
            val rows = listOf(choice(1),choice(2),choice(1))
            val native = FrequencyWeights.native(rows, mapOf(id to 9), emptySet())
            val rime = FrequencyWeights.rime(listOf(file, file))
            val fitted = FrequencyModel(1L, native, rime)
            assertEquals(ln1p(9.0), fitted.weight("native:zh-Hans", "巡检"), 0.0)
            assertEquals(ln1p(7.0), fitted.weight("fuyao_rime", "巡检"), 0.0)
            assertEquals(0.0, fitted.weight("native:jyutping", "巡检"), 0.0)
            assertSame(native, FrequencyWeights.native(rows,mapOf(id to 9),emptySet(),native))
            assertSame(rime, FrequencyWeights.rime(listOf(file),rime))
            val sameCount = FrequencyWeights.native(rows,mapOf(id to 7),emptySet())
            assertEquals(ln1p(7.0), fitted.copy(native = sameCount).weight("native:zh-Hans","巡检"),0.0)
            assertTrue(personalPairs(rows).isEmpty())
        } finally { directory.deleteRecursively() }
    }

    @Test fun deletionAndScopedClearExcludeOldRimePriorsEvenAfterRelearning() {
        val yue = wordId("jyutping","巡检")
        val prior = FrequencyWeights.fit(mapOf(id to 100,yue to 40))
        val model = FrequencyModel(1,FrequencyWeights.fit(mapOf(id to 2)),prior)
        val deleted = Preferences().change(id,Choice.Delete,Stamp(1,source))
        val learned = deleted.change(id,Choice.Normal,Stamp(2,source))
        val cleared = Preferences().resetLanguages(setOf("pinyin"),Stamp(3,source))
        for (blocked in listOf(deleted, deleted.change(id,Choice.Ignore,Stamp(3,source)))) {
            assertEquals(0.0,model.weight("native:zh-Hans","巡检",blocked),0.0)
        }
        for (barrier in listOf(learned,cleared)) {
            assertEquals(ln1p(2.0),model.weight("native:zh-Hans","巡检",barrier),0.0)
            assertEquals(ln1p(40.0),model.weight("native:jyutping","巡检",barrier),0.0)
            assertEquals(ln1p(100.0),model.weight("fuyao_rime","巡检",barrier),0.0)
        }
    }

    @Test fun rejectIncompleteHistoryAndKeepUnknownDictionariesScoped() {
        val dir = Files.createTempDirectory("dictionary-scope").toFile()
        try {
            val file = snapshot(dir, "wubi", "abc\t巡检\tc=8\n")
            val weights = FrequencyWeights.rime(listOf(file))
            val result = FrequencyModel(1, FrequencyWeights(), weights)
            assertEquals(ln1p(8.0), result.weight("wubi", "巡检"), 0.0)
            assertEquals(0.0, result.weight("fuyao_rime", "巡检"), 0.0)
            assertEquals(0.0, result.weight("native:zh-Hans", "巡检"), 0.0)
            file.appendText("#@/db_type\tuserdb\n")
            assertTrue(runCatching { FrequencyWeights.rime(listOf(file)) }.isFailure)
            assertThrows(InterruptedException::class.java) {
                FrequencyWeights.rime(listOf(file)) { throw InterruptedException() }
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun matchingLanguageSharesAFeatureWithoutLeakingItToOtherLanguages() {
        val dir = Files.createTempDirectory("dictionary-languages").toFile()
        try {
            val files = listOf(
                snapshot(dir, "fuyao_jyutping", "nei5 hou2\t你好\tc=7\n"),
                snapshot(dir, "fuyao_rime", "ni hao\t你好\tc=9\n"),
                snapshot(dir, "japanese_romaji", "konnichiha\tこんにちは\tc=15\n"),
                snapshot(dir, "melt_eng", "hello\thello\tc=20\n")
            )
            val weights = FrequencyWeights.rime(files)
            assertEquals(4, weights.terms)
            val english = wordId("english", "hello")
            val japanese = wordId("romaji", "こんにちは")
            val native = FrequencyWeights.native(listOf(
                choice(1).copy(language = "english", word = english),
                choice(2).copy(language = "romaji", word = japanese)
            ), mapOf(japanese to 17), emptySet())
            val mixed = FrequencyModel(1, native, weights)
            assertEquals(ln1p(7.0), mixed.weight(wordDictionary("jyutping"), "你好"), 0.0)
            assertEquals(ln1p(9.0), mixed.weight(wordDictionary("pinyin"), "你好"), 0.0)
            assertEquals(ln1p(17.0), mixed.weight(wordDictionary("romaji"), "こんにちは"), 0.0)
            assertEquals(ln1p(15.0), mixed.weight("japanese_romaji", "こんにちは"), 0.0)
            assertEquals(ln1p(20.0), mixed.weight(wordDictionary("english"), "hello"), 0.0)
            assertEquals(0.0, mixed.weight(wordDictionary("pinyin"), "hello"), 0.0)
            assertEquals(0.0, mixed.weight(wordDictionary("pinyin"), "こんにちは"), 0.0)
            val edited = mixed.copy(native = native.without(setOf(japanese)))
            edited.validate()
            assertEquals(setOf(english), edited.native.weights.keys)
            assertTrue(edited.native.digest.isEmpty())
            assertSame(weights, edited.rime)
        } finally { dir.deleteRecursively() }
    }
}
