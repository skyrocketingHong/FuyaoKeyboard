/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

class RimeLifecycleRegistry : RimeLifecycle {

    private val internalStateFlow = MutableStateFlow(RimeLifecycle.State.STOPPED)

    override val stateFlow = internalStateFlow.asStateFlow()

    override val currentState: RimeLifecycle.State
        get() = internalStateFlow.value

    private val job = SupervisorJob()

    override val lifecycleScope = CoroutineScope(job + Dispatchers.Default)

    fun postEvent(event: RimeLifecycle.Event) {
        val newState = internalStateFlow.updateAndGet {
            when (event) {
                RimeLifecycle.Event.ON_START -> {
                    ensureAt(it, RimeLifecycle.State.STOPPED)
                    RimeLifecycle.State.STARTING
                }
                RimeLifecycle.Event.ON_READY -> {
                    ensureAt(it, RimeLifecycle.State.STARTING)
                    RimeLifecycle.State.READY
                }
                RimeLifecycle.Event.ON_STOP -> {
                    ensureAt(it, RimeLifecycle.State.READY)
                    RimeLifecycle.State.STOPPING
                }
                RimeLifecycle.Event.ON_STOPPED -> {
                    ensureAt(it, RimeLifecycle.State.STOPPING)
                    RimeLifecycle.State.STOPPED
                }
            }
        }
        if (newState >= RimeLifecycle.State.STOPPING) {
            job.cancelChildren()
        }
    }

    private fun ensureAt(currentState: RimeLifecycle.State, state: RimeLifecycle.State) {
        if (currentState != state) {
            throw IllegalStateException("Currently not at $state!")
        }
    }
}

interface RimeLifecycle {
    val stateFlow: StateFlow<State>
    val currentState: State
    val lifecycleScope: CoroutineScope

    enum class State {
        STARTING,
        READY,
        STOPPING,
        STOPPED
    }

    enum class Event {
        ON_START,
        ON_READY,
        ON_STOP,
        ON_STOPPED
    }
}

interface RimeLifecycleOwner {
    val lifecycle: RimeLifecycle
}

val RimeLifecycleOwner.lifeCycleScope
    get() = lifecycle.lifecycleScope

suspend inline fun <T> RimeLifecycle.whenAtState(
    state: RimeLifecycle.State,
    block: suspend CoroutineScope.() -> T
): T {
    stateFlow.first { it == state }
    return block(lifecycleScope)
}

suspend inline fun <T> RimeLifecycle.whenReady(noinline block: suspend CoroutineScope.() -> T) =
    whenAtState(RimeLifecycle.State.READY, block)

suspend inline fun <T> RimeLifecycle.whenStopped(noinline block: suspend CoroutineScope.() -> T) =
    whenAtState(RimeLifecycle.State.STOPPED, block)

fun <T> RimeLifecycle.launchWhenReady(block: suspend CoroutineScope.() -> T) =
    lifecycleScope.launch { whenReady(block) }

fun <T> RimeLifecycle.launchWhenStopped(block: suspend CoroutineScope.() -> T) =
    lifecycleScope.launch { whenStopped(block) }
