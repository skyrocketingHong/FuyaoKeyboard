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
}
