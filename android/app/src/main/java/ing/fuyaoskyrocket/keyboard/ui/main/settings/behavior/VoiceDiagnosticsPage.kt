// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.ui.component.*
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDestination
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.input.voice.*
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute

@Composable
internal fun KeyboardPage.VoiceDiagnosticsPage() {
    val tools = viewModel<VoiceTools>()

    WithHeader(R.string.voice_diagnostics) {
        tools.Page { info, free ->
            val context = LocalContext.current
            val state by VoiceRuntime.status.collectAsState()
            val locale = LocalConfiguration.current.locales[0]
            val lines = remember(info, state, locale) { context.diagnosticRows(info, state) }
            SectionHeader(stringResource(R.string.voice_run_tests))
            SettingsGroup {
                if (!info.prepared) {
                    SettingsDestination(R.string.voice_models, stringResource(R.string.voice_absent), enabled = free) {
                        navigate(SettingsRoute.VoiceModels)
                    }
                } else {
                    VoiceButton(R.string.voice_test_load, free) { tools.run(Action.Load) }
                    VoiceButton(R.string.voice_test_asr, free, primary = true) { tools.run(Action.Test) }
                    NoteText(stringResource(R.string.voice_reference_clip))
                }
                tools.sample?.let {
                    FuyaoPreference(title = stringResource(R.string.voice_test_result),
                        summary = it.ifBlank { context.problemLabel(Problem.NoSpeech) })
                }
                VoiceButton(R.string.voice_probe, free) { tools.run(Action.Probe) }
                tools.completed?.takeIf { it.action == Action.Probe || it.action == Action.Load }?.let { receipt ->
                    val ms = receipt.values[Metric.EngineReady]
                    val result = receipt.initialized?.let { context.getString(it.stringRes) }
                        ?: info.issue?.let(context::problemLabel) ?: stringResource(R.string.voice_absent)
                    InfoRow(stringResource(R.string.voice_install_status),
                        if (ms == null) result else "$result (${ms.toLong()} ms)")
                }
            }
            SectionHeader(stringResource(R.string.voice_device_info))
            SettingsGroup {
                lines.forEach { (name, value) -> InfoRow(name, value, selectable = true) }
                VoiceButton(R.string.voice_copy, true) {
                    val data = lines + listOf(context.getString(R.string.voice_history) to context.getString(R.string.voice_summary)) +
                        context.metricRows(info.records)
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                        ClipData.newPlainText("SenseVoice", data.joinToString("\n") { "${it.first}  ${it.second}" }))
                }
            }
            tools.Memory(free)
            SectionHeader(stringResource(R.string.voice_history)) {
                if (info.records.isNotEmpty()) DeleteButton(R.string.voice_erase, free) { tools.confirm = Action.ClearHistory }
            }
            if (info.records.isEmpty()) PageNote(stringResource(R.string.voice_summary_empty))
            else History(info.records)
        }
    }
}

@Composable
private fun History(records: List<Performance>) {
    val context = LocalContext.current
    val modes = context.resources.getStringArray(R.array.voice_modes)
    val groups = remember(records) {
        records.asReversed().groupBy { sample ->
            val device = sample.executed ?: sample.initialized ?: sample.requested.takeUnless { sample.action == Action.Microphone }
            Triple(sample.model, device, sample.startup)
        }
    }
    var group by remember(groups) { mutableIntStateOf(0) }
    var statistic by rememberSaveable { mutableIntStateOf(0) }
    val names = groups.keys.map { key ->
        listOfNotNull(key.second?.let { stringResource(it.stringRes) } ?: stringResource(R.string.voice_test_mic),
            key.third?.let { modes[it.ordinal] }).joinToString(" / ")
    }
    val samples = groups.values.elementAt(group).asReversed()
    val rows = remember(samples, statistic, LocalConfiguration.current.locales[0]) { context.metricRows(samples, statistic) }
    SettingsGroup {
        FuyaoChoicePreference(title = stringResource(R.string.voice_metric_group),
            items = names, selectedIndex = group, onSelectedIndexChange = { group = it })
        FuyaoChoicePreference(title = stringResource(R.string.voice_metric_type),
            items = listOf(R.string.voice_latest, R.string.voice_mean, R.string.voice_median, R.string.voice_p95,
                R.string.voice_count).map { stringResource(it) },
            selectedIndex = statistic, onSelectedIndexChange = { statistic = it })
        samples.last().failure?.let { NoteText(context.problemLabel(it)) }
        rows.forEach { (name, value) -> InfoRow(name, value, selectable = true) }
    }
    PageNote(stringResource(R.string.voice_rtf_note))
}
