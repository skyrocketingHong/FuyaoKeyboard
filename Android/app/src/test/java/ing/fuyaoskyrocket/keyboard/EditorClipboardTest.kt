// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import ing.fuyaoskyrocket.keyboard.input.keyboard.AlphabetKey
import ing.fuyaoskyrocket.keyboard.input.keyboard.ClipboardRoute
import ing.fuyaoskyrocket.keyboard.input.keyboard.FuyaoKeySwipe
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.copyRoute
import ing.fuyaoskyrocket.keyboard.input.keyboard.pasteRoute
import ing.fuyaoskyrocket.keyboard.input.keyboard.protectedEditor
import org.junit.Assert.*
import org.junit.Test

class EditorClipboardTest {
    @Test fun downFlickDoesNotReplaceNormalTapOrUpperSymbol() {
        val c = checkNotNull(FuyaoKeySwipe.forKey(AlphabetKey("C", "#")))
        val v = checkNotNull(FuyaoKeySwipe.forKey(AlphabetKey("V", "、")))
        val down = FuyaoKeySwipe.direction(2f, 20f, 18f)
        assertEquals(KeyAction.Copy, c.action(down))
        assertEquals(KeyAction.Paste, v.action(down))
        assertEquals(KeyAction.CharacterAction("#"), c.action(-1))
        assertEquals(KeyAction.CharacterAction("、"), v.action(-1))
        assertNull(c.action(FuyaoKeySwipe.direction(4f, 5f, 18f)))
    }

    @Test fun copyUsesActualTextEvenIfTheEditorsSelectionCallbackIsLate() {
        assertEquals(ClipboardRoute.SystemCopy, copyRoute(false, "甲乙", false))
        assertEquals(ClipboardRoute.SystemCopy, copyRoute(false, " ", true))
        assertEquals(ClipboardRoute.NoSelection, copyRoute(false, null, false))
        assertEquals(ClipboardRoute.NoSelection, copyRoute(false, "", true))
        assertEquals(ClipboardRoute.Editor, copyRoute(false, null, true))
        assertEquals(ClipboardRoute.Restricted, copyRoute(true, "private", true))
    }

    @Test fun pasteChoosesExactlyOneTransport() {
        assertEquals(ClipboardRoute.LiteralPaste, pasteRoute(false, true, "A中😀"))
        assertEquals(ClipboardRoute.Editor, pasteRoute(false, true, null))
        assertEquals(ClipboardRoute.Editor, pasteRoute(true, false, null))
        assertEquals(ClipboardRoute.NoText, pasteRoute(false, true, ""))
        assertEquals(ClipboardRoute.NoText, pasteRoute(false, false, null))
    }

    @Test fun protectPasswordAndPrivateFieldsBeforeReading() {
        val text = InputType.TYPE_CLASS_TEXT
        assertTrue(protectedEditor(text or InputType.TYPE_TEXT_VARIATION_PASSWORD, 0))
        assertTrue(protectedEditor(text or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, 0))
        assertTrue(protectedEditor(text or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, 0))
        assertTrue(protectedEditor(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, 0))
        assertTrue(protectedEditor(text, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
        assertFalse(protectedEditor(text or InputType.TYPE_TEXT_VARIATION_URI, 0))
    }
}
