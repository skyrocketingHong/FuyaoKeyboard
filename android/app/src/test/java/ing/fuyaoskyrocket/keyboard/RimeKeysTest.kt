/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.core.CapabilityFlag
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlags
import ing.fuyaoskyrocket.keyboard.core.KeyState
import ing.fuyaoskyrocket.keyboard.core.KeyStates
import ing.fuyaoskyrocket.keyboard.core.KeySym
import ing.fuyaoskyrocket.keyboard.core.RimeKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RimeKeysTest {
    @Test
    fun virtualSymbolsRoundTripWithoutCollidingWithX11KeypadOrFunctionKeys() {
        for (text in listOf("Q", "0", "×", "壹", "９", "。", "＜", "𠮷", "😀")) {
            val point = text.codePointAt(0)
            assertEquals(point, RimeKeys.unicode(RimeKeys.symbol(point)))
        }
        assertEquals(0, RimeKeys.unicode(KeySym(0xff08)))
        assertEquals(0, RimeKeys.unicode(KeySym(0xff0d)))
        assertEquals(0, RimeKeys.unicode(KeySym(0xff51)))
        for ((i, character) in "*+,-./0123456789".withIndex()) {
            assertEquals(character.code, RimeKeys.unicode(KeySym(0xffaa + i)))
        }
        assertEquals('='.code, RimeKeys.unicode(KeySym(0xffbd)))
    }

    @Test
    fun masksOutAndroidVirtualAndRepeatFlagsAndMarksKeyReleases() {
        val keys = KeyStates(KeyState.Virtual, KeyState.Repeat, KeyState.Shift, KeyState.Ctrl)
        assertEquals(5, RimeKeys.modifiers(keys, false))
        assertEquals(0x40000005, RimeKeys.modifiers(keys, true))
        assertEquals(0x04000000, RimeKeys.modifiers(KeyStates(KeyState.Meta), false))
    }

    @Test
    fun directInputNeverFeedsSecretsOrNumericEditorsToRime() {
        for (flag in listOf(CapabilityFlag.Password, CapabilityFlag.Sensitive, CapabilityFlag.Number,
                CapabilityFlag.Dialable, CapabilityFlag.Alpha, CapabilityFlag.Disable)) {
            assertTrue(RimeKeys.requiresDirectInput(CapabilityFlags(flag)))
        }
        assertFalse(RimeKeys.requiresDirectInput(CapabilityFlags.DefaultFlags))
        assertFalse(RimeKeys.requiresDirectInput(CapabilityFlags(CapabilityFlag.NoSpellCheck)))
    }
}
