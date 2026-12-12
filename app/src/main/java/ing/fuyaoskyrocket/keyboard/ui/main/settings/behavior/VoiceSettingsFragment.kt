// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import ing.fuyaoskyrocket.alwave.compose.CapsuleSpectrum
import ing.fuyaoskyrocket.alwave.view.CapsuleSpectrumView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.input.voice.*
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim
import kotlinx.coroutines.*
import top.yukonga.miuix.kmp.window.WindowDialog

class VoiceSettingsFragment : ComposeFragment(R.string.voice_input_title) {
    @Composable override fun Content() = VoicePage { navigateWithAnim(SettingsRoute.VoiceDiagnostics) }
}

class VoiceDiagnosticsFragment : ComposeFragment(R.string.voice_diagnostics) {
    @Composable override fun Content() = VoicePage()
}

@Composable
private fun VoicePreferences.rows(vararg fields: ManagedPreference<*>) {
    val ui = managedPreferencesUi.associateBy { it.key }
    ManagedSettings(this, fields.map { ui.getValue(it.key) })
}

@Composable
private fun VoicePage(diagnostics: (() -> Unit)? = null) {
    val context = LocalContext.current
    val prefs = voicePrefs
    val revision = rememberPreferenceRevision(prefs)
    val scope = rememberCoroutineScope()
    val engine by VoiceRuntime.status.collectAsState()
    val busy by VoiceRuntime.busy.collectAsState()
    var task by remember { mutableStateOf<Job?>(null) }
    var local by remember { mutableStateOf<Action?>(null) }
    var confirm by remember { mutableStateOf<Action?>(null) }
    var message by remember { mutableStateOf("") }
    var stage by remember { mutableStateOf(Stage.Checking) }
    var bytes by remember { mutableLongStateOf(0) }
    var start by remember { mutableLongStateOf(0) }
    var microphone by remember { mutableStateOf<Microphone?>(null) }
    var preview by remember { mutableStateOf<CapsuleSpectrumView?>(null) }
    var inventory by remember { mutableStateOf<Inventory?>(null) }
    var expanded by remember { mutableStateOf(false) }
    val free = local == null && busy == null
    val choice = prefs.choice()

    LaunchedEffect(busy, local, choice) {
        if (free) {
            try {
                inventory = withContext(Dispatchers.IO) { Inventory.read() }
            } catch (e: Exception) {
                message = context.problemLabel(e.problem(Problem.Storage))
            }
        }
    }
    DisposableEffect(prefs) {
        val listener = ManagedPreferenceProvider.OnChangeListener { key ->
            when (key) {
                prefs.device.key, prefs.normalize.key, prefs.language.key -> {
                    task?.cancel()
                    VoiceRuntime.release(Release.Switch, cancel = true)
                }
                prefs.retention.key, prefs.timeout.key -> VoiceRuntime.reschedule()
            }
        }
        prefs.registerOnChangeListener(listener)
        onDispose {
            task?.cancel()
            prefs.unregisterOnChangeListener(listener)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        if (local == Action.Microphone) task?.cancel()
    }

    fun launchAction(action: Action) {
        if (!free || task?.isActive == true) return
        val wave = preview
        if (action == Action.Microphone && !context.canRecord()) {
            context.requestVoicePermission()
            return
        }
        local = action
        message = ""
        stage = Stage.Checking
        start = now()
        bytes = 0
        task = scope.launch {
            val trace = Trace(action, choice, start)
            try {
                if (action == Action.Microphone) {
                    val mic = Microphone(context, checkNotNull(wave), trace)
                    microphone = mic
                    VoiceRuntime.exclusive(trace) {
                        mic.run(null, { stage = it }) { _, _ -> }
                    }
                } else {
                    var last = 0L
                    val sample = VoiceRuntime.manage(action, trace) { next, n ->
                        if (next != stage || n - last > 524288) {
                            stage = next
                            bytes = n
                            last = n
                        }
                    }
                    message = listOfNotNull(trace.record.fallback?.let { context.fallbackLabel(it) },
                        sample ?: context.resources.getStringArray(R.array.voice_stages)[Stage.Ready.ordinal]).joinToString("\n")
                }
            } catch (e: Exception) {
                message = context.problemLabel(e.problem(Problem.Storage))
            } finally {
                microphone = null
                local = null
            }
        }
    }

    @Composable fun command(id: Int, action: Action, enabled: Boolean = true, summary: String? = null) {
        SettingsAction(id, summary, enabled = free && enabled) {
            if (action in listOf(Action.Delete, Action.ClearCache, Action.ClearHistory)) confirm = action
            else launchAction(action)
        }
    }

    confirm?.let { action ->
        val (label, warning) = when (action) {
            Action.Delete -> R.string.voice_delete to R.string.voice_delete_warning
            Action.ClearHistory -> R.string.voice_erase to R.string.voice_erase_warning
            else -> R.string.voice_clear to R.string.voice_clear_warning
        }
        WindowDialog(show = true, title = stringResource(label), summary = stringResource(warning),
            onDismissRequest = { confirm = null }) {
            DialogButtons(stringResource(label), free, { confirm = null }, destructive = true) {
                confirm = null
                launchAction(action)
            }
        }
    }

    FuyaoScreen { insets ->
        Column(Modifier.fillMaxSize().settingsScroll().verticalScroll(rememberScrollState()).padding(insets)) {
            if (diagnostics != null) {
                SectionHeader(stringResource(R.string.voice_input_title))
                with(prefs) {
                    rows(language, normalize, autoCommit, continuous, detection, silence, threshold)
                    rows(device)
                }
            }
            val info = inventory
            if (local != null && local != Action.Microphone) {
                SettingsGroup {
                    ActiveTask(stage, start, bytes)
                    SettingsAction(android.R.string.cancel) { task?.cancel() }
                }
            } else if (message.isNotBlank()) {
                NoteText(message)
            }
            if (info != null) {
                if (diagnostics == null) {
                    SettingsGroup {
                        command(R.string.voice_probe, Action.Probe)
                        command(R.string.voice_test_load, Action.Load, info.prepared)
                        command(R.string.voice_test_asr, Action.Test, info.prepared, "JFK / PCM16 / 16 kHz")
                    }
                } else {
                    SectionHeader(stringResource(R.string.voice_model))
                    SettingsGroup {
                        InfoRow(MODEL, stringResource(if (info.prepared) R.string.voice_available else R.string.voice_absent))
                        NoteText(listOf(Language.Mandarin, Language.Cantonese, Language.English, Language.Japanese,
                            Language.Korean).joinToString(", ") { context.getString(it.stringRes) })
                        info.issue?.let { NoteText(context.problemLabel(it)) }
                        command(R.string.voice_prepare, Action.Prepare, choice.device != Device.Htp || (info.htp != null && info.hasRuntime),
                            if (info.download > 0) info.download.mib() else null)
                        command(if (info.cpu > 0) R.string.voice_update else R.string.voice_download, Action.Download,
                            summary = "ONNX / 228 MiB")
                        if (choice.device != Device.Cpu && info.htp != null && info.hasRuntime) {
                            command(if (info.original == 0L) R.string.voice_npu_reinstall else R.string.voice_rebuild, Action.Rebuild)
                        }
                        if (info.cache > 0) command(if (info.original == 0L) R.string.voice_npu_delete else R.string.voice_clear, Action.ClearCache)
                        if (info.cpu > 0) command(R.string.voice_delete, Action.Delete)
                    }
                }
                Storage(info)
                if (diagnostics != null) prefs.rows(prefs.retention, prefs.timeout)
                SettingsGroup {
                    InfoRow(stringResource(R.string.voice_loaded), stringResource(engine.backend?.stringRes ?: R.string.voice_unloaded))
                    IdleInfo(engine)
                    command(R.string.voice_release, Action.Release, engine.backend != null)
                }
            }
            SectionHeader(stringResource(R.string.voice_spectrum))
            if (diagnostics != null) with(prefs) {
                rows(spectrum, automatic, bands)
            }
            SettingsGroup {
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    val dp = maxWidth.value
                    val width = remember(revision) { prefs.width.getValue().coerceIn(1, 12) }
                    val gap = remember(revision) { prefs.gap.getValue().coerceIn(0, 12) }
                    val n = if (prefs.automatic.getValue())
                        ing.fuyaoskyrocket.alwave.core.SpectrumAnalyzer.recommendedBandCount(dp)
                    else prefs.bands.getValue().coerceIn(6, 36)
                    val color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurface
                    val testing = local == Action.Microphone
                    CapsuleSpectrum(Modifier.fillMaxWidth().height(prefs.height.getValue().coerceIn(24, 96).dp),
                        bandCount = n, paused = !testing, bind = { preview = it }, unbind = { preview = null }) {
                        this.color = color.toArgb()
                        style = ing.fuyaoskyrocket.alwave.geometry.CapsuleStyle(width.toFloat(), gap.toFloat())
                        animationEnabled = ing.fuyaoskyrocket.keyboard.input.KeyboardMotion.shouldAnimate()
                    }
                }
                if (local == Action.Microphone) {
                    SettingsAction(R.string.voice_stop) { microphone?.stop() }
                } else command(R.string.voice_test_mic, Action.Microphone, preview != null)
                if (diagnostics != null) {
                    SettingsAction(R.string.advanced) { expanded = !expanded }
                }
            }
            if (diagnostics != null) {
                if (expanded) {
                    with(prefs) { rows(width, gap, height, gain, attack, gate) }
                    SettingsGroup { SettingsAction(R.string.voice_reset_wave) { prefs.resetSpectrum() } }
                }
                SettingsGroup { SettingsAction(R.string.voice_diagnostics, enabled = free, onClick = diagnostics) }
            } else if (info != null) {
                val lines = remember(info, engine, choice) { context.diagnosticRows(info, engine) }
                SettingsGroup {
                    lines.forEach { (name, value) -> InfoRow(name, value, selectable = true) }
                    SettingsAction(R.string.voice_copy) {
                        val report = lines + context.metricRows(info.records)
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                            ClipData.newPlainText("SenseVoice", report.joinToString("\n") { "${it.first}  ${it.second}" }))
                    }
                    command(R.string.voice_erase, Action.ClearHistory, info.records.isNotEmpty())
                }
                History(info.records)
            }
        }
    }
}

@Composable private fun Storage(info: Inventory) {
    SettingsGroup {
        if (info.original > 0L) InfoRow("QNN / APK",
            "${info.original.mib()} (${stringResource(R.string.voice_bundle)})")
        InfoRow("CPU / ONNX", info.cpu.mib())
        InfoRow(stringResource(if (info.original == 0L) R.string.voice_npu_model else R.string.voice_cache), info.cache.mib())
        InfoRow(stringResource(R.string.voice_tokens), info.tokens.mib())
        InfoRow("Silero VAD", info.vad.mib())
        InfoRow(stringResource(R.string.voice_temp), info.temp.mib())
    }
}

@Composable private fun ActiveTask(stage: Stage, start: Long, bytes: Long) {
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(start) {
        while (isActive) {
            seconds = (elapsed(start) / 1000).toInt()
            delay(500)
        }
    }
    val title = LocalContext.current.resources.getStringArray(R.array.voice_stages)[stage.ordinal]
    val download = if (stage == Stage.Downloading) "  ${bytes.mib()}" else ""
    ProgressRow("$title  ${stringResource(R.string.voice_elapsed, seconds)}$download")
}

@Composable private fun IdleInfo(engine: EngineState) {
    if (engine.idle == 0L) return
    var tick by remember { mutableLongStateOf(now()) }
    LaunchedEffect(engine) {
        while (isActive) {
            tick = now()
            delay(1000)
        }
    }
    InfoRow(stringResource(R.string.voice_idle), "${((tick - engine.idle) / 1_000_000_000).coerceAtLeast(0)} s")
    if (engine.releaseAt > 0) InfoRow(stringResource(R.string.voice_remaining),
        "${((engine.releaseAt - tick) / 1_000_000_000).coerceAtLeast(0)} s")
}

@Composable private fun History(records: List<Performance>) {
    val context = LocalContext.current
    val modes = context.resources.getStringArray(R.array.voice_modes)
    SectionHeader(stringResource(R.string.voice_history))
    NoteText(stringResource(R.string.voice_summary))
    NoteText(stringResource(R.string.voice_rtf_note))
    val groups = records.groupBy { Triple(it.model, it.executed ?: it.initialized, it.startup) }
    groups.entries.reversed().forEach { (key, samples) ->
        val title = listOfNotNull(key.first, key.second?.let { stringResource(it.stringRes) },
            key.third?.let { modes[it.ordinal] }).joinToString(" / ")
        var show by remember(key) { mutableStateOf(samples.last() === records.last()) }
        SettingsGroup {
            InfoRow(title, samples.size.toString(), onClick = { show = !show })
            if (show) {
                samples.last().failure?.let { NoteText(context.problemLabel(it)) }
                context.metricRows(samples).forEach { (name, values) -> InfoRow(name, values, selectable = true) }
            }
        }
    }
}
