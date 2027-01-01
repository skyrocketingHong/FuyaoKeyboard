/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.status

import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction

internal enum class QuickSection(@StringRes val label: Int) {
    Settings(R.string.toolbar_settings), Tools(R.string.settings_tools), Rime(R.string.rime_title)
}

internal val ToolbarAction.quickSection: QuickSection
    get() = when (this) {
        ToolbarAction.Palette, ToolbarAction.Settings, ToolbarAction.Model, ToolbarAction.Landscape -> QuickSection.Settings
        ToolbarAction.Rime, ToolbarAction.Schema, ToolbarAction.Ascii, ToolbarAction.Reload,
        ToolbarAction.Deploy, ToolbarAction.Sync -> QuickSection.Rime
        else -> if (option != null) QuickSection.Rime else QuickSection.Tools
    }

/** The drawer keeps the original restricted-editor allowlist, including when more tools are added. */
internal fun ToolbarAction.allowedInQuickSettings(editorAllowed: Boolean, canConvert: Boolean) = when (this) {
    ToolbarAction.Palette, ToolbarAction.Settings, ToolbarAction.Status, ToolbarAction.Landscape,
    ToolbarAction.Emoji, ToolbarAction.Symbols, ToolbarAction.Emoticons, ToolbarAction.InputMethod,
    ToolbarAction.Rime -> true
    ToolbarAction.Convert -> editorAllowed && canConvert
    else -> editorAllowed
}

/** Keep the full preference label available to accessibility even for a compact caption. */
internal class StatusAreaEntry(
    val label: String,
    @DrawableRes val icon: Int,
    val description: String = label,
    val symbol: String? = null,
    val checked: Boolean? = null,
    val select: (View) -> Unit
)
