// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsActionRow
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.input.KeyboardFallback
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun FallbackOptions() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val font by KeyboardFallback.face.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    fun save(uri: Uri?) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                KeyboardFallback.replace(context, uri)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) save(uri)
    }
    SectionHeader(stringResource(R.string.fallback_title))
    SettingsGroup {
        SettingsActionRow {
            FuyaoTonalButton(stringResource(if (font == null) R.string.fallback_import else R.string.fallback_replace),
                modifier = Modifier.weight(1f), enabled = !busy, onClick = {
                    picker.launch(arrayOf("font/*", "application/font-sfnt", "application/x-font-ttf",
                        "application/vnd.ms-opentype", "application/x-font-opentype", "application/octet-stream"))
                })
            if (font != null) FuyaoOutlinedButton(stringResource(R.string.delete), modifier = Modifier.weight(1f),
                enabled = !busy, onClick = { removing = true })
        }
        if (failed) FuyaoText(stringResource(R.string.fallback_error), Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(16.dp),
            color = AppUiTheme.errorText)
    }
    FuyaoDialog(show = removing, title = stringResource(R.string.fallback_remove),
        onDismissRequest = { removing = false }) {
        DialogButtons(stringResource(R.string.delete), !busy, { removing = false }, destructive = true) {
            removing = false
            save(null)
        }
    }
}
