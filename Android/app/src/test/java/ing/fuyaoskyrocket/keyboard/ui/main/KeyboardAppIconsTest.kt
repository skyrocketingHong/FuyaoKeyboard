/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main

import ing.fuyaoskyrocket.ui.AppIconOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardAppIconsTest {

    @Test
    fun launcherAliasesAreUniqueAndFullyQualified() {
        val aliases = KeyboardLauncherAliases.all
        assertEquals(5, aliases.size)
        assertEquals(aliases.size, aliases.distinct().size)
        assertTrue(aliases.all { it.startsWith("ing.fuyaoskyrocket.keyboard.ui.main.Launcher") })
    }

    @Test
    fun appIconOptionsValidateWithFuyaoUi() {
        val options = listOf(
            AppIconOption("pbt", KeyboardLauncherAliases.Default, "Warm PBT", 1, isDefault = true),
            AppIconOption("emerald", KeyboardLauncherAliases.Emerald, "Emerald Glass", 2),
            AppIconOption("obsidian", KeyboardLauncherAliases.Obsidian, "Obsidian PBT", 3),
            AppIconOption("monet", KeyboardLauncherAliases.Monet, "Dynamic Monet", 4),
            AppIconOption("classic", KeyboardLauncherAliases.Classic, "Classic", 5),
        )
        assertEquals(KeyboardLauncherAliases.all, options.map { it.aliasName })
        assertEquals(1, options.count { it.isDefault })
        assertEquals(KeyboardLauncherAliases.all.size, options.map { it.id }.distinct().size)
    }
}
