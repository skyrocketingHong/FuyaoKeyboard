/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.data.theme

import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceUi

class ManagedThemePreferenceUi(
    @StringRes
    val title: Int,
    key: String,
    enableUiOn: (() -> Boolean)? = null
) : ManagedPreferenceUi(key, enableUiOn)
