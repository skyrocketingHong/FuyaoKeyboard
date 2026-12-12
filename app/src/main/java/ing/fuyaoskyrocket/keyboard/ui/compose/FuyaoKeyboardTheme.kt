/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.compose

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import androidx.compose.ui.platform.LocalContext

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
    MaterialTheme(colorScheme = colorScheme, shapes = keyboardShapes) {
        MiuixTheme(controller = controller, content = content)
    }
}
