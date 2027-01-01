/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.utils

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.ui.main.ClipboardEditActivity
import ing.fuyaoskyrocket.keyboard.ui.main.MainActivity
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import kotlin.system.exitProcess

object AppUtil {

    fun launchMain(context: Context) {
        context.startActivity<MainActivity> {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        }
    }

    private fun launchMainToDest(context: Context, route: SettingsRoute) {
        context.startActivity<MainActivity> {
            action = Intent.ACTION_RUN
            putExtra(MainActivity.EXTRA_SETTINGS_ROUTE, route)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        }
    }

    fun launchMainToTyping(context: Context) = launchMainToDest(context, SettingsRoute.Typing)

    fun launchMainToVoice(context: Context) = launchMainToDest(context, SettingsRoute.Voice)

    fun launchPhrases(context: Context, add: Boolean = false, editKey: String? = null) =
        launchMainToDest(context, SettingsRoute.Phrases(add, editKey))

    fun launchMainToKeyboard(context: Context) =
        launchMainToDest(context, SettingsRoute.VirtualKeyboard)

    fun editNativeWord(context: Context, language: String) =
        launchMainToDest(context, SettingsRoute.NativeDictionary(method = language))

    fun launchMainToInputModel(context: Context) = launchMainToDest(context, SettingsRoute.InputModel)

    fun launchMainToInputMethodList(context: Context) =
        launchMainToDest(context, SettingsRoute.Profiles)

    fun launchMainToRime(context: Context) =
        launchMainToDest(context, SettingsRoute.Rime)

    fun launchMainToThemeList(context: Context) =
        launchMainToKeyboard(context)

    fun launchClipboardEdit(context: Context, id: Int, lastEntry: Boolean = false) {
        context.startActivity<ClipboardEditActivity> {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(ClipboardEditActivity.ENTRY_ID, id)
            putExtra(ClipboardEditActivity.LAST_ENTRY, lastEntry)
        }
    }

    fun exit() {
        exitProcess(0)
    }

    private const val RESTART_CHANNEL_ID = "app-restart"

    private const val RESTART_NOTIFY_ID = 0xdead

    private fun createRestartNotificationChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                RESTART_CHANNEL_ID,
                ctx.getText(R.string.restart_channel),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = RESTART_CHANNEL_ID }
            ctx.notificationManager.createNotificationChannel(channel)
        }
    }

    fun showRestartNotification(ctx: Context) {
        createRestartNotificationChannel(ctx)
        NotificationCompat.Builder(ctx, RESTART_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ms_sync)
            .setContentTitle(ctx.getText(R.string.app_name))
            .setContentText(ctx.getText(R.string.restart_notify_msg))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(
                PendingIntent.getActivity(
                    ctx,
                    0,
                    Intent(ctx, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE
                )
            )
            .setAutoCancel(true)
            .build()
            .let { ctx.notificationManager.notify(RESTART_NOTIFY_ID, it) }
    }
}
