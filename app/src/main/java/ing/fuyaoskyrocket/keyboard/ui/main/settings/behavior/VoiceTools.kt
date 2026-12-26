// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import ing.fuyaoskyrocket.ui.component.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.input.voice.*
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import kotlinx.coroutines.*

/** Retains an explicit preparation or diagnostic operation across configuration changes. */
internal class VoiceTools : ViewModel() {
    var task by mutableStateOf<Action?>(null)
        private set
    var confirm by mutableStateOf<Action?>(null)
    var sample by mutableStateOf<String?>(null)
        private set
    var completed by mutableStateOf<Performance?>(null)
        private set
    var failure by mutableStateOf<Problem?>(null)
        private set
    var fallback by mutableStateOf<Problem?>(null)
        private set
    var stage by mutableStateOf(Stage.Checking)
        private set
    var bytes by mutableLongStateOf(0)
        private set
    var start = 0L
        private set
    private var job: Job? = null

    fun cancel() = job?.cancel()

    fun run(action: Action) {
        if (task != null || VoiceRuntime.busy.value != null) return
        task = action
        completed = null
        failure = null
        fallback = null
        sample = null
        stage = Stage.Checking
        start = now()
        bytes = 0
        job = viewModelScope.launch {
            val trace = Trace(action, voicePrefs.choice(), start)
            try {
                sample = VoiceRuntime.manage(action, trace) { next, n ->
                    if (next != stage || n - bytes > 524288) {
                        stage = next
                        bytes = n
                    }
                }
                completed = trace.record
                fallback = trace.record.fallback
            } catch (e: Exception) {
                failure = e.problem(Problem.Storage)
            } finally {
                task = null
            }
        }
    }
}

@Composable
internal fun VoiceTools.Page(content: @Composable ColumnScope.(Inventory, Boolean) -> Unit) {
    val busy by VoiceRuntime.busy.collectAsState()
    var inventory by remember { mutableStateOf<Inventory?>(null) }
    var readError by remember { mutableStateOf<Problem?>(null) }
    LaunchedEffect(busy, task, completed) {
        if (busy == null && task == null) {
            try {
                inventory = withContext(Dispatchers.IO) { Inventory.read() }
                readError = null
            } catch (e: Exception) {
                readError = e.problem(Problem.Storage)
            }
        }
    }
    val context = LocalContext.current
    val free = task == null && busy == null
    SettingsScreen {
        val info = inventory
        val error = readError ?: failure
        when {
            error != null -> PageNote(context.problemLabel(error))
            fallback != null -> PageNote(context.fallbackLabel(checkNotNull(fallback)))
            !free && task == null -> PageNote(context.problemLabel(Problem.Busy))
            info == null -> PageProgress(stringResource(R.string.loading))
        }
        if (info != null) content(info, free)
    }
    if (task != null) {
        var seconds by remember(start) { mutableIntStateOf(0) }
        LaunchedEffect(start) {
            while (isActive) {
                seconds = (elapsed(start) / 1000).toInt()
                delay(500)
            }
        }
        val stageName = context.resources.getStringArray(R.array.voice_stages)[stage.ordinal]
        val amount = if (stage == Stage.Downloading) "  ${bytes.mib()}" else ""
        FuyaoDialog(show = true, title = stageName, onDismissRequest = { cancel() }) {
            ProgressRow(stringResource(R.string.voice_elapsed, seconds) + amount)
            FuyaoTextButton(stringResource(android.R.string.cancel), onClick = { cancel() }, modifier = Modifier.fillMaxWidth())
        }
    }
    confirm?.let { action ->
        val (label, warning) = when (action) {
            Action.Delete -> R.string.voice_delete to R.string.voice_delete_warning
            Action.ClearCache -> if (inventory?.original == 0L) {
                R.string.voice_npu_delete to R.string.voice_npu_delete_warning
            } else R.string.voice_clear to R.string.voice_clear_warning
            else -> R.string.voice_erase to R.string.voice_erase_warning
        }
        FuyaoDialog(show = true, title = stringResource(label), summary = stringResource(warning),
            onDismissRequest = { confirm = null }) {
            DialogButtons(stringResource(label), free, { confirm = null }, destructive = true) {
                confirm = null
                run(action)
            }
        }
    }
}

@Composable
internal fun VoiceButton(label: Int, enabled: Boolean, primary: Boolean = false, action: () -> Unit) {
    if (primary) {
        FuyaoButton(stringResource(label), action,
            Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(horizontal = 16.dp, vertical = 8.dp), enabled)
    } else SettingsAction(label, enabled, onClick = action)
}

@Composable
internal fun VoiceTools.Memory(free: Boolean) {
    val engine by VoiceRuntime.status.collectAsState()
    SectionHeader(stringResource(R.string.voice_memory_group))
    SettingsGroup {
        InfoRow(stringResource(R.string.voice_loaded), stringResource(engine.backend?.stringRes ?: R.string.voice_unloaded))
        if (engine.idle != 0L) {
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
        if (engine.backend != null) VoiceButton(R.string.voice_release, free) { run(Action.Release) }
    }
}
