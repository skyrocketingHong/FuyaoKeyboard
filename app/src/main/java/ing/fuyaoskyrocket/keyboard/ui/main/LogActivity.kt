/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import android.content.ContentValues
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Menu
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.databinding.ActivityLogBinding
import ing.fuyaoskyrocket.keyboard.ui.compose.drawBehindSystemBars
import ing.fuyaoskyrocket.keyboard.ui.compose.hostedDialog
import ing.fuyaoskyrocket.keyboard.ui.main.log.LogView
import ing.fuyaoskyrocket.keyboard.utils.DeviceInfo
import ing.fuyaoskyrocket.keyboard.utils.Logcat
import ing.fuyaoskyrocket.keyboard.utils.iso8601UTCDateTime
import ing.fuyaoskyrocket.keyboard.utils.item
import ing.fuyaoskyrocket.keyboard.utils.toast
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ing.fuyaoskyrocket.keyboard.utils.styledColorOrDefault
import top.yukonga.miuix.kmp.basic.TextButton

class LogActivity : AppCompatActivity() {

    private var fromCrash = false

    private lateinit var logView: LogView

    private fun exportLog() {
        lifecycleScope.launch {
            try {
                val deviceInfo = DeviceInfo.get(this@LogActivity)
                val log = logView.currentLog
                val fileName = "$packageName-${iso8601UTCDateTime().replace(':', '_')}.txt"
                withContext(Dispatchers.IO) {
                    saveToDownloads(fileName, deviceInfo, log)
                }
                toast(R.string.log_saved_to_downloads)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e)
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
        val binding = ActivityLogBinding.inflate(layoutInflater)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, windowInsets ->
            val bars = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.toolbar.setPadding(bars.left, bars.top, bars.right, 0)
            binding.logView.setPadding(bars.left, 0, bars.right, 0)
            binding.logView.setBottomPadding(bars.bottom)
            windowInsets
        }
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        this@LogActivity.logView = binding.logView
        if (intent.getBooleanExtra(SAVED_CRASH, false)) {
            fromCrash = true
            supportActionBar?.setDisplayHomeAsUpEnabled(true)
            supportActionBar?.setTitle(R.string.crash_logs)
            lifecycleScope.launch {
                val trace = withContext(Dispatchers.IO) { KeyboardApplication.readCrashStackTrace() }
                logView.append(trace ?: getString(R.string._not_available_))
            }
        } else if (intent.hasExtra(FROM_CRASH)) {
            fromCrash = true
            supportActionBar!!.setTitle(R.string.crash_logs)
            hostedDialog(R.string.app_crash, R.string.app_crash_message) { close ->
                TextButton(stringResource(android.R.string.ok), onClick = close, modifier = Modifier.fillMaxWidth())
            }.show()
            logView.append("--------- Crash stacktrace")
            val trace = intent.getStringExtra(CRASH_STACK_TRACE) ?: KeyboardApplication.readCrashStackTrace()
            logView.append(trace ?: "<empty>")
            logView.setLogcat(Logcat(KeyboardApplication.getLastPid()))
        } else {
            supportActionBar!!.setDisplayHomeAsUpEnabled(true)
            supportActionBar!!.setTitle(R.string.real_time_logs)
            logView.setLogcat(Logcat())
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        val iconTint = styledColorOrDefault(android.R.attr.colorControlNormal, getColor(android.R.color.system_on_surface_light))
        if (!fromCrash) {
            menu.item(R.string.clear, R.drawable.ic_baseline_delete_24, iconTint, true) {
                logView.clear()
            }
        }
        menu.item(R.string.export, R.drawable.ic_baseline_save_24, iconTint, true) {
            exportLog()
        }
        return true
    }

    companion object {
        const val FROM_CRASH = "from_crash"
        const val SAVED_CRASH = "saved_crash"
        const val CRASH_STACK_TRACE = "crash_stack_trace"
    }
}
