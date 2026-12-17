/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.compose

import androidx.activity.compose.LocalActivity
import ing.fuyaoskyrocket.ui.*
import ing.fuyaoskyrocket.ui.app.*
import ing.fuyaoskyrocket.ui.glass.FuyaoGlassNavigation
import ing.fuyaoskyrocket.keyboard.ui.main.keyboardAbout
import ing.fuyaoskyrocket.keyboard.utils.userManager
import ing.fuyaoskyrocket.ui.FuyaoStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val keyboardShapes = Shapes().run {
    copy(
        extraSmall = extraSmall.continuous(),
        small = small.continuous(),
        medium = medium.continuous(),
        large = large.continuous(),
        largeIncreased = largeIncreased.continuous(),
        extraLarge = extraLarge.continuous(),
        extraLargeIncreased = extraLargeIncreased.continuous(),
        extraExtraLarge = extraExtraLarge.continuous(),
    )
}

/**
 * The single place that defines Compose colours: the dynamic scheme of the system wallpaper, by
 * day or night mode, with the default Material 3 typography.
 */
@Composable
fun FuyaoKeyboardTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colorScheme =
        if (isSystemInDarkTheme()) dynamicDarkColorScheme(context)
        else dynamicLightColorScheme(context)
    val controller = remember { ThemeController(ColorSchemeMode.MonetSystem) }
    val colors = controller.currentColors()
    val readable = remember(colors, colors.surface, colors.primary) { colors.withReadableRoles() }
    MaterialTheme(colorScheme = colorScheme, shapes = keyboardShapes) {
        MiuixTheme(colors = readable) {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides MiuixTheme.colorScheme.onSurface,
                content = content
            )
        }
    }
}

private val settingsCatalog = ThemeCatalog(default = FuyaoStyle.MIUIX)
private val defaults = Appearance(style = FuyaoStyle.MIUIX, blur = true, systemFont = false, glass = true)

@Composable
private fun settingsStore(): android.content.SharedPreferences {
    val context = LocalContext.current
    // The crash log and clipboard editor are also available before first unlock.
    return remember(context) {
        val storage = if (context.userManager.isUserUnlocked) context else context.createDeviceProtectedStorageContext()
        storage.getSharedPreferences("app_theme", 0)
    }
}

/** System UI and preferences use the shared theme. The IME and its keycap preview
 * retain the selected keyboard skin and the existing renderer. */
@Composable
fun SettingsTheme(content: @Composable () -> Unit) {
    FuyaoAppearanceHost(settingsStore(), settingsCatalog, defaults) { _, _ ->
        LocalActivity.current?.window?.let { FuyaoSystemBars(it) }
        FuyaoGlassNavigation { content() }
    }
}

/** The installation form and an initialized keyboard expose the same settings. */
@Composable
internal fun KeyboardPreferences(root: @Composable SettingsScope.() -> Unit) {
    FuyaoSettings(settingsStore(), catalog = settingsCatalog, defaults = defaults,
        about = keyboardAbout(), root = root)
}

private fun Colors.withReadableRoles(): Colors {
    fun contrast(foreground: Color, background: Color): Float {
        val ink = foreground.compositeOver(background).luminance()
        val base = background.luminance()
        return (maxOf(ink, base) + .05f) / (minOf(ink, base) + .05f)
    }

    fun readable(color: Color, base: Color, other: Color = base, threshold: Float = 4.5f): Color {
        val target = if (contrast(Color.Black, base) > contrast(Color.White, base)) Color.Black else Color.White
        for (step in 0..20) {
            val ink = if (step == 0) color else lerp(color, target, step / 20f)
            if (contrast(ink, base) >= threshold && contrast(ink, other) >= threshold) return ink
        }
        return target
    }

    val accent = readable(primary, surfaceContainer, surface)
    val danger = readable(error, surfaceContainer, surface)
    return copy(
        primary = accent, onPrimary = readable(onPrimary, accent),
        error = danger, onError = readable(onError, danger),
        onSurface = readable(onSurface, surface),
        onSurfaceContainer = readable(onSurfaceContainer, surfaceContainer),
        onSurfaceVariantSummary = readable(onSurfaceVariantSummary, surfaceContainer, surface),
        onSurfaceVariantActions = readable(onSurfaceVariantActions, surfaceContainer, surface, 3f)
    )
}
