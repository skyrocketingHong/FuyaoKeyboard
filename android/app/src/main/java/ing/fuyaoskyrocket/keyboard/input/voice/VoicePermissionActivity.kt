// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsTheme
import ing.fuyaoskyrocket.keyboard.ui.compose.drawBehindSystemBars
import ing.fuyaoskyrocket.ui.component.FuyaoDialog

/** This screen never starts a recorder. Returning requires an explicit tap in the current editor. */
class VoicePermissionActivity : ComponentActivity() {
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted || canRecord() || shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            finish()
        } else showSettingsPrompt()
    }
    private var prompting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (canRecord()) return finish()
        drawBehindSystemBars()
        if (savedInstanceState == null) permission.launch(Manifest.permission.RECORD_AUDIO)
        else if (savedInstanceState.getBoolean("prompting")) showSettingsPrompt()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("prompting", prompting)
        super.onSaveInstanceState(outState)
    }

    private fun showSettingsPrompt() {
        prompting = true
        setContent {
            SettingsTheme {
                var visible by remember { mutableStateOf(true) }
                FuyaoDialog(
                    visible = visible,
                    title = stringResource(R.string.voice_input_title),
                    message = stringResource(R.string.voice_permission),
                    confirmText = stringResource(R.string.voice_settings),
                    onConfirm = {
                        visible = false
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                        finish()
                    },
                    dismissText = stringResource(android.R.string.cancel),
                    onDismiss = { visible = false },
                    onDismissFinished = { finish() },
                )
            }
        }
    }
}

internal fun Context.requestVoicePermission() = startActivity(
    Intent(this, VoicePermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
)
