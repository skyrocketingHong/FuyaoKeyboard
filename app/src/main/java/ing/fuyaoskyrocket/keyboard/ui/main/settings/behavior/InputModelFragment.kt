// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal class InputModelTools : ViewModel() {
    var message by mutableIntStateOf(0)
        private set
    val free get() = message != R.string.lm_busy

    init { run(false) { TextModels.inspect() } }

    fun run(report: Boolean = true, action: suspend () -> Unit) {
        if (!free) return
        message = R.string.lm_busy
        viewModelScope.launch {
            message = try {
                action()
                if (report) R.string.lm_done else 0
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                R.string.lm_error
            }
        }
    }
}

class InputModelFragment : ComposeFragment(R.string.lm_mode) {
    private val tools by viewModels<InputModelTools>()

    @Composable override fun Content() {
        val prefs = AppPrefs.getInstance().keyboard
        val status by TextModels.status.collectAsState()
        var confirm by rememberSaveable { mutableIntStateOf(0) }
        var network by rememberSaveable { mutableStateOf(false) }
        val directory = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) tools.run { TextModels.importFrom(uri, true) }
        }
        val archive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) tools.run { TextModels.importFrom(uri, false) }
        }
        @Composable fun action(label: Int, click: () -> Unit) {
            FuyaoTextButton(stringResource(label), click, Modifier.fillMaxWidth().padding(horizontal = 16.dp), tools.free)
        }
        SettingsScreen(allowSampling = false) {
            prefs.Group(null, prefs.inputModel)
            NoteText(stringResource(R.string.lm_note))
            SectionHeader(stringResource(R.string.lm_local)) {
                if (status.name != null || status.failed) DeleteButton(R.string.lm_delete, tools.free) {
                    confirm = R.string.lm_delete
                }
            }
            SettingsGroup {
                InfoRow("ONNX Runtime (CPU)", status.name ?: stringResource(R.string.lm_absent),
                    monospace = status.name != null, selectable = true)
                if (status.failed) NoteText(stringResource(R.string.lm_failed))
                if (tools.message != 0) NoteText(stringResource(tools.message))
                action(R.string.lm_folder) { directory.launch(null) }
                action(R.string.lm_zip) { archive.launch(arrayOf("application/zip", "application/octet-stream")) }
                if (status.previous) action(R.string.lm_rollback) { tools.run { TextModels.rollback() } }
                action(R.string.lm_network) { network = !network }
                if (network) {
                    val address = rememberTextFieldState()
                    val checksum = rememberTextFieldState()
                    Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FuyaoTextField(state = address, modifier = Modifier.fillMaxWidth(), label = "HTTPS",
                            lineLimits = TextFieldLineLimits.SingleLine)
                        FuyaoTextField(state = checksum, modifier = Modifier.fillMaxWidth(), label = "ZIP SHA-256",
                            lineLimits = TextFieldLineLimits.SingleLine)
                        DialogButtons(stringResource(R.string.lm_network),
                            tools.free && address.text.startsWith("https://") && checksum.text.trim().length == 64,
                            { network = false }) {
                            val url = address.text.toString().trim()
                            val hash = checksum.text.toString().trim()
                            tools.run { TextModels.download(url, hash) }
                        }
                    }
                }
            }
            with(prefs) {
                Group(null, lmContext, lmSentences, lmCorrection, lmNext, lmPhrases)
                Group(null, lmLearning)
            }
            action(R.string.lm_clear) { confirm = R.string.lm_clear }
        }
        if (confirm != 0) FuyaoConfirmDialog(true, stringResource(confirm), stringResource(R.string.lm_confirm),
            stringResource(R.string.delete), stringResource(android.R.string.cancel), {
                val deleting = confirm == R.string.lm_delete
                confirm = 0
                tools.run {
                    if (deleting) {
                        TextModels.remove()
                        prefs.inputModel.setValue(InputModel.Traditional)
                    } else LocalLearning.clear()
                }
            }, { confirm = 0 })
    }
}
