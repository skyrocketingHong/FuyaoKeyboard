/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.setup

import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.LocalAppMotionEnabled
import ing.fuyaoskyrocket.ui.app.LocalTabAnimation
import ing.fuyaoskyrocket.ui.component.FuyaoText
import ing.fuyaoskyrocket.ui.component.FuyaoTopAppBar
import ing.fuyaoskyrocket.ui.component.FuyaoScaffold
import ing.fuyaoskyrocket.ui.component.FuyaoPager
import ing.fuyaoskyrocket.ui.component.FuyaoPage
import ing.fuyaoskyrocket.ui.component.FuyaoCard
import ing.fuyaoskyrocket.ui.component.FuyaoButton
import ing.fuyaoskyrocket.ui.component.FuyaoTextButton
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.fragment.app.FragmentActivity
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsTheme
import ing.fuyaoskyrocket.keyboard.ui.compose.centeredPadding
import ing.fuyaoskyrocket.keyboard.ui.compose.drawBehindSystemBars
import ing.fuyaoskyrocket.keyboard.ui.setup.SetupPage.Companion.firstUndonePage
import ing.fuyaoskyrocket.keyboard.utils.notificationManager
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*

class SetupActivity : FragmentActivity() {

    private var completed by mutableStateOf(emptySet<SetupPage>())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        drawBehindSystemBars()
        refreshSteps()
        setContent {
            SettingsTheme { Guide() }
        }
        shown = true
        createNotificationChannel()
    }

    private fun refreshSteps() {
        completed = SetupPage.entries.filter { it.isDone() }.toSet()
    }

    @Composable
    private fun Guide() {
        val pages = SetupPage.entries
        val pager = rememberPagerState(initialPage = firstUndonePage()?.ordinal ?: 0) { pages.size }
        val scope = rememberCoroutineScope()
        val allDone = completed.size == pages.size
        val animate = LocalAppMotionEnabled.current
        val effect = LocalTabAnimation.current
        fun go(index: Int) {
            scope.launch {
                if (animate && KeyboardMotion.shouldAnimate()) pager.animateScrollToPage(index, animationSpec = effect.spec) else pager.scrollToPage(index)
            }
        }
        FuyaoPager(pager, onSettled = {}) { index ->
            val page = pages[index]
            val done = page in completed
            FuyaoScaffold(safeToRecord = false, topBar = {
                FuyaoTopAppBar(stringResource(R.string.app_name), actions = {
                    FuyaoText("${index + 1}/${pages.size}", Modifier.padding(end = 16.dp),
                        color = AppUiTheme.palette.muted, style = AppUiTheme.textStyles.label)
                })
            }) { insets ->
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val padding = centeredPadding(insets, maxWidth, 600.dp)
                    FuyaoPage(padding = padding) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = AppUiTheme.spacing.paneOuterInset)) {
                    FuyaoCard(Modifier.fillMaxWidth().padding(vertical = 20.dp)) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            FuyaoText(page.getButtonText(this@SetupActivity).toString(), style = AppUiTheme.textStyles.itemTitle)
                            FuyaoText(page.getHintText(this@SetupActivity).toString(), style = AppUiTheme.textStyles.body)
                            if (done) FuyaoText(stringResource(R.string.done), color = AppUiTheme.palette.accent)
                            else FuyaoButton(page.getButtonText(this@SetupActivity).toString(),
                                onClick = { page.getButtonAction(this@SetupActivity) },
                                modifier = Modifier.fillMaxWidth())
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!allDone) FuyaoTextButton(stringResource(R.string.skip), onClick = ::finish, modifier = Modifier.weight(1f))
                        if (index > 0) FuyaoTextButton(stringResource(R.string.prev), onClick = { go(index - 1) },
                            modifier = Modifier.weight(1f))
                        if (index < pages.lastIndex) {
                            FuyaoTextButton(stringResource(R.string.next), onClick = { go(index + 1) }, modifier = Modifier.weight(1f))
                        } else if (allDone) FuyaoButton(stringResource(R.string.done), onClick = ::finish,
                            modifier = Modifier.weight(1f))
                    }
                    }
                    }
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshSteps()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getText(R.string.setup_channel),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = CHANNEL_ID }
            notificationManager.createNotificationChannel(channel)
        }
    }

    override fun onPause() {
        if (SetupPage.hasUndonePage())
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_baseline_keyboard_24)
                .setContentTitle(getText(R.string.app_name))
                .setContentText(getText(R.string.setup_keyboard))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(
                    PendingIntent.getActivity(
                        this,
                        0,
                        Intent(this, javaClass),
                        PendingIntent.FLAG_IMMUTABLE
                    )
                )
                .setAutoCancel(true)
                .build()
                .let { notificationManager.notify(NOTIFY_ID, it) }
        super.onPause()
    }

    override fun onResume() {
        notificationManager.cancel(NOTIFY_ID)
        super.onResume()
    }

    companion object {
        private var shown = false
        private const val CHANNEL_ID = "setup"
        private const val NOTIFY_ID = 233
        fun shouldShowUp() = !shown && SetupPage.hasUndonePage()
    }
}
