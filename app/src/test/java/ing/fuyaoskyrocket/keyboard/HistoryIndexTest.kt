// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class HistoryIndexTest {
    @Test fun sharedDictionariesNeverAddMergedSnapshotCounts() {
        val dir = Files.createTempDirectory("history").toFile()
        try {
            val file = dir.resolve("fuyao_rime.userdb.txt")
            val header = "#@/db_name\tfuyao_rime\n#@/db_type\tuserdb\n#@/tick\t1234\n"
            file.writeText(header + "jiu dian \t九点\tc=7 d=1 t=1234\njiu dian \t酒店\tc=-2\n" +
                "jiu \t九点\tc=3\n")
            val history = HistoryIndex.read(listOf(file, file))
            assertEquals(1, history.size)
            assertEquals(7, history.count("fuyao_rime", "jiudian", "九点"))
            assertEquals(3, history.count("fuyao_rime", "jiu", "九点"))
            assertEquals(0, history.count("other", "jiudian", "九点"))
            assertEquals(0, history.count("fuyao_rime", "jiudian", "酒店"))
            file.writeText("bad")
            assertTrue(runCatching { HistoryIndex.read(listOf(file)) }.isFailure)
            file.writeText(header)
            assertEquals(0, HistoryIndex.read(listOf(file)).size)
        } finally { dir.deleteRecursively() }
    }

    private fun snapshot(dir: java.io.File, id: String, body: String) = dir.resolve("$id.userdb.txt").apply {
        writeText("#@/db_name\t$id\n#@/db_type\tuserdb\n$body")
    }

    @Test fun recallUsesOnlyCurrentDictionaryAndFullPhraseEvidence() {
        val dir = Files.createTempDirectory("history-recall").toFile()
        try {
            val one = snapshot(dir, "one", "ce shi \t测试\tc=7\nce shi\t侧室\tc=9\nce'shi\t测试\tc=10\n" +
                "a\t下周的会议按时开始\tc=4\nb\t会议准时结束\tc=20\nc\t会议按时开始\tc=3\n" +
                "d\t会议一\tc=9\ne\t会议1234\tc=6\nf\t会议abc\tc=3\ng\t会议隐私\tc=-1\n")
            val two = snapshot(dir, "two", "ce shi\t册式\tc=18\n")
            val history = HistoryIndex.read(listOf(one, two, one))
            assertEquals(listOf("测试", "侧室"), history.lookup("one", "ce'shi"))
            assertEquals(listOf("侧室"), history.lookup("one", "ceshi") { it != "测试" })
            assertEquals(listOf("册式"), history.lookup("two", "ceshi"))
            assertTrue(history.lookup("one", "ce").isEmpty())
            assertTrue(history.lookup("one", "e").isEmpty())
            assertTrue(history.next("下周的会议").isEmpty())
            assertEquals(listOf("按时开始", "准时结束"), history.next("关于下周的会议", "one"))
            assertEquals(listOf("准时结束"), history.next("下周的会议", "one") { it != "按时开始" })
            assertEquals(listOf("准时结束", "按时开始"),
                history.next("下周的会议", "one") { it != "下周的会议按时开始" })
            assertTrue(history.next("下周的会议", "two").isEmpty())
            assertTrue(history.next("会议。", "one").isEmpty())
            assertTrue(history.next("议", "one").isEmpty())
        } finally { dir.deleteRecursively() }
    }

    @Test fun rescanReplacesCountsAndDropsDeletedOrAbsentTerms() {
        val dir = Files.createTempDirectory("history-refresh").toFile()
        try {
            val terms = (0..9).map { "临时词" + ('一' + it) }
            val file = snapshot(dir, "db", terms.mapIndexed { i, term ->
                "lin shi\t$term\tc=${i+1}\n"
            }.joinToString(""))
            val first = HistoryIndex.read(listOf(file))
            assertEquals(terms.reversed().take(8), first.lookup("db", "linshi"))
            assertEquals(terms.reversed().take(8).map { it.drop(2) }, first.next("临时"))
            snapshot(dir, "db", "lin shi\t${terms.last()}\tc=-5\nlin shi\t${terms[4]}\tc=2\n")
            val refreshed = HistoryIndex.read(listOf(file, file))
            assertEquals(listOf(terms[4]), refreshed.lookup("db", "linshi"))
            assertEquals(2, refreshed.count("db", "linshi", terms[4]))
            assertEquals(0, refreshed.count("db", "linshi", terms.last()))
            assertEquals(0, refreshed.count("db", "linshi", terms.first()))
            assertEquals(listOf(terms[4].drop(2)), refreshed.next("临时"))
            assertEquals(10, first.count("db", "linshi", terms.last()))
        } finally { dir.deleteRecursively() }
    }
}
