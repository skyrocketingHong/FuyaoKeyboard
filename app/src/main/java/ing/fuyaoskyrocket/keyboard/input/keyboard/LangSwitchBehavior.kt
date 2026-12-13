/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum

enum class LangSwitchBehavior(override val stringRes: Int) : ManagedPreferenceEnum {
    ToggleActivate(R.string.rime_toggle_ascii),
    NextInputMethodApp(R.string.lang_switch_behavior_next_ime_app);
}

internal fun defaultLanguageKey(skin: String?) = skin == "Apple" || skin == "Classic"

internal fun appleSpaceWidth(visible: Boolean) = if (visible) .3f else .4f
