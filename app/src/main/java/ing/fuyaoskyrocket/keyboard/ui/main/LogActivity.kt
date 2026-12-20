/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import android.content.ContentValues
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
import androidx.lifecycle.lifecycleScope
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.privatePageEdge
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsTheme
import ing.fuyaoskyrocket.keyboard.ui.compose.drawBehindSystemBars
import ing.fuyaoskyrocket.keyboard.utils.DeviceInfo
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

class LogActivity : ComponentActivity() {
    private val lines = mutableStateListOf<String>()
    private var stream: Job? = null
    private var busy by mutableStateOf(false)
    private var readFailed by mutableStateOf(false)
    private var exportFailed by mutableStateOf(false)

    private fun exportLog() {
        if (busy || lines.isEmpty()) return
        busy = true
        lifecycleScope.launch {
            try {
                val deviceInfo = DeviceInfo.get(this@LogActivity)
                val snapshot = lines.toList()
                val fileName = "$packageName-${iso8601UTCDateTime().replace(':', '_')}.txt"
                withContext(Dispatchers.IO) {
                    saveToDownloads(fileName, deviceInfo, snapshot.joinToString("\n"))
                }
                toast(R.string.log_saved_to_downloads)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                exportFailed = true
            } finally {
                busy = false
            }
        }
    }

    private fun readLogs(live: Boolean, crashed: Boolean) {
        stream?.cancel()
        readFailed = false
        stream = lifecycleScope.launch {
            if (!live) {
                val trace = intent.getStringExtra(CRASH_STACK_TRACE)
                    ?: withContext(Dispatchers.IO) { KeyboardApplication.readCrashStackTrace() }
                if (trace != null) lines.addAll(trace.lines()) else readFailed = true
                if (!crashed) return@launch
            }
            val previous = if (crashed) {
                KeyboardApplication.getLastPid()?.takeIf { it > 0 } ?: return@launch
            } else null
            Logcat.lines(previous).catch { readFailed = true }.collect {
                if (live && lines.size >= 12000) lines.removeRange(0, 500)
                lines.add(it)
            }
        }
    }

    private fun clearLogs(live: Boolean) {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            try {
                if (live) {
                    Logcat.clearLive()
                    lines.clear()
                    readLogs(live = true, crashed = false)
                } else {
                    check(withContext(Dispatchers.IO) { KeyboardApplication.clearCrashStackTrace() })
                    stream?.cancel()
                    intent.removeExtra(CRASH_STACK_TRACE)
                    lines.clear()
                    finish()
                }
                toast(R.string.logs_cleared)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                toast(R.string.logs_clear_failed)
            } finally {
                busy = false
            }
        }
    }

    private fun saveToDownloads(fileName: String, deviceInfo: String, log: String) {
        val resolver = contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/FuyaoKeyboard")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val downloads = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(downloads, values) ?: throw IOException(getString(R.string.log_save_failed))
        try {
            val stream = resolver.openOutputStream(uri) ?: throw IOException(getString(R.string.log_save_failed))
            stream.bufferedWriter().use { writer ->
                writer.write(deviceInfo)
                writer.write(log)
            }
            val completed = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            if (resolver.update(uri, completed, null, null) == 0) {
                throw IOException(getString(R.string.log_save_failed))
            }
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setRecentsScreenshotEnabled(false)
        drawBehindSystemBars()
        val saved = intent.getBooleanExtra(SAVED_CRASH, false)
        val crashed = !saved && intent.getBooleanExtra(FROM_CRASH, false)
        val live = !saved && !crashed
        setContent {
            SettingsTheme {
                var notice by rememberSaveable { mutableStateOf(crashed) }
                var confirm by remember { mutableStateOf(false) }
                val title = stringResource(if (live) R.string.real_time_logs else R.string.crash_logs)
                FuyaoScaffold(safeToRecord = false, topBar = {
                    FuyaoTopAppBar(title, back = { finish() }, actions = {
                        FuyaoTextButton(stringResource(R.string.clear), { confirm = true },
                            enabled = !busy && (lines.isNotEmpty() || !live))
                        FuyaoToolbarAction(ImageVector.vectorResource(R.drawable.ic_ms_save),
                            stringResource(R.string.export), ::exportLog, enabled = lines.isNotEmpty() && !busy)
                    })
                }) { padding ->
                    val list = rememberLazyListState()
                    val edge = Modifier.privatePageEdge(padding.calculateTopPadding()) {
                        if (list.firstVisibleItemIndex > 0) Float.MAX_VALUE else list.firstVisibleItemScrollOffset.toFloat()
                    }
                    FuyaoLazyPage(modifier = edge, state = list, padding = padding, safe = false) {
                        if (live) item { FuyaoSettingsGroup("") { VerboseLogSwitch() } }
                        if (readFailed || lines.isEmpty()) item {
                            NoteText(stringResource(if (readFailed) R.string.logs_read_failed else R.string.logs_empty))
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
        readLogs(live, crashed)
    }

    // A singleTask entry may be reopened for a different log source.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    override fun onDestroy() {
        stream?.cancel()
        super.onDestroy()
    }

    companion object {
        const val FROM_CRASH = "from_crash"
        const val SAVED_CRASH = "saved_crash"
        const val CRASH_STACK_TRACE = "crash_stack_trace"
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
