/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.data.prefs

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.LifecycleStartEffect
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScreen
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage

@Composable
internal fun KeyboardPage.ManagedPreferences(@StringRes title: Int, content: @Composable () -> Unit) {
    LifecycleStartEffect(Unit) {
        onStopOrDispose { AppPrefs.getInstance().syncToDeviceEncryptedStorage() }
    }
    WithHeader(title) { SettingsScreen { content() } }
}
