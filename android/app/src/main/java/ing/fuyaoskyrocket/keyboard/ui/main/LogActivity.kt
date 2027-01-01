/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import kotlinx.coroutines.CoroutineScope
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.ui.compose.PageNote
import ing.fuyaoskyrocket.keyboard.ui.compose.PrivateLazyPage
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsTheme
import ing.fuyaoskyrocket.keyboard.ui.compose.drawBehindSystemBars
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.lm.ModelLog
import ing.fuyaoskyrocket.keyboard.utils.crashEntries
import ing.fuyaoskyrocket.keyboard.utils.clipboardManager
import android.content.ClipData
import android.content.ClipDescription
import android.os.PersistableBundle
import ing.fuyaoskyrocket.keyboard.utils.Logcat
import ing.fuyaoskyrocket.keyboard.utils.iso8601UTCDateTime
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** System crash reports still open independently, outside a potentially broken settings task. */
class LogActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setRecentsScreenshotEnabled(false)
        drawBehindSystemBars()
        val saved = intent.getBooleanExtra(SAVED_CRASH, false)
        val crashed = !saved && intent.getBooleanExtra(FROM_CRASH, false)
        val live = !saved && !crashed
        setContent {
            SettingsTheme {
                Logs(live, crashed, intent.getStringExtra(CRASH_STACK_TRACE)) {
                    intent.removeExtra(CRASH_STACK_TRACE)
                    finish()
                }
            }
        }
    }

    // A singleTask entry may be reopened for a different log source.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    companion object {
        const val FROM_CRASH = "from_crash"
        const val SAVED_CRASH = "saved_crash"
        const val CRASH_STACK_TRACE = "crash_stack_trace"
    }
}

@Composable
internal fun KeyboardPage.LogPage() {
    val route = route<SettingsRoute.Log>()
    DisposableEffect(activity) {
        activity.setRecentsScreenshotEnabled(false)
        onDispose { activity.setRecentsScreenshotEnabled(true) }
    }
    Logs(route.live, crashed = false, crashTrace = null) { pop() }
}

@Composable
private fun Logs(live: Boolean, crashed: Boolean, crashTrace: String?, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember(context, live, crashTrace) { LogSession(context, scope, crashTrace, close) }
    LaunchedEffect(session) { session.readLogs(live) }
    session.Content(live, crashed)
}

private class LogSession(
    private val context: Context,
    private val scope: CoroutineScope,
    private val crashTrace: String?,
    private val close: () -> Unit,
) {
    private val lines = mutableStateListOf<String>()
    private var stream: Job? = null
    private var busy by mutableStateOf(false)
    private var readFailed by mutableStateOf(false)
    private var exportFailed by mutableStateOf(false)

    private fun exportLog() {
        if (busy || lines.isEmpty()) return
        busy = true
        scope.launch {
            try {
                val deviceInfo = ModelLog.export(emptyList())
                val snapshot = lines.toList()
                val fileName = "${context.packageName}-${iso8601UTCDateTime().replace(':', '_')}.txt"
                withContext(Dispatchers.IO) {
                    saveToDownloads(fileName, deviceInfo, snapshot.joinToString("\n"))
                }
                context.toast(R.string.log_saved_to_downloads)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                exportFailed = true
            } finally {
                busy = false
            }
        }
    }

    private fun copyLog(title: String) {
        val data = ClipData.newPlainText(title, ModelLog.export(lines.toList()))
        data.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        runCatching { context.clipboardManager.setPrimaryClip(data) }
            .onSuccess { context.toast(R.string.rime_log_copied) }
            .onFailure { context.toast(R.string.lm_copy_failed) }
    }

    fun readLogs(live: Boolean) {
        stream?.cancel()
        readFailed = false
        stream = scope.launch {
            if (!live) {
                val trace = crashTrace
                    ?: withContext(Dispatchers.IO) { KeyboardApplication.readCrashStackTrace() }
                if (trace != null) lines.addAll(crashEntries(trace))
                return@launch
            }
            val follow = AppPrefs.getInstance().internal.liveLog.getValue()
            lines.clear()
            Logcat.lines(follow).catch { readFailed = true }.collect {
                if (lines.size >= 12000) lines.removeRange(0, 500)
                lines.add(it)
            }
        }
    }

    private fun clearLogs(live: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                if (live) {
                    Logcat.clearLive()
                    lines.clear()
                    readLogs(live = true)
                } else {
                    check(withContext(Dispatchers.IO) { KeyboardApplication.clearCrashStackTrace() })
                    stream?.cancel()
                    lines.clear()
                    close()
                }
                context.toast(R.string.logs_cleared)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                context.toast(R.string.logs_clear_failed)
            } finally {
                busy = false
            }
        }
    }

    private fun saveToDownloads(fileName: String, deviceInfo: String, log: String) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/FuyaoKeyboard")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val downloads = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(downloads, values) ?: throw IOException(context.getString(R.string.log_save_failed))
        try {
            val stream = resolver.openOutputStream(uri) ?: throw IOException(context.getString(R.string.log_save_failed))
            stream.bufferedWriter().use { writer ->
                writer.write(deviceInfo)
                writer.write(log)
            }
            val completed = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            if (resolver.update(uri, completed, null, null) == 0) {
                throw IOException(context.getString(R.string.log_save_failed))
            }
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }

    @Composable
    fun Content(live: Boolean, crashed: Boolean) {
        var notice by rememberSaveable { mutableStateOf(crashed) }
        var confirm by remember { mutableStateOf(false) }
        val title = stringResource(if (live) R.string.real_time_logs else R.string.crash_logs)
        FuyaoScaffold(safeToRecord = false, topBar = {
            FuyaoTopAppBar(title, back = close, actions = {
                FuyaoToolbarAction(AppSymbol.Delete, stringResource(R.string.clear), { confirm = true },
                    enabled = !busy && lines.isNotEmpty())
                FuyaoToolbarAction(ImageVector.vectorResource(R.drawable.ic_ms_save),
                    stringResource(R.string.export), ::exportLog, enabled = lines.isNotEmpty() && !busy)
            })
        }) { padding ->
            val list = rememberLazyListState()
            PrivateLazyPage(padding.calculateTopPadding(), list, padding) {
                item {
                    val prefs = AppPrefs.getInstance().internal
                    rememberPreferenceRevision(prefs)
                    val recording = if (live) prefs.liveLog else prefs.crashLog
                    FuyaoSettingsGroup("") {
                        FuyaoSwitchPreference(stringResource(R.string.log_record, title), recording.getValue(), {
                            recording.setValue(it)
                            if (live) readLogs(true)
                        })
                        if (live) VerboseLogSwitch()
                        FuyaoOutlinedButton(stringResource(R.string.rime_copy),
                            { copyLog(title) }, enabled = lines.isNotEmpty() && !busy)
                    }
                }
                if (readFailed || lines.isEmpty()) item {
                    PageNote(stringResource(if (readFailed) R.string.logs_read_failed else R.string.logs_empty))
                }
                items(lines.size) { index -> LogLine(lines[index]) }
            }
        }
        FuyaoConfirmDialog(confirm, stringResource(R.string.logs_clear_title, title),
            stringResource(if (live) R.string.logs_clear_live else R.string.logs_clear_crash),
            stringResource(R.string.clear), stringResource(android.R.string.cancel),
            { confirm = false; clearLogs(live) }, { confirm = false })
        FuyaoDialog(visible = notice, title = stringResource(R.string.app_crash),
            message = stringResource(R.string.app_crash_message), confirmText = stringResource(android.R.string.ok),
            onConfirm = { notice = false }, onDismiss = { notice = false })
        FuyaoDialog(visible = exportFailed, title = stringResource(R.string.export),
            message = stringResource(R.string.log_save_failed), confirmText = stringResource(android.R.string.ok),
            onConfirm = { exportFailed = false }, onDismiss = { exportFailed = false })
    }
}

@Composable
internal fun LogLine(line: String) {
    val palette = AppUiTheme.palette
    val level = line.firstOrNull()?.takeIf { line.getOrNull(1) == '/' }
    val color = when (level) {
        'V', 'D' -> palette.muted
        'I' -> palette.accent
        'E', 'F' -> AppUiTheme.errorText
        else -> palette.foreground
    }
    SelectionContainer {
        FuyaoText(line, Modifier.padding(horizontal = AppUiTheme.spacing.contentInset, vertical = 2.dp),
            style = AppUiTheme.textStyles.metadata.copy(fontFamily = FontFamily.Monospace),
            color = color, fontWeight = if (level == 'W' || level == 'F') FontWeight.Bold else null)
    }
}
