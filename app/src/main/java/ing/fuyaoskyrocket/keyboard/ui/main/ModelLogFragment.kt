// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main

import android.content.ClipData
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
import ing.fuyaoskyrocket.keyboard.input.privatePageEdge
import ing.fuyaoskyrocket.keyboard.lm.ModelLog
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.clipboardManager
import ing.fuyaoskyrocket.keyboard.utils.iso8601UTCDateTime
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ModelLogFragment : ComposeFragment(R.string.lm_log) {
    // Take a single immutable snapshot when the user has chosen the destination.
    private val export = registerForActivityResult(CreateDocument("text/plain")) { uri ->
        if (uri == null) return@registerForActivityResult
        val app = KeyboardApplication.getInstance()
        val snapshot = ModelLog.lines.value
        if (snapshot.isEmpty()) return@registerForActivityResult app.toast(R.string.logs_empty)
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

    private fun copy(entries: List<String>) {
        val context = requireContext()
        val data = ClipData.newPlainText(getString(R.string.lm_log), ModelLog.export(entries))
        data.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        runCatching { context.clipboardManager.setPrimaryClip(data) }
            .onSuccess { context.toast(R.string.rime_log_copied) }
            .onFailure { context.toast(R.string.lm_copy_failed) }
    }

    @Composable override fun Content() {
        val prefs = AppPrefs.getInstance().internal
        rememberPreferenceRevision(prefs)
        val enabled = prefs.modelLog.getValue()
        val entries by ModelLog.lines.collectAsStateWithLifecycle()
        val list = rememberLazyListState()
        var confirming by remember { mutableStateOf(false) }
        val title = stringResource(R.string.lm_log)
        SettingsScaffold(scrollState = list, allowSampling = false, actions = {
            FuyaoTextButton(stringResource(R.string.clear), { confirming = true }, enabled = entries.isNotEmpty())
        }) { padding ->
            val edge = Modifier.privatePageEdge(padding.calculateTopPadding()) {
                if (list.firstVisibleItemIndex > 0) Float.MAX_VALUE else list.firstVisibleItemScrollOffset.toFloat()
            }
            FuyaoLazyPage(modifier = edge, state = list, padding = padding, safe = false) {
                item {
                    FuyaoSettingsGroup("") {
                        FuyaoSwitchPreference(stringResource(R.string.lm_record), enabled, ModelLog::setRecording,
                            summary = stringResource(R.string.lm_log_privacy))
                        FuyaoNavigationPreference(stringResource(R.string.lm_mode),
                            { navigateWithAnim(SettingsRoute.InputModel) }, stringResource(R.string.lm_log_action))
                    }
                }
                item {
                    SectionHeader(stringResource(R.string.lm_log_count, entries.size))
                    Row(Modifier.fillMaxWidth().padding(horizontal = AppUiTheme.spacing.contentInset, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FuyaoOutlinedButton(stringResource(R.string.rime_copy), { copy(entries) },
                            Modifier.weight(1f), enabled = entries.isNotEmpty())
                        FuyaoButton(stringResource(R.string.lm_log_export), {
                            val name = "FuyaoKeyboardLM-${iso8601UTCDateTime().replace(':', '_')}.txt"
                            runCatching { export.launch(name) }.onFailure { context?.toast(R.string.log_save_failed) }
                        }, Modifier.weight(1f), enabled = entries.isNotEmpty())
                    }
                }
                if (entries.isEmpty()) item { NoteText(stringResource(R.string.logs_empty)) }
                // Newest first on screen. Exports retain chronological order.
                val snapshot = entries
                items(snapshot.size) { index -> LogLine(snapshot[snapshot.lastIndex - index]) }
            }
        }
        FuyaoConfirmDialog(confirming, stringResource(R.string.logs_clear_title, title),
            stringResource(R.string.lm_log_clear_hint), stringResource(R.string.clear),
            stringResource(android.R.string.cancel), {
                confirming = false
                ModelLog.clear()
                context?.toast(R.string.logs_cleared)
            }, { confirming = false })
    }
}
