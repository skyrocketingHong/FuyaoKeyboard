/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.utils

import android.os.Process
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

// The live viewer follows this process only. A crash snapshot reads just the
// previous process and exits. Clearing either view must not clear Android logs.
internal object Logcat {
    private var liveFrom: Instant? = null

    fun clearLive() { liveFrom = Instant.now() }

    internal fun command(pid: Int, snapshot: Boolean, since: Instant? = liveFrom): List<String> = buildList {
        require(pid > 0)
        addAll(listOf("logcat", "--pid=$pid", "-v", "brief"))
        if (snapshot) add("-d")
        else if (since != null) {
            add("-T")
            add("${since.epochSecond}.${since.nano.toString().padStart(9, '0')}")
        }
    }

    fun lines(follow: Boolean = true): Flow<String> {
        val args = command(Process.myPid(), snapshot = false) + if (follow) emptyList() else listOf("-d")
        return callbackFlow {
            val process = ProcessBuilder(args).start()
            val reader = launch {
                try {
                    process.inputStream.bufferedReader().use { input ->
                        while (true) {
                            val line = input.readLine() ?: break
                            liveEntry(line)?.let { send(it) }
                        }
                    }
                    if (process.waitFor() != 0) throw IOException("logcat")
                    close()
                } catch (error: IOException) {
                    close(error)
                }
            }
            awaitClose {
                reader.cancel()
                process.destroy()
            }
        }.flowOn(Dispatchers.IO)
    }
}
