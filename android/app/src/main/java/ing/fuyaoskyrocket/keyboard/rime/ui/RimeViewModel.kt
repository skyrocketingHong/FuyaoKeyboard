/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.ui

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.profiles.syncInstalledProfiles
import ing.fuyaoskyrocket.keyboard.rime.RimeDeployState
import ing.fuyaoskyrocket.keyboard.rime.RimeEngineState
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaState
import ing.fuyaoskyrocket.keyboard.ui.compose.UiMessage
import timber.log.Timber

/** The reason of a failure as shown to the user: its message, or the name of its class. */
internal fun failureReason(error: Throwable): String = error.message ?: error.javaClass.simpleName

/** Runs [block]. A failure is logged and returned; cancellation is passed on. */
internal suspend inline fun <T> runSafely(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Timber.e(e)
    Result.failure(e)
} catch (e: LinkageError) {
    Timber.e(e)
    Result.failure(e)
}

/**
 * State of the Rime screens, bound to the process-wide [RimeRepository]. Actions run in
 * [viewModelScope]. The repository owns the native deployment once it starts.
 */
class RimeViewModel : ViewModel() {

    private val repository = RimeRepository

    val engine: StateFlow<RimeEngineState> = repository.engine
    val schemas: StateFlow<RimeSchemaState> = repository.schemas
    val maintenance: StateFlow<Boolean> = repository.maintenance
    val busy: StateFlow<Boolean> = repository.busy
    val deploymentLog: StateFlow<String> = repository.deploymentLog

    private val messageChannel = Channel<UiMessage>(Channel.BUFFERED)

    /** Failures of actions started from the home screen. */
    val messages: Flow<UiMessage> = messageChannel.receiveAsFlow()

    private val _loadFailure = MutableStateFlow<String?>(null)

    /** Why loading the engine or reading its state failed; null after a successful load. */
    val loadFailure: StateFlow<String?> = _loadFailure.asStateFlow()

    private val dismissed = MutableStateFlow<RimeDeployState.Finished?>(dismissedResult)

    /**
     * The deployment state of the repository, with the result the user dismissed reported as
     * [RimeDeployState.Idle].
     */
    val deploy: StateFlow<RimeDeployState> =
        combine(repository.deploy, dismissed) { state, gone ->
            if (state === gone) RimeDeployState.Idle else state
        }.stateIn(viewModelScope, SharingStarted.Eagerly, visibleDeployment())

    /** The enabled schema ids in the order they will be written; edited here until applied. */
    private val _pendingSchemas = MutableStateFlow<List<String>>(emptyList())
    val pendingSchemas: StateFlow<List<String>> = _pendingSchemas.asStateFlow()

    private var storedSchemas: List<String> = emptyList()

    private val _hasPendingChanges = MutableStateFlow(false)

    /** Whether [pendingSchemas] differs from the list stored in the Rime user directory. */
    val hasPendingChanges: StateFlow<Boolean> = _hasPendingChanges.asStateFlow()

    init {
        loadEngine()
        viewModelScope.launch {
            repository.schemas.collect { state ->
                if (state is RimeSchemaState.Ready) {
                    onSchemasReady(state)
                    syncInstalledProfiles(state)
                }
            }
        }
    }

    /** Loads the Rime addon, then reads the engine status and the schema lists. */
    fun retry() = loadEngine()

    fun deploy() = launchAction(R.string.rime_deploy_failed) { repository.deploy(full = true) }

    fun sync() = launchAction(R.string.rime_sync_failed) { repository.sync() }

    fun removeSchemas(ids: Set<String>) = launchAction(R.string.schema_batch_failed) {
        if (!_hasPendingChanges.value && ids.isNotEmpty()) repository.removeSchemas(ids)
    }

    fun restoreSchemas() = launchAction(R.string.schema_batch_failed) {
        if (!_hasPendingChanges.value) repository.restoreSchemas()
    }

    /**
     * Makes [schemaId] the schema of new sessions.
     * @return false when librime rejected the switch; throws when the engine cannot be reached
     */
    suspend fun selectSchema(schemaId: String): Boolean = repository.selectSchema(schemaId)

    /** Adds a disabled schema at the end of the enabled ones, or removes an enabled one. */
    fun setSchemaEnabled(schemaId: String, enabled: Boolean) {
        val pending = _pendingSchemas.value
        updatePending(when {
            !enabled -> pending - schemaId
            schemaId in pending -> pending
            else -> pending + schemaId
        })
    }

    /** Moves an enabled schema one place up ([step] of -1) or down ([step] of 1). */
    fun moveSchema(schemaId: String, step: Int) {
        val pending = _pendingSchemas.value.toMutableList()
        val index = pending.indexOf(schemaId)
        val target = index + step
        if (index < 0 || target !in pending.indices) return
        pending.removeAt(index)
        pending.add(target, schemaId)
        updatePending(pending)
    }

    /** Writes the pending list and reloads the engine. */
    fun applySchemaSelection() {
        val ids = _pendingSchemas.value
        viewModelScope.launch {
            runSafely { repository.setSelectedSchemas(ids) }
                .onSuccess { saved ->
                    if (saved) {
                        storedSchemas = ids
                        updatePending()
                    } else {
                        messageChannel.send(UiMessage(R.string.rime_apply_failed))
                    }
                }
                .onFailure {
                    messageChannel.send(UiMessage(R.string.rime_apply_failed))
                }
        }
    }

    fun clearDeploymentLog(result: RimeDeployState.Finished) {
        viewModelScope.launch {
            val cleared = runSafely { repository.clearDeploymentLog(result) }.getOrDefault(false)
            if (cleared) {
                dismissedResult = null
                dismissed.value = null
            }
            messageChannel.send(UiMessage(if (cleared) R.string.logs_cleared else R.string.logs_clear_failed))
        }
    }

    fun dismissDeployment() {
        val state = repository.deploy.value
        if (state is RimeDeployState.Finished) {
            dismissedResult = state
            dismissed.value = state
        }
    }

    private fun loadEngine() {
        _loadFailure.value = null
        viewModelScope.launch {
            runSafely {
                repository.refresh()
            }.onFailure { _loadFailure.value = failureReason(it) }
        }
    }

    /** Runs [action] for the home screen and reports a failure through [messages]. */
    private fun launchAction(@StringRes failed: Int, action: suspend () -> Unit) {
        viewModelScope.launch {
            runSafely { action() }
                .onFailure { messageChannel.send(UiMessage(failed, failureReason(it))) }
        }
    }

    private fun visibleDeployment(): RimeDeployState {
        val state = repository.deploy.value
        return if (state === dismissedResult) RimeDeployState.Idle else state
    }

    private fun updatePending(pending: List<String> = _pendingSchemas.value) {
        _pendingSchemas.value = pending
        _hasPendingChanges.value = pending != storedSchemas
    }

    /**
     * Follows a changed stored list unless the user is editing; an edited list never keeps a
     * schema that is neither installed nor still selected.
     */
    private fun onSchemasReady(state: RimeSchemaState.Ready) {
        val available = state.available.mapTo(HashSet()) { it.schemaId }
        val previous = storedSchemas
        storedSchemas = state.selected
        val pending = _pendingSchemas.value
        updatePending(
            if (pending == previous) state.selected
            else pending.filter { it in available || it in state.selected }
        )
    }

    private companion object {
        /** Process-wide like the repository, so a dismissed result stays dismissed. */
        var dismissedResult: RimeDeployState.Finished? = null
    }
}
