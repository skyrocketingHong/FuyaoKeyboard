/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.setup

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.fragment.app.FragmentActivity
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoKeyboardTheme
import ing.fuyaoskyrocket.keyboard.ui.compose.drawBehindSystemBars
import ing.fuyaoskyrocket.keyboard.ui.compose.settingsScroll
import ing.fuyaoskyrocket.keyboard.ui.setup.SetupPage.Companion.firstUndonePage
import ing.fuyaoskyrocket.keyboard.utils.notificationManager
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme

class SetupActivity : FragmentActivity() {

    private var completed by mutableStateOf(emptySet<SetupPage>())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        drawBehindSystemBars()
        refreshSteps()
        setContent {
            FuyaoKeyboardTheme { Guide() }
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
        val current = pager.currentPage
        fun go(index: Int) {
            scope.launch {
                if (KeyboardMotion.shouldAnimate()) pager.animateScrollToPage(index) else pager.scrollToPage(index)
            }
        }
        Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
            contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxSize().padding(20.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.app_name), Modifier.weight(1f), style = MiuixTheme.textStyles.title2)
                    Text("${current + 1}/${pages.size}", style = MiuixTheme.textStyles.subtitle)
                }
                HorizontalPager(pager, modifier = Modifier.weight(1f)) { index ->
                    val page = pages[index]
                    val done = page in completed
                    Column(Modifier.fillMaxSize().settingsScroll()
                        .verticalScroll(rememberScrollState(), overscrollEffect = null).padding(vertical = 20.dp),
                        verticalArrangement = Arrangement.Center) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                Text(page.getButtonText(this@SetupActivity).toString(), style = MiuixTheme.textStyles.title3)
                                Text(page.getHintText(this@SetupActivity).toString(), style = MiuixTheme.textStyles.body1)
                                if (done) Text(stringResource(R.string.done), color = MiuixTheme.colorScheme.primary)
                                else TextButton(page.getButtonText(this@SetupActivity).toString(),
                                    onClick = { page.getButtonAction(this@SetupActivity) },
                                    modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary())
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!allDone) TextButton(stringResource(R.string.skip), onClick = ::finish, modifier = Modifier.weight(1f))
                    if (current > 0) TextButton(stringResource(R.string.prev), onClick = { go(current - 1) },
                        modifier = Modifier.weight(1f))
                    if (current < pages.lastIndex) {
                        TextButton(stringResource(R.string.next), onClick = { go(current + 1) }, modifier = Modifier.weight(1f))
                    } else if (allDone) TextButton(stringResource(R.string.done), onClick = ::finish,
                        modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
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
