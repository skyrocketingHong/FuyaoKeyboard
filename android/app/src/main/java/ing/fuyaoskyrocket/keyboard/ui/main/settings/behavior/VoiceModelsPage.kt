// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.ui.component.FuyaoIconButton
import android.os.Build
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import ing.fuyaoskyrocket.ui.component.FuyaoIcon
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDestination
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.input.voice.*
import ing.fuyaoskyrocket.keyboard.ui.compose.*

@Composable
internal fun KeyboardPage.VoiceModelsPage() {
    val tools = viewModel<VoiceTools>()

    WithHeader(R.string.voice_models) {
        tools.Page { info, free ->
            val selected = voicePrefs.device.getValue()
            val universal = info.original > 0
            val supported = info.hasRuntime && info.htp != null
            val npu = choose(selected, !supported) == Device.Htp
            val cpuInstalled = info.cpu == CPU_BYTES
            val needNpu = !info.validCache || info.issue != null
            val setup = !info.prepared && (!npu || supported)
            SectionHeader(MODEL)
            SettingsGroup {
                InfoRow(stringResource(R.string.voice_backend), stringResource(selected.stringRes))
                InfoRow(stringResource(R.string.voice_install_status),
                    stringResource(if (info.prepared) R.string.voice_available else R.string.voice_absent))
                info.records.lastOrNull { it.executed != null }?.executed?.let {
                    InfoRow(stringResource(R.string.settings_last_voice_device), stringResource(it.stringRes))
                }
                if (selected != Device.Cpu) info.issue?.let { NoteText(LocalContext.current.problemLabel(it)) }
                if (setup) {
                    if (info.download > 0) NoteText(stringResource(R.string.voice_download_size, info.download.mib()))
                    val label = when {
                        npu && needNpu && !universal -> R.string.voice_npu_install
                        !npu && !cpuInstalled -> R.string.voice_download
                        else -> R.string.voice_prepare
                    }
                    VoiceButton(label, free, primary = true) { tools.run(Action.Prepare) }
                }
            }

            if (supported || info.cache > 0 || universal) {
                SectionHeader(stringResource(R.string.voice_npu_model)) {
                    if (info.cache > 0) DeleteButton(if (universal) R.string.voice_clear else R.string.voice_npu_delete,
                        free) { tools.confirm = Action.ClearCache }
                }
                SettingsGroup {
                    if (universal) {
                        InfoRow(stringResource(R.string.voice_bundle), info.original.mib())
                    } else {
                        InfoRow(stringResource(R.string.voice_delivery),
                            stringResource(R.string.voice_chip_download, Build.SOC_MODEL))
                    }
                    InfoRow(stringResource(if (universal) R.string.voice_cache else R.string.voice_npu_model),
                        if (info.cache == 0L) stringResource(R.string.voice_absent) else info.cache.mib())
                    if (supported && !(setup && npu) && selected != Device.Cpu) {
                        val label = when {
                            universal -> R.string.voice_rebuild
                            info.cache > 0 -> R.string.voice_npu_reinstall
                            else -> R.string.voice_npu_install
                        }
                        VoiceButton(label, free) { tools.run(Action.Rebuild) }
                    }
                }
            }

            SectionHeader(stringResource(R.string.voice_cpu_model)) {
                if (info.cpu > 0) DeleteButton(R.string.voice_delete, free) { tools.confirm = Action.Delete }
            }
            SettingsGroup {
                InfoRow("ONNX Runtime", if (cpuInstalled) info.cpu.mib() else stringResource(R.string.voice_absent))
                if (!(setup && !npu && !cpuInstalled)) {
                    if (!cpuInstalled) NoteText(stringResource(R.string.voice_download_size, CPU_BYTES.mib()))
                    VoiceButton(if (cpuInstalled) R.string.voice_cpu_refresh else R.string.voice_download, free) {
                        tools.run(Action.Download)
                    }
                }
            }
            SettingsGroup {
                SettingsDestination(R.string.export_user_data, enabled = free) {
                    navigate(SettingsRoute.Backup(SettingsRoute.BackupSource.Voice))
                }
            }
            SectionHeader(stringResource(R.string.voice_shared_data))
            SettingsGroup {
                InfoRow(stringResource(R.string.voice_tokens), info.tokens.mib())
                InfoRow("Silero VAD", info.vad.mib())
                if (info.temp > 0) InfoRow(stringResource(R.string.voice_temp), info.temp.mib())
            }
            tools.Memory(free)
        }
    }
}

@Composable
internal fun DeleteButton(label: Int, enabled: Boolean, click: () -> Unit) {
    FuyaoIconButton(onClick = click, enabled = enabled, modifier = Modifier.size(48.dp)) {
        FuyaoIcon(ImageVector.vectorResource(R.drawable.ic_ms_delete), stringResource(label), Modifier.size(22.dp))
    }
}
