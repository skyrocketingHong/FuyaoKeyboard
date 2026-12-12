/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.daemon

import kotlinx.coroutines.CoroutineScope
import ing.fuyaoskyrocket.keyboard.core.RimeApi

/**
 * Clients should use [RimeConnection] to run Rime operations.
 */
interface RimeConnection {

    /**
     * Run an operation immediately
     * The suspended [block] will be executed in caller's thread.
     * Use this function only for non-blocking operations like
     * accessing [RimeApi.eventFlow].
     */
    fun <T> runImmediately(block: suspend RimeApi.() -> T): T

    /**
     * Run an operation immediately if Rime is at ready state.
     * Otherwise, caller will be suspended until Rime is ready and operation is done.
     * The suspended [block] will be executed in caller's thread.
     * Client should use this function in most cases.
     */
    suspend fun <T> runOnReady(block: suspend RimeApi.() -> T): T

    /**
     * Run an operation if Rime is at ready state.
     * Otherwise, do nothing.
     * The suspended [block] will be executed in thread pool.
     * This function does not block or suspend the caller.
     */
    fun runIfReady(block: suspend RimeApi.() -> Unit)

    val lifecycleScope: CoroutineScope
}