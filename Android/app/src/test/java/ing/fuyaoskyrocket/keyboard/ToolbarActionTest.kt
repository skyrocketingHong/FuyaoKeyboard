// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToolbarActionTest {
    @Test fun keepsThePreviousVoiceVisibilityUntilCustomization() {
        val original = listOf(ToolbarAction.Clipboard, ToolbarAction.Edit, ToolbarAction.Palette,
            ToolbarAction.Settings, ToolbarAction.Status, ToolbarAction.Voice)
        assertEquals(original, ToolbarAction.initialActions(null))
        assertEquals(original, ToolbarAction.initialActions(true))
        assertEquals(original.dropLast(1), ToolbarAction.initialActions(false))
    }

    @Test fun optionShortcutsSurvivePunctuationAndDoNotDuplicateAscii() {
        val option = ToolbarAction.option("simplification,繁")
        val items = listOf(ToolbarAction.Rime, option, ToolbarAction.Schema, ToolbarAction.Phrases)
        assertEquals(items, ToolbarAction.decode(ToolbarAction.encode(items + option)))
        assertEquals(ToolbarAction.Ascii, ToolbarAction.option("ascii_mode"))
        assertEquals(listOf(ToolbarAction.Status), ToolbarAction.decode("option:zz,status"))
    }

    @Test fun customizedOrderAndAnEmptyToolbarSurviveReload() {
        val all = ToolbarAction.entries.reversed()
        assertEquals(all, ToolbarAction.decode(ToolbarAction.encode(all)))
        assertEquals(emptyList<ToolbarAction>(), ToolbarAction.decode(""))
        assertEquals(listOf(ToolbarAction.Emoji, ToolbarAction.Clipboard),
            ToolbarAction.decode("emoji,unknown,clipboard,emoji"))
        assertNull(ToolbarAction.decode("invalid"))
    }
}
