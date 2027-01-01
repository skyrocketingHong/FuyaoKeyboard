/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.compose

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.compose.LocalActivity
import ing.fuyaoskyrocket.ui.*
import ing.fuyaoskyrocket.ui.app.*
import ing.fuyaoskyrocket.ui.glass.FuyaoGlassNavigation
import ing.fuyaoskyrocket.keyboard.ui.main.keyboardAbout
import ing.fuyaoskyrocket.keyboard.ui.main.keyboardAppIcons
import ing.fuyaoskyrocket.keyboard.utils.userManager
import ing.fuyaoskyrocket.ui.FuyaoStyle
import ing.fuyaoskyrocket.keyboard.input.bar.toolbarResources
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** The IME uses the same FuyaoUI controls without an Activity or a glass sampling layer. */
@Composable
internal fun FuyaoKeyboardTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val labels = remember(context, LocalConfiguration.current) { context.toolbarResources() }
    CompositionLocalProvider(LocalResources provides labels) {
        FuyaoAppearanceHost(settingsStore(), settingsCatalog, settingsDefaults) { _, _ -> content() }
    }
}

internal val settingsCatalog = ThemeCatalog(default = FuyaoStyle.MIUIX)
internal val settingsDefaults = Appearance(style = FuyaoStyle.MIUIX, blur = true, systemFont = false, glass = true)

internal fun Context.appearanceStore(): SharedPreferences {
    // The crash log and clipboard editor are also available before first unlock.
    val storage = if (userManager.isUserUnlocked) this else createDeviceProtectedStorageContext()
    return storage.getSharedPreferences("app_theme", Context.MODE_PRIVATE)
}

internal fun keyboardAppearance(store: SharedPreferences) = settingsCatalog.read(store, settingsDefaults)

@Composable
private fun settingsStore(): SharedPreferences {
    val context = LocalContext.current
    return remember(context) { context.appearanceStore() }
}

/** System UI and preferences use the shared theme. The IME and its keycap preview
 * retain the selected keyboard skin and the existing renderer. */
@Composable
fun SettingsTheme(content: @Composable () -> Unit) {
    FuyaoAppearanceHost(settingsStore(), settingsCatalog, settingsDefaults) { _, _ ->
        LocalActivity.current?.window?.let { FuyaoSystemBars(it) }
        FuyaoGlassNavigation { content() }
    }
}

/** The initial installation form has no keyboard destinations until a schema is ready. */
@Composable
internal fun KeyboardPreferences(root: @Composable SettingsScope.() -> Unit) {
    FuyaoSettings(settingsStore(), catalog = settingsCatalog, defaults = settingsDefaults,
        about = keyboardAbout(), appIcons = keyboardAppIcons(), root = root)
}
