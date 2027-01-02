// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import ing.fuyaoskyrocket.keyboard.nativeime.*
import ing.fuyaoskyrocket.keyboard.profiles.kindNames
import org.junit.Assert.*
import org.junit.Test

class DictionaryCatalogTest {
    @Test fun catalogFollowsTheLanguageOfTheDecoderAndPreservesPackageIdentity() {
        val index = LexiconIndex("a".repeat(64), "b".repeat(64), "example", 12)
        for (method in METHODS.keys) {
            val language = checkNotNull(DictionaryLanguage.forMethod(method))
            val book = Lexicon("c".repeat(64), language.method, index)
            assertTrue(method in book.methods)
            assertEquals(method in setOf("pinyin", "flypy", "t9"), language == DictionaryLanguage.Mandarin)
            assertEquals(book.id, book.copy(enabled = false, priority = 2).id)
        }
        assertEquals(dictionaryKinds.size, kindNames.distinct().size)
        assertNull(DictionaryLanguage.forMethod("rime"))
    }
}
