// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import android.view.inputmethod.InputConnection
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class SwipeDeleteReadTest {
    private fun editor(left: String?, selected: String?, right: String?, unsupported: Boolean = false) =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(InputConnection::class.java)) { _, method, args ->
            when (method.name) {
                "getSurroundingText" -> if (unsupported) throw UnsupportedOperationException() else null
                "getTextBeforeCursor" -> left?.takeLast(args[0] as Int)
                "getSelectedText" -> selected
                "getTextAfterCursor" -> right?.take(args[0] as Int)
                else -> throw AssertionError("Unexpected editor call: ${method.name}")
            }
        } as InputConnection

    @Test fun legacyEditorCanConfirmOnlyTheActualSelectedWord() {
        val range = requireNotNull(SwipeDeleteRange.read(editor("hello world", null, "!"), 11, true))
        val start = range.start(1)
        assertEquals(5, start)
        assertTrue(range.confirmed(editor("hello", " world", "!", unsupported = true), start))
        assertFalse(range.confirmed(editor("hello", " there", "!"), start))
        assertFalse(range.confirmed(editor("Hello", " world", "!"), start))
        assertFalse(range.confirmed(editor("xhello", " world", "!"), start))
        assertFalse(range.confirmed(editor("hello", " world", "?"), start))
        assertFalse(range.confirmed(editor("hello ", "world", "!"), start))
        assertFalse(range.confirmed(editor("hello", null, "!"), start))
        assertFalse(range.confirmed(editor("hello", " world", null), start))
    }

    @Test fun legacyEditorMustReturnBothSidesAndAnEmptyInitialSelection() {
        assertNull(SwipeDeleteRange.read(editor(null, null, ""), 3, false))
        assertNull(SwipeDeleteRange.read(editor("abc", null, null), 3, false))
        assertNull(SwipeDeleteRange.read(editor("abc", "x", ""), 3, false))
        val range = requireNotNull(SwipeDeleteRange.read(editor("abc", null, "", unsupported = true), 3, false))
        assertTrue(range.confirmed(editor("", "abc", ""), range.start(3)))
    }

    @Test fun confirmationUsesTheSameBoundedWindowAsTheInitialRead() {
        val prefix = "a".repeat(300)
        val suffix = "b".repeat(20)
        val range = requireNotNull(SwipeDeleteRange.read(editor(prefix, null, suffix), prefix.length, false))
        val start = range.start(3)
        assertEquals(297, start)
        assertTrue(range.confirmed(editor(prefix.take(start), "aaa", "b".repeat(16)), start))
        assertFalse(range.confirmed(editor(prefix.take(start), "aaa", "b".repeat(15)), start))
    }
}
