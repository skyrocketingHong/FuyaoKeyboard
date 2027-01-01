// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.dockHeight
import ing.fuyaoskyrocket.keyboard.input.dialog.nextKeyboard
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry

import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge.Shortcut
import ing.fuyaoskyrocket.keyboard.input.keyboard.*
import org.junit.Assert.*
import org.junit.Test

class InputProfileTest {
    @Test fun globeCyclesInSchemaOrderAndWrapsAfterEnglish() {
        val a = InputMethodEntry("rime", "Rime", "A", "a")
        val b = a.copy(schemaId = "b")
        val english = InputMethodEntry("keyboard-us", "English")
        val all = listOf(a, b, english)
        assertEquals(b, nextKeyboard(all, a.copy(schemaName = "changed")))
        assertEquals(english, nextKeyboard(all, b))
        assertEquals(a, nextKeyboard(all, english.copy(schemaId = "b")))
        assertEquals(a, nextKeyboard(all, b.copy(schemaId = "removed")))
        assertNull(nextKeyboard(emptyList(), a))
    }

    @Test fun customDockDoesNotStackWithReservedVendorSpace() {
        assertEquals(48, dockHeight(48, 0, 24, false, false))
        assertEquals(48, dockHeight(48, 24, 24, true, false))
        assertEquals(0, dockHeight(48, 72, 24, true, false))
        assertEquals(0, dockHeight(48, 0, 24, true, true))
    }

    @Test fun nativeButtonsRequireAnExplicitMatchingPackage() {
        for (item in Shortcut.entries) {
            assertEquals(item, Shortcut.resolve(item.action, "own", "own"))
            assertNull(Shortcut.resolve(item.action, null, "own"))
            assertNull(Shortcut.resolve(item.action, "another", "own"))
        }
        assertNull(Shortcut.resolve("unknown", "own", "own"))
    }

    @Test fun appearanceRefreshPreservesManualModeOnlyForTheSameLayout() {
        val letters = TextKeyboard.Name
        val digits = NumberKeyboard.Name
        val numeric = KeyboardWindow.KeyState(letters, digits, TextKeyboard.CapsState.None)
        val locked = KeyboardWindow.KeyState(digits, letters, TextKeyboard.CapsState.Lock)
        assertEquals(digits, numeric.forProfile(letters)?.layout)
        assertEquals(TextKeyboard.CapsState.Lock, locked.forProfile(digits)?.caps)
        assertNull(numeric.forProfile(digits))
        assertNull(locked.forProfile(letters))
    }

    @Test fun legacyInputsSupplyMigrationHintsOnly() {
        fun lookup(id: String) = InputProfile.resolve(id, "", emptyMap())
        assertEquals(InputProfile.Simplified, lookup("rime_ice"))
        assertEquals(InputProfile.Simplified, lookup("fuyao_rime"))
        assertEquals(InputProfile.Japanese, lookup("japanese_romaji"))
        assertEquals(InputProfile.Cantonese, lookup("jyut6ping3"))
        assertEquals(InputProfile.Numeric, lookup("t9"))
        val french = InputMethodEntry("rime", "My French", language = "fr-CA", layout = "nine")
        assertEquals("FR", french.languageMark())
        assertEquals("FR", french.copy(layout = "qwerty").languageMark())
        assertEquals(InputProfile.Other, lookup("custom"))
    }

    @Test fun explicitMappingWinsAndInvalidMappingsFallBack() {
        val saved = mapOf("custom" to "Japanese", "rime_ice" to "unknown")
        val restored = checkNotNull(InputProfile.decode(InputProfile.encode(saved)))
        assertEquals(InputProfile.Japanese, InputProfile.resolve("custom", "全拼", restored))
        assertEquals(InputProfile.Simplified, InputProfile.resolve("rime_ice", "", restored))
        assertNull(InputProfile.decode("{"))
    }
}
