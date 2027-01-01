// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import ing.fuyaoskyrocket.keyboard.nativeime.METHODS
import org.junit.Assert.*
import org.junit.Test

class DictionaryCatalogTest {
    @Test fun catalogFollowsTheLanguageOfTheDecoderAndPreservesPackageIdentity() {
        for (method in METHODS.keys) {
            val language = checkNotNull(DictionaryLanguage.forMethod(method))
            val rows = DictionaryResource.forLanguage(language)
            assertEquals(1, rows.count { it == DictionaryResource.Base })
            assertEquals(rows.size, rows.map { it.id }.toSet().size)
            val mandarin = method in setOf("pinyin", "flypy", "t9")
            assertEquals(mandarin, language == DictionaryLanguage.Mandarin)
            assertEquals(mandarin, DictionaryResource.Dynamic in rows)
        }
        assertNull(DictionaryLanguage.forMethod("rime"))
    }
}
