// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import androidx.compose.runtime.Composable
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute

@Composable
internal fun KeyboardPage.TypingSettingsPage() {
    ManagedPreferences(R.string.typing_settings) {
        val app = AppPrefs.getInstance()
        SettingsGroup {
            SettingsDestination(R.string.typing_feedback) { navigate(SettingsRoute.Feedback) }
        }
        with(app.keyboard) {
            Group(R.string.keys_group, expandKeypressArea, langSwitchKeyBehavior, focusChangeResetKeyboard)
            Group(R.string.shortcuts_group, swipeSymbolDirection, richThreshold, symbolThreshold,
                spaceSwipeMoveCursor, cursorThreshold, swipeDeleteByWord,
                spaceKeyLongPressBehavior, longPressDelay)
            Group(R.string.tab_toolbar, expandToolbarByDefault, toolbarNumRowOnPassword)
            Group(R.string.tab_candidates, inlineSuggestions)
        }
        app.candidates.PreferenceGroup(null, app.candidates.mode)
        KeyLearningSettings()
    }
}

@Composable
internal fun KeyboardPage.FeedbackSettingsPage() {
    ManagedPreferences(R.string.typing_feedback) {
        val prefs = AppPrefs.getInstance().keyboard
        prefs.Group(null, prefs.popupOnKeyPress)
        FeedbackOptions(prefs)
    }
}
