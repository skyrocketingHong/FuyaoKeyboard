// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction
import ing.fuyaoskyrocket.keyboard.input.status.QuickSection
import ing.fuyaoskyrocket.keyboard.input.status.allowedInQuickSettings
import ing.fuyaoskyrocket.keyboard.input.status.quickColumns
import ing.fuyaoskyrocket.keyboard.input.status.quickSection
import ing.fuyaoskyrocket.keyboard.rime.RimeMenuSwitch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolbarActionTest {
    @Test fun drawerCoversTheCompleteSettingsCatalogIncludingLiveSwitchesOnce() {
        val option = RimeMenuSwitch("simplification", emptyList(), listOf("繁體", "简体"), 1, "简")
        val ascii = RimeMenuSwitch("ascii_mode", emptyList(), listOf("中", "英"), 0, "中")
        val action = ToolbarAction.option(option.name)
        val catalog = ToolbarAction.catalog(listOf(ascii, option, option), inspector = true)
        val shown = QuickSection.entries.flatMap { section ->
            catalog.keys.filter { it.quickSection == section && it.allowedInQuickSettings(true, true) }
        }
        assertEquals(ToolbarAction.entries.toSet() + action, shown.toSet())
        assertEquals(catalog.size, shown.size)
        assertEquals(QuickSection.Rime, action.quickSection)
        assertEquals(option, catalog[action])
        assertEquals(1, shown.count { it == ToolbarAction.Ascii })
        assertTrue(action.useSymbol(emptyList()))
        assertFalse(action.useSymbol(listOf(action)))
        assertEquals(ToolbarAction.Voice.alternate, ToolbarAction.Voice.iconFor(listOf(ToolbarAction.Voice)))
        assertEquals(ToolbarAction.Voice.icon, ToolbarAction.Voice.iconFor(emptyList()))
    }

    @Test fun drawerHonorsEditorAndDeveloperGatesEvenAfterOpening() {
        assertFalse(ToolbarAction.Inspector in ToolbarAction.catalog(emptyList(), inspector = false))
        assertFalse(ToolbarAction.Convert.allowedInQuickSettings(true, false))
        val restricted = ToolbarAction.entries.filter { it.allowedInQuickSettings(false, true) }
        assertEquals(setOf(ToolbarAction.Palette, ToolbarAction.Settings, ToolbarAction.Status,
            ToolbarAction.Landscape, ToolbarAction.Emoji, ToolbarAction.Symbols, ToolbarAction.Emoticons,
            ToolbarAction.InputMethod, ToolbarAction.Rime), restricted.toSet())
        assertFalse(ToolbarAction.option("punctuation").allowedInQuickSettings(false, true))
    }

    @Test fun drawerAdaptsToActualPanelWidthAndFontSize() {
        assertEquals(1, quickColumns(0, 80))
        assertEquals(3, quickColumns(280, 80))
        assertEquals(4, quickColumns(360, 80))
        assertEquals(2, quickColumns(360, 150))
        assertEquals(8, quickColumns(1024, 80))
        for (width in 80..1600) assertTrue(width / quickColumns(width, 80) >= 80)
    }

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
