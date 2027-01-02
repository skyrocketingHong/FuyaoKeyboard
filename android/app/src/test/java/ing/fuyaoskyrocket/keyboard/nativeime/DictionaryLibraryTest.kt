// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DictionaryLibraryTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun publishRollbackAndRemovalPreserveOpenReadersAndRejectStaleUpdates() = runBlocking {
        val folder = temp.newFolder()
        val library = DictionaryLibrary(folder)
        suspend fun install(old: Lexicon?, text: String): Lexicon {
            val compiler = DictionaryCompiler(temp.newFolder(), "pinyin")
            compiler.add(listOf("shi", "de"), text, 9500)
            val staged = temp.newFile()
            compiler.build(staged)
            val dict = Dictionary.open(staged, validate = true)
            val index = LexiconIndex(dict.fileChecksum, "b".repeat(64), "table", dict.entries)
            val book = Lexicon("a".repeat(64), "pinyin", index, old?.active)
            library.replace(old, book, staged)
            return book
        }
        val first = install(null, "似的")
        val original = checkNotNull(library.browse(first.id, "pinyin", "shide"))
        val second = install(first, "是的")
        assertEquals("似的", original[0].text)
        assertEquals("是的", library.browse(second.id, "pinyin", "shide")!![0].text)
        assertTrue(library.available("t9"))
        assertFalse(library.available("english"))
        assertThrows(IllegalStateException::class.java) { library.replace(first, null) }
        val rollback = second.copy(active = first.active, previous = second.active, paused = true)
        library.replace(second, rollback)
        assertEquals(rollback, DictionaryLibrary(folder).list().single())
        assertTrue(folder.resolve(second.active.fileName).delete())
        assertThrows(IllegalArgumentException::class.java) { library.replace(rollback, second) }
        assertEquals(rollback, DictionaryLibrary(folder).list().single())
        val disabled = rollback.copy(enabled = false)
        library.replace(rollback, disabled)
        assertFalse(library.available("pinyin"))
        library.replace(disabled, null)
        assertTrue(DictionaryLibrary(folder).list().isEmpty())
        assertEquals("似的", original[0].text)
    }
}
