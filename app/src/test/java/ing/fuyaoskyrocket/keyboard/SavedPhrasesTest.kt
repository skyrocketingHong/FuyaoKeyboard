// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.data.clipboard.revisedPhrases
import org.junit.Assert.*
import org.junit.Test

class SavedPhrasesTest {
    @Test fun editingRetainsOrderAndFormatting() {
        val added = revisedPhrases(listOf("a"), null, " b\n")
        assertEquals(listOf(" b\n", "a"), added)
        val edited = revisedPhrases(added, "a", "c")
        assertEquals(listOf(" b\n", "c"), edited)
        assertEquals(listOf("c"), revisedPhrases(edited, " b\n", null))
    }

    @Test fun staleEditsAndDuplicatesAreRejected() {
        for ((old, new) in listOf("gone" to "c", "a" to "b", null to " ")) {
            assertThrows(IllegalArgumentException::class.java) { revisedPhrases(listOf("a", "b"), old, new) }
        }
    }
}
