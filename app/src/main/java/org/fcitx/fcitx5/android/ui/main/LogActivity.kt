/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import android.content.ContentValues
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Menu
import android.view.ViewGroup
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.databinding.ActivityLogBinding
import org.fcitx.fcitx5.android.ui.main.log.LogView
import org.fcitx.fcitx5.android.utils.DeviceInfo
import org.fcitx.fcitx5.android.utils.Logcat
import org.fcitx.fcitx5.android.utils.iso8601UTCDateTime
import org.fcitx.fcitx5.android.utils.item
import org.fcitx.fcitx5.android.utils.toast
import splitties.resources.styledColor
import splitties.views.topPadding
import java.io.IOException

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
        enableEdgeToEdge()
        val binding = ActivityLogBinding.inflate(layoutInflater)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, windowInsets ->
            val statusBars = windowInsets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBars = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars())
            binding.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                leftMargin = navBars.left
                rightMargin = navBars.right
            }
            binding.toolbar.topPadding = statusBars.top
            binding.logView.setBottomPadding(navBars.bottom)
            windowInsets
        }
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        this@LogActivity.logView = binding.logView
        if (intent.hasExtra(FROM_CRASH)) {
            fromCrash = true
            supportActionBar!!.setTitle(R.string.crash_logs)
            AlertDialog.Builder(this@LogActivity)
                .setTitle(R.string.app_crash)
                .setMessage(R.string.app_crash_message)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            logView.append("--------- Crash stacktrace")
            val trace = intent.getStringExtra(CRASH_STACK_TRACE) ?: FcitxApplication.readCrashStackTrace()
            logView.append(trace ?: "<empty>")
            logView.setLogcat(Logcat(FcitxApplication.getLastPid()))
        } else {
            supportActionBar!!.setDisplayHomeAsUpEnabled(true)
            supportActionBar!!.setTitle(R.string.real_time_logs)
            logView.setLogcat(Logcat())
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        val iconTint = styledColor(android.R.attr.colorControlNormal)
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
        const val CRASH_STACK_TRACE = "crash_stack_trace"
    }
}
