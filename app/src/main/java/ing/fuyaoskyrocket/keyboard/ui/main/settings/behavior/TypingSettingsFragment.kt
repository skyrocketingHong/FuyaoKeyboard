// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.runtime.Composable
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim

class TypingSettingsFragment : ComposeFragment(R.string.typing_settings) {
    @Composable override fun Content() {
        val app = AppPrefs.getInstance()
        SettingsScreen {
            SettingsGroup {
                rememberPreferenceRevision(app.keyboard)
                SettingsDestination(R.string.lm_mode, getString(app.keyboard.inputModel.getValue().stringRes)) {
                    navigateWithAnim(SettingsRoute.InputModel)
                }
            }
            with(app.keyboard) {
                Group(R.string.keys_group, expandKeypressArea, langSwitchKeyBehavior, focusChangeResetKeyboard)
                Group(R.string.shortcuts_group, swipeSymbolDirection, richThreshold, symbolThreshold,
                    spaceSwipeMoveCursor, cursorThreshold,
                    spaceKeyLongPressBehavior, longPressDelay)
                Group(R.string.tab_toolbar, expandToolbarByDefault, toolbarNumRowOnPassword)
                Group(R.string.tab_candidates, inlineSuggestions)
            }
            val candidates = app.candidates
            ManagedSettings(candidates, candidates.managedPreferencesUi.filter { it.key == candidates.mode.key })
            SettingsGroup {
                SettingsDestination(R.string.typing_feedback) { navigateWithAnim(SettingsRoute.Feedback) }
            }
        }
    }

    override fun onStop() {
        AppPrefs.getInstance().syncToDeviceEncryptedStorage()
        super.onStop()
    }
}

class FeedbackSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().keyboard) {
    @Composable override fun Preferences() {
        val prefs = AppPrefs.getInstance().keyboard
        prefs.Group(null, prefs.popupOnKeyPress)
        FeedbackOptions(prefs)
    }
}
