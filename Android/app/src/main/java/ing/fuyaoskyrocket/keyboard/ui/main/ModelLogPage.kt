// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main

import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import android.content.ClipDescription
import android.os.PersistableBundle
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.lm.ModelLog
import ing.fuyaoskyrocket.keyboard.lm.LogSource
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.utils.clipboardManager
import ing.fuyaoskyrocket.keyboard.utils.iso8601UTCDateTime
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun KeyboardPage.ModelLogPage() {
    val route = route<SettingsRoute.ModelLog>()
    val source = LogSource.valueOf(route.source)
    val title = stringResource(source.title)

    // Take a single immutable snapshot when the user has chosen the destination.
    val export = rememberLauncherForActivityResult(CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val app = KeyboardApplication.getInstance()
        val snapshot = source.buffer.lines.value
        if (snapshot.isEmpty()) return@rememberLauncherForActivityResult app.toast(R.string.logs_empty)
        app.coroutineScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val stream = checkNotNull(app.contentResolver.openOutputStream(uri, "wt"))
                    stream.bufferedWriter().use { it.write(ModelLog.export(snapshot)) }
                }
                app.toast(R.string.done)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                app.toast(R.string.log_save_failed)
            }
        }
    }

    fun copy(entries: List<String>) {
        val data = ClipData.newPlainText(title, ModelLog.export(entries))
        data.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        runCatching { activity.clipboardManager.setPrimaryClip(data) }
            .onSuccess { activity.toast(R.string.rime_log_copied) }
            .onFailure { activity.toast(R.string.lm_copy_failed) }
    }

    WithHeader(title) {
        val prefs = AppPrefs.getInstance().internal
        rememberPreferenceRevision(prefs)
        val enabled = source.preference.getValue()
        val entries by source.buffer.lines.collectAsStateWithLifecycle()
        val list = rememberLazyListState()
        var confirming by remember { mutableStateOf(false) }
        SettingsScaffold(scrollState = list, allowSampling = false, actions = {
            FuyaoToolbarAction(AppSymbol.Delete, stringResource(R.string.clear), { confirming = true }, enabled = entries.isNotEmpty())
        }) { padding ->
            PrivateLazyPage(padding.calculateTopPadding(), list, padding) {
                item {
                    FuyaoSettingsGroup("") {
                        val recordLabel = if (source == LogSource.Model) stringResource(R.string.lm_record)
                            else stringResource(R.string.log_record, title)
                        FuyaoSwitchPreference(recordLabel, enabled, source::setRecording,
                            summary = stringResource(R.string.lm_log_privacy))
                        if (enabled && source == LogSource.Model) NoteText(stringResource(R.string.lm_log_action))
                    }
                }
                item {
                    SectionHeader(stringResource(R.string.lm_log_count, entries.size))
                    Row(Modifier.fillMaxWidth().padding(horizontal = AppUiTheme.spacing.contentInset, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FuyaoOutlinedButton(stringResource(R.string.rime_copy), { copy(entries) },
                            Modifier.weight(1f), enabled = entries.isNotEmpty())
                        FuyaoButton(stringResource(R.string.lm_log_export), {
                            val name = "FuyaoKeyboard-${source.name}-${iso8601UTCDateTime().replace(':', '_')}.txt"
                            runCatching { export.launch(name) }.onFailure { activity.toast(R.string.log_save_failed) }
                        }, Modifier.weight(1f), enabled = entries.isNotEmpty())
                    }
                }
                if (entries.isEmpty()) item { PageNote(stringResource(R.string.logs_empty)) }
                // Newest first on screen. Exports retain chronological order.
                val snapshot = entries
                items(snapshot.size) { index -> LogLine(snapshot[snapshot.lastIndex - index]) }
            }
        }
        FuyaoConfirmDialog(confirming, stringResource(R.string.logs_clear_title, title),
            stringResource(R.string.lm_log_clear_hint), stringResource(R.string.clear),
            stringResource(android.R.string.cancel), {
                confirming = false
                source.buffer.clear()
                activity.toast(R.string.logs_cleared)
            }, { confirming = false })
    }
}
