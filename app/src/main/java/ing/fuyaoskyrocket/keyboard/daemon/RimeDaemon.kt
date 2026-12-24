/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.daemon

import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.RimeEngine
import ing.fuyaoskyrocket.keyboard.core.RimeApi
import ing.fuyaoskyrocket.keyboard.core.RimeLifecycle
import ing.fuyaoskyrocket.keyboard.core.lifeCycleScope
import ing.fuyaoskyrocket.keyboard.core.whenReady
import ing.fuyaoskyrocket.keyboard.daemon.RimeDaemon.connect
import ing.fuyaoskyrocket.keyboard.daemon.RimeDaemon.disconnect
import ing.fuyaoskyrocket.keyboard.utils.appContext
import ing.fuyaoskyrocket.keyboard.utils.notificationManager
import timber.log.Timber
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Manage the singleton instance of [RimeEngine]
 *
 * To use Rime, client should call [connect] to obtain a [RimeConnection],
 * and call [disconnect] on client destroyed. Client should not leak the instance of [RimeApi],
 * and must use [RimeConnection] to access Rime functionalities.
 *
 * The instance of [RimeEngine] always exists,but whether the dispatcher runs and callback works depend on clients, i.e.
 * if no clients are connected, [RimeEngine.stop] will be called.
 *
 * Functions are thread-safe in this class.
 */
object RimeDaemon {

    private val engine by lazy { RimeEngine(appContext) }

    // don't leak Rime instance
    private val api by lazy { object : RimeApi by engine {} }

    private fun mkConnection(name: String) = object : RimeConnection {

        private inline fun <T> ensureConnected(block: () -> T) =
            if (clients.containsKey(name))
                block()
            else throw IllegalStateException("$name is disconnected")

        override fun <T> runImmediately(block: suspend RimeApi.() -> T): T = ensureConnected {
            runBlocking(engine.lifeCycleScope.coroutineContext) {
                block(api)
            }
        }

        override suspend fun <T> runOnReady(block: suspend RimeApi.() -> T): T = ensureConnected {
            engine.lifecycle.whenReady { block(api) }
        }

        override fun runIfReady(block: suspend RimeApi.() -> Unit) {
            ensureConnected {
                if (engine.isReady)
                    engine.lifeCycleScope.launch {
                        block(api)
                    }
            }
        }

        override val lifecycleScope: CoroutineScope
            get() = engine.lifecycle.lifecycleScope

    }

    private val lock = ReentrantLock()

    private val clients = java.util.concurrent.ConcurrentHashMap<String, RimeConnection>()
    private var stoppedForRestore = false

    /**
     * Create a connection
     */
    fun connect(name: String): RimeConnection = lock.withLock {
        if (clients.containsKey(name))
            return@withLock clients.getValue(name)
        if (!stoppedForRestore && engine.lifecycle.currentState == RimeLifecycle.State.STOPPED) {
            Timber.d("RimeDaemon start Rime")
            engine.start()
        }
        val new = mkConnection(name)
        clients[name] = new
        return@withLock new
    }

    /**
     * Dispose the connection
     */
    fun disconnect(name: String): Unit = lock.withLock {
        if (!clients.containsKey(name))
            return
        clients.remove(name)
        if (clients.isEmpty()) {
            Timber.d("RimeDaemon stop Rime")
            engine.stop()
        }
    }

    /**
     * Restart Rime instance while keep the clients connected
     */
    fun restartRime() = lock.withLock {
        if (stoppedForRestore) return@withLock
        val id = RESTART_ID++
        NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ms_sync)
            .setContentTitle(appContext.getString(R.string.rime_daemon))
            .setContentText(appContext.getString(R.string.restarting_rime))
            .setOngoing(true)
            .setProgress(100, 0, true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build().let { appContext.notificationManager.notify(id, it) }
        engine.stop()
        engine.start()
        KeyboardApplication.getInstance().coroutineScope.launch {
            // cancel notification on ready
            engine.lifecycle.whenReady {
                appContext.notificationManager.cancel(id)
            }
        }
    }

    /**
     * Stop Rime instance regardless of connected clients.
     * Should only be used before importing user configuration files,
     * then the App must be restarted as soon as possible.
     *
     * This method blocks until fully stopped.
     */
    internal fun deployRestoredData(snapshots: List<java.io.File>) = lock.withLock {
        check(stoppedForRestore)
        engine.deployRestoredData(snapshots)
    }

    fun stopRime() = lock.withLock {
        engine.stop()
        stoppedForRestore = true
    }

    /**
     * Start Rime instance.
     * Should only be used when it has been stopped **AND** user data importing failed.
     */
    fun startRime() = lock.withLock {
        stoppedForRestore = false
        engine.start()
    }

    init {
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                appContext.getText(R.string.rime_daemon),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = CHANNEL_ID }
            appContext.notificationManager.createNotificationChannel(channel)
        }
    }

    /**
     * Reuse a connection for remote service
     */
    fun getFirstConnectionOrNull() = clients.firstNotNullOfOrNull { it.value }


    private const val CHANNEL_ID = "fcitx-daemon"
    private var RESTART_ID = 0

}