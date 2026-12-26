/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.ui.AppIconOption

internal object KeyboardLauncherAliases {
    const val Default = "ing.fuyaoskyrocket.keyboard.ui.main.LauncherDefault"
    const val Emerald = "ing.fuyaoskyrocket.keyboard.ui.main.LauncherEmerald"
    const val Obsidian = "ing.fuyaoskyrocket.keyboard.ui.main.LauncherObsidian"
    const val Monet = "ing.fuyaoskyrocket.keyboard.ui.main.LauncherMonet"
    const val Classic = "ing.fuyaoskyrocket.keyboard.ui.main.LauncherClassic"

    val all = listOf(Default, Emerald, Obsidian, Monet, Classic)
}

@Composable
internal fun keyboardAppIcons(): List<AppIconOption> = listOf(
    AppIconOption(
        id = "pbt",
        aliasName = KeyboardLauncherAliases.Default,
        label = stringResource(R.string.app_icon_pbt_label),
        previewRes = R.mipmap.ic_launcher,
        summary = stringResource(R.string.app_icon_pbt_summary),
        isDefault = true,
    ),
    AppIconOption(
        id = "emerald",
        aliasName = KeyboardLauncherAliases.Emerald,
        label = stringResource(R.string.app_icon_emerald_label),
        previewRes = R.mipmap.ic_launcher_emerald,
        summary = stringResource(R.string.app_icon_emerald_summary),
    ),
    AppIconOption(
        id = "obsidian",
        aliasName = KeyboardLauncherAliases.Obsidian,
        label = stringResource(R.string.app_icon_obsidian_label),
        previewRes = R.mipmap.ic_launcher_obsidian,
        summary = stringResource(R.string.app_icon_obsidian_summary),
    ),
    AppIconOption(
        id = "monet",
        aliasName = KeyboardLauncherAliases.Monet,
        label = stringResource(R.string.app_icon_monet_label),
        previewRes = R.mipmap.ic_launcher_monet,
        summary = stringResource(R.string.app_icon_monet_summary),
    ),
    AppIconOption(
        id = "classic",
        aliasName = KeyboardLauncherAliases.Classic,
        label = stringResource(R.string.app_icon_classic_label),
        previewRes = R.mipmap.ic_launcher_classic,
        summary = stringResource(R.string.app_icon_classic_summary),
    ),
)
