// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.ui.component.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.input.voice.*
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute

@Composable
internal fun KeyboardPage.VoiceSettingsPage() {
    WithHeader(R.string.voice_input_title) {
        val prefs = voicePrefs
        rememberPreferenceRevision(prefs)
        DisposableEffect(prefs) {
            val change = ManagedPreferenceProvider.OnChangeListener { key ->
                when (key) {
                    prefs.device.key, prefs.normalize.key, prefs.language.key ->
                        VoiceRuntime.release(Release.Switch, cancel = true)
                    prefs.retention.key, prefs.timeout.key -> VoiceRuntime.reschedule()
                }
            }
            prefs.registerOnChangeListener(change)
            onDispose { prefs.unregisterOnChangeListener(change) }
        }
        SettingsScreen {
            with(prefs) {
                FuyaoSettingsGroup(stringResource(R.string.voice_inference)) {
                    SettingsDestination(R.string.voice_models, MODEL) { navigate(SettingsRoute.VoiceModels) }
                    FuyaoChoicePreference(
                        title = stringResource(R.string.voice_backend),
                        items = Device.entries.map { stringResource(it.stringRes) },
                        selectedIndex = device.getValue().ordinal,
                        onSelectedIndexChange = { device.setValue(Device.entries[it]) }
                    )
                    val current by VoiceRuntime.status.collectAsState()
                    current.backend?.let {
                        InfoRow(stringResource(R.string.voice_loaded), stringResource(it.stringRes))
                    }
                }
                FuyaoSettingsGroup(stringResource(R.string.voice_dictation)) {
                    FuyaoChoicePreference(
                        title = stringResource(R.string.voice_language),
                        options = Language.entries.map { AppPreferenceOption(it, stringResource(it.stringRes)) },
                        selected = language.getValue(),
                        optionLeading = {
                            if (it == Language.Auto) FuyaoIcon(ImageVector.vectorResource(R.drawable.ic_ms_language), null)
                            else FuyaoLocaleBadge(it.code, preferRegion = true, showRegionFlags = true)
                        },
                        onSelected = { next, _ -> language.setValue(next) }
                    )
                    FuyaoChoicePreference(
                        title = stringResource(R.string.voice_insert_mode),
                        items = insertModes.map { stringResource(it) },
                        selectedIndex = insertModeIndex,
                        onSelectedIndexChange = ::setInsertMode
                    )
                    FuyaoSwitchPreference(title = stringResource(R.string.voice_itn),
                        checked = normalize.getValue(), onChange = normalize::setValue)
                    FuyaoSwitchPreference(title = stringResource(R.string.voice_continuous),
                        checked = continuous.getValue(), onChange = continuous::setValue)
                }
                PreferenceGroup(R.string.voice_speech_segments, detection, silence, threshold)
                PreferenceGroup(R.string.voice_memory_group, retention, timeout)
            }
        }
    }
}
