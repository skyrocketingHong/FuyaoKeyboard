/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.lm.HistoryRefresh
import ing.fuyaoskyrocket.keyboard.lm.PersonalTraining
import ing.fuyaoskyrocket.keyboard.daemon.RimeConnection
import ing.fuyaoskyrocket.keyboard.daemon.RimeDaemon
import ing.fuyaoskyrocket.keyboard.rime.backup.BackupAfterMergeException
import ing.fuyaoskyrocket.keyboard.rime.backup.RimeSyncArchive
import ing.fuyaoskyrocket.keyboard.rime.backup.localSyncDirectory
import ing.fuyaoskyrocket.keyboard.rime.backup.renameInstallation
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Busy is raised before opening a history file. A manual request can wait for a short startup
 * or session reservation. Scheduled jobs already have their own deferral mechanism. */
internal suspend fun <T> awaitTrainingSlot(manual: Boolean, onWait: () -> Unit, read: suspend () -> T): T {
    var waits = 0
    while (true) {
        try {
            return read()
        } catch (busy: RimeInputBusyException) {
            if (!manual || waits >= 20) throw busy
            if (waits++ == 0) onWait()
            delay(250L)
        }
    }
}

sealed interface RimeEngineState {
    data object Unloaded : RimeEngineState
    data object Loading : RimeEngineState
    data class Ready(val version: String, val directories: RimeDirectories) : RimeEngineState
    data class Failed(val message: String) : RimeEngineState
}

sealed interface RimeSchemaState {
    data object Loading : RimeSchemaState
    data class Ready(
        val available: List<RimeSchemaInfo>,
        val selected: List<String>,
        val current: String?,
        val removedCount: Int,
        val removable: Set<String>
    ) : RimeSchemaState

    /** The engine is not loaded, or is deploying. */
    data class Unavailable(val reason: String) : RimeSchemaState
    data class Failed(val message: String) : RimeSchemaState
}

sealed interface RimeDeployState {
    data object Idle : RimeDeployState
    data class Running(val full: Boolean) : RimeDeployState
    data class Finished(
        val full: Boolean,
        val success: Boolean,
        val log: String,
        val errors: List<String>
    ) : RimeDeployState
}

// Order matches deployment_outcome.h.
private enum class RimeDeploymentOutcome { Pending, Success, NoChanges, Failed }

/**
 * The Rime management core, shared by the settings UI and the IME in one process.
 *
 * Operations are serialized: one runs at a time and [busy] is true while it does.
 * Everything that touches librime runs on the engine dispatcher.
 */
object RimeRepository {

    private const val MAINTENANCE_POLL_INTERVAL_MS = 250L
    // the flag may be unset for a moment around a trigger, so idle needs two readings in a row
    private const val MAINTENANCE_IDLE_CONFIRMATIONS = 2
    private const val STDERR_DRAIN_DELAY_MS = 300L
    private const val MAINTENANCE_TIMEOUT_MS = 10 * 60 * 1000L

    private const val ENGINE_UNAVAILABLE = "Could not initialize librime"
    private const val API_UNAVAILABLE = "The librime API is unavailable"

    /** Rime user directory: `<externalFilesDir>/data/rime`. */
    val rimeDir: File = KeyboardApplication.getInstance().directBootAwareContext.let { context ->
        File(context.getExternalFilesDir(null) ?: context.filesDir, "data/rime")
    }

    val files = RimeFiles(rimeDir)

    private val _engine = MutableStateFlow<RimeEngineState>(RimeEngineState.Unloaded)
    val engine: StateFlow<RimeEngineState> = _engine.asStateFlow()

    private val _schemas = MutableStateFlow<RimeSchemaState>(RimeSchemaState.Loading)
    val schemas: StateFlow<RimeSchemaState> = _schemas.asStateFlow()

    /** True while librime reports maintenance mode (deploy in progress). */
    private val _maintenance = MutableStateFlow(false)
    val maintenance: StateFlow<Boolean> = _maintenance.asStateFlow()

    /** A repository operation is running. */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _deploy = MutableStateFlow<RimeDeployState>(RimeDeployState.Idle)
    val deploy: StateFlow<RimeDeployState> = _deploy.asStateFlow()

    private val _deploymentLog = MutableStateFlow("")
    val deploymentLog: StateFlow<String> = _deploymentLog.asStateFlow()

    // lazy: reading rimeDir or files must not start librime. The connection is never closed.
    private val connection: RimeConnection by lazy {
        RimeDaemon.connect(RimeRepository::class.java.name)
    }

    private val mutex = Mutex()

    // The cycle in progress, or the last one that ran. Callers that arrive while a
    // cycle runs wait on it. Written only while [mutex] is held.
    @Volatile
    private var deployCycle: CompletableDeferred<RimeDeployState.Finished>? = null

    /** Starts librime if needed. Returns true when the engine is loaded. */
    suspend fun ensureEngine(): Boolean = guarded { ensureEngineLoaded(connection) }

    /** Wait for recovery and any concurrent installation before checking the active configuration. */
    suspend fun hasUsableSchema(): Boolean = guarded {
        val api = connection
        awaitIdleBeforeChange(api)
        api.runOnReady { rimeHasUsableSchema() }
    }

    /** Prefer the live session after a keyboard language switch. Never infer a schema while deploying. */
    internal fun activeSchemaId(): String? {
        if (busy.value || maintenance.value) return null
        return connection.runImmediately { activeSchemaCached?.schemaId?.takeIf { it.isNotBlank() && !it.startsWith("native:") } }
            ?: (schemas.value as? RimeSchemaState.Ready)?.current
    }

    internal suspend fun toolbarOptions(): List<RimeMenuSwitch> = guarded {
        if (!ensureEngineLoaded(connection)) emptyList() else connection.runOnReady { toolbarSwitches() }
    }

    /** Re-reads engine status, the schema lists and the current schema. */
    suspend fun refresh() = guarded {
        val api = connection
        if (ensureEngineLoaded(api)) awaitIdleBeforeChange(api)
        refreshLocked(api)
    }

    /** Writes the enabled, ordered schema list (default.custom.yaml), then performs a light reload. */
    suspend fun setSelectedSchemas(ids: List<String>): Boolean = guarded {
        val api = connection
        if (ids.isEmpty() || !ensureEngineLoaded(api)) {
            false
        } else {
            awaitIdleBeforeChange(api)
            val saved = api.runOnReady { rimeSetSelectedSchemas(ids) }
            if (saved) {
                requireSuccessfulDeployment(runTrackedDeploy(full = false))
            }
            saved
        }
    }

    /** The settings screen and the keyboard switcher use the same serialized, verified selection. */
    suspend fun activateProfile(id: String): Boolean {
        if (id.isBlank() || busy.value) return false
        return guarded { connection.runOnReady { selectInputSchema(id) } }
    }

    private val schemaArchive by lazy {
        SchemaArchive(files, KeyboardApplication.getInstance().noBackupFilesDir.resolve("rime-schemas"))
    }

    /** Called before opening librime, including an initialization retry after a failed rollback. */
    internal fun recoverSchemaChange(): Boolean = schemaArchive.recover()

    suspend fun removeSchemas(ids: Set<String>) {
        require(ids.isNotEmpty())
        changeSchemas(ids)
    }

    suspend fun restoreSchemas() = changeSchemas(emptySet())

    /** A single lock and deployment cover the batch of user schema changes. */
    private suspend fun changeSchemas(remove: Set<String>) = withWorkspace {
        val api = connection
        val app = KeyboardApplication.getInstance()
        val available = api.runOnReady { rimeGetAvailableSchemas() }
        val selected = api.runOnReady { rimeGetSelectedSchemas() }
        val current = api.runOnReady { rimeGetPreviousSchema() }
        val restoring = remove.isEmpty()
        val remaining = selected.filterNot { it in remove }
        val fallback = remaining.firstOrNull { id -> available.any { it.schemaId == id } }
        if (!restoring && fallback == null) throw IOException(app.getString(R.string.rime_keep_one_schema))

        withContext(NonCancellable + Dispatchers.IO) {
            if (!restoring && !schemaArchive.removable(available).containsAll(remove)) {
                throw IOException(app.getString(R.string.schema_protected))
            }
            val local = if (restoring) schemaArchive.archivedIds() else remove
            if (local.isEmpty()) return@withContext
            if (restoring && local.any { files.exists("$it.schema.yaml") }) {
                throw IOException(app.getString(R.string.schema_restore_conflict))
            }
            val changeSelection = remaining != selected
            val switchCurrent = current != null && current in remove
            suspend fun deployOnce() = requireSuccessfulDeployment(runTrackedDeploy(full = true))
            schemaArchive.change(
                userIds = local, restoring = restoring,
                changeSelection = changeSelection || switchCurrent,
                apply = {
                    if (switchCurrent && !api.runOnReady { rimeSelectSchema(checkNotNull(fallback)) }) {
                        throw IOException(app.getString(R.string.rime_apply_failed))
                    }
                    if (changeSelection && !api.runOnReady { rimeSetSelectedSchemas(remaining) }) {
                        throw IOException(app.getString(R.string.rime_apply_failed))
                    }
                    deployOnce()
                    val after = api.runOnReady { rimeGetSelectedSchemas() }
                    val installed = api.runOnReady { rimeGetAvailableSchemas() }
                    val expectedOrder = remaining.filter { id -> available.any { it.schemaId == id } }
                    if (after.any { it in remove } ||
                        after.filter { it in expectedOrder } != expectedOrder ||
                        installed.any { it.schemaId in remove } ||
                        (!restoring && installed.none { it.schemaId in after }) ||
                        (restoring && local.any { id -> installed.none { it.schemaId == id } })) {
                        throw IOException(app.getString(R.string.rime_apply_failed))
                    }
                },
                reloadAfterFailure = { deployOnce() }
            )
        }
    }

    /**
     * Full redeploy (default) or light reload; waits for maintenance to end and
     * returns the result. A call that arrives while a cycle is running returns
     * that cycle's result instead of starting a second one.
     */
    suspend fun deploy(full: Boolean = true): RimeDeployState.Finished {
        deployCycle?.takeIf { it.isActive }?.let { return it.await() }
        val seenCycle = deployCycle
        return guarded {
            val cycle = deployCycle
            if (cycle != null && cycle !== seenCycle) {
                // another caller ran a cycle while this one was waiting for the mutex
                return@guarded cycle.await()
            }
            if (full) connection.runOnReady { rimePrepareWorkspace() }
            runTrackedDeploy(full)
        }
    }

    /** A stale confirmation cannot clear a newer cycle or reset its receipt. */
    internal suspend fun clearDeploymentLog(expected: RimeDeployState.Finished): Boolean = mutex.withLock {
        if (_deploy.value !== expected || deployCycle?.isActive == true || _maintenance.value) return@withLock false
        connection.runOnReady {
            withContext(NonCancellable) {
                rimeClearNativeLog(resetOutcome = false)
                _deploymentLog.value = ""
                _deploy.value = RimeDeployState.Idle
                deployCycle = null
                true
            }
        }
    }

    /** A first install must be able to stage files before librime can start. */
    suspend fun withUpdateDeployment(action: suspend (redeploy: suspend () -> Unit) -> Unit) =
        withWorkspace(installing = true) {
            action {
                requireSuccessfulDeployment(runTrackedDeploy(full = true))
                if (!connection.runOnReady { rimeHasUsableSchema() }) {
                    throw IOException(KeyboardApplication.getInstance().getString(R.string.rime_no_usable_schema))
                }
            }
        }

    private suspend fun <T> withWorkspace(installing: Boolean = false, action: suspend () -> T): T =
        guarded { useWorkspace(installing = installing, action = action) }

    /** Called under the repository mutex. Background maintenance must never clear a live composition. */
    private suspend fun <T> useWorkspace(
        installing: Boolean = false, idleOnly: Boolean = false, training: Boolean = false, action: suspend () -> T
    ): T {
        if (idleOnly && PersonalTraining.typing) throw RimeInputBusyException()
        val api = connection
        if (installing) api.runOnReady { rimePrepareWorkspace() }
        else if (!ensureEngineLoaded(api)) throw IOException(engineFailure())
        if (idleOnly) return api.runOnReady { rimeWithIdleSession(training, action) }
        return try {
            api.runOnReady { rimeSetWorkspaceBusy(true) }
            awaitIdleBeforeChange(api)
            action()
        } finally {
            withContext(NonCancellable) { api.runOnReady { rimeSetWorkspaceBusy(false) } }
        }
    }

    /** Stop only after startup and any pending maintenance have released the user directory.
     * A successful full restore schedules process exit, so never await a stopped engine in finally.
     */
    internal suspend fun importUserData(restore: suspend () -> Unit) = guarded {
        awaitIdleBeforeChange(connection)
        withContext(NonCancellable + Dispatchers.IO) {
            RimeDaemon.stopRime()
            try {
                restore()
            } catch (failure: Throwable) {
                RimeDaemon.startRime()
                throw failure
            }
        }
    }

    /** Configuration-only backups must not merge or export any user dictionaries. */
    internal suspend fun configurationSnapshot(save: suspend () -> Unit) = guarded {
        awaitIdleBeforeChange(connection)
        save()
    }

    /** Keep the repository mutex for stable snapshot reads, without keeping the input lock. */
    internal suspend fun portableSnapshot(idleOnly: Boolean = false, save: suspend (File) -> Unit) = guarded {
        val directory = useWorkspace(idleOnly = idleOnly) {
            withContext(NonCancellable + Dispatchers.IO) {
                syncLocked(connection)
                syncDirectory(connection)
            }
        }
        save(directory)
    }

    suspend fun sync() = portableSnapshot { }

    /** Only the local databases are exported. sync_user_data would also merge other devices. */
    internal suspend fun <T> withTrainingHistory(read: (List<File>, Long) -> T): T = withContext(Dispatchers.IO) {
        if (PersonalTraining.typing) throw RimeInputBusyException()
        guarded(tryOnly = true) {
            fun databases() = checkNotNull(rimeDir.listFiles()).filter { it.name.endsWith(".userdb") }
                .map {
                    require(Files.isDirectory(it.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    RimeSyncArchive.validateDatabaseFilename(it.name + ".txt")
                }.sorted().also { require(it.size <= 4096) }
            val installed = rimeDir.listFiles().orEmpty().filter { it.name.endsWith(".schema.yaml") }
                .map { it.name.removeSuffix(".schema.yaml") }
            if (!files.hasDeployedSchema(installed) || databases().isEmpty())
                return@guarded read(emptyList(), HistoryRefresh.revision)
            val (snapshots, revision) = useWorkspace(idleOnly = true, training = true) {
                val directory = syncDirectory(connection)
                val names = databases()
                val snapshots = names.map { directory.resolve("$it.userdb.txt") }
                require(snapshots.none { Files.isSymbolicLink(it.toPath()) })
                if (HistoryRefresh.needsExport || HistoryRefresh.snapshotStale || snapshots.any { !it.isFile }) {
                    check(directory.isDirectory || directory.mkdirs())
                    HistoryRefresh.markExportPending()
                    connection.runOnReady { rimeBackupDictionaries(names) }
                    HistoryRefresh.snapshotReady()
                }
                snapshots to HistoryRefresh.revision
            }
            // Release the input session before reading the files. The repository lock protects exports.
            require(snapshots.sumOf { it.length() } <= 256L shl 20)
            read(snapshots, revision)
        }
    }

    suspend fun deviceName(): String = guarded {
        if (!ensureEngineLoaded(connection)) throw IOException(engineFailure())
        awaitIdleBeforeChange(connection)
        syncDirectory(connection).name
    }

    /** Capture only the local sync folder, while other updates are still excluded. */
    suspend fun <T> withDeviceSnapshot(
        device: String,
        snapshots: List<File> = emptyList(),
        mergeLearning: ((String) -> Unit)? = null,
        idleOnly: Boolean = false,
        afterSync: (File) -> T
    ): T = guarded {
        require(RimeSyncArchive.validDeviceName(device))
        var merged = false
        try {
            val output = useWorkspace(idleOnly = idleOnly) {
                withContext(NonCancellable + Dispatchers.IO) {
                    val api = connection
                    val current = syncDirectory(api)
                    val installation = "installation.yaml"
                    if (current.name != device) {
                        check(!idleOnly) { "Device changed during background sync" }
                        check(!Files.isSymbolicLink(rimeDir.resolve(installation).toPath()))
                        check(!current.resolveSibling(device).exists()) { "This device name is already in use" }
                        val original = files.read(installation)
                        files.write(installation, renameInstallation(original, device))
                        try {
                            syncLocked(api)
                            check(syncDirectory(api).name == device) { "Rime did not accept the device name" }
                        } catch (error: Throwable) {
                            runCatching {
                                files.write(installation, original)
                                syncLocked(api)
                            }.exceptionOrNull()?.let(error::addSuppressed)
                            throw error
                        }
                    }
                    if (snapshots.isNotEmpty()) {
                        api.runOnReady { rimeRestoreDictionaries(snapshots, mergeLearning) }
                        merged = true
                        HistoryRefresh.invalidateSnapshot()
                    }
                    if (current.name == device || merged) syncLocked(api)
                    syncDirectory(api).also { check(it.name == device) }
                }
            }
            withContext(NonCancellable + Dispatchers.IO) {
                afterSync(output)
            }
        } catch (error: Exception) {
            if (merged) throw BackupAfterMergeException(error)
            throw error
        }
    }

    private suspend fun syncDirectory(api: RimeConnection): File {
        val path = api.runOnReady { rimeSyncDirectory() } ?: throw IOException(API_UNAVAILABLE)
        return localSyncDirectory(rimeDir, path)
    }

    private suspend fun syncLocked(api: RimeConnection) {
        api.runOnReady {
            rimeClearNativeLog()
            rimeSync()
        }
        val timedOut = !waitForStartedMaintenance(api)
        if (timedOut || api.runOnReady { rimeDeploymentOutcome() } != RimeDeploymentOutcome.Success.ordinal) {
            throw IOException(KeyboardApplication.getInstance().getString(R.string.rime_deployment_result_failed))
        }
        HistoryRefresh.snapshotReady()
        refreshLocked(api)
    }

    /** Only read the last completed export for this device. Never load librime or sync here. */
    internal suspend fun <T> withLocalHistory(read: (File) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(!HistoryRefresh.snapshotStale)
            read(historyDirectory(rimeDir))
        }
    }

    /** Effective config of `configId` (patches from `<configId>.custom.yaml` included). */
    suspend fun readConfigTree(configId: String): RimeConfigNode.Object? = guarded {
        val api = connection
        if (!ensureEngineLoaded(api)) {
            null
        } else {
            awaitIdleBeforeChange(api)
            api.runOnReady { rimeGetConfigLeaves(configId) }?.let(::buildRimeConfigTree)
        }
    }

    /** Writes a file in the user dir, refreshes `default.custom.yaml`'s mtime if it exists, light reload. */
    suspend fun saveFile(relativePath: String, content: String): RimeDeployState.Finished = guarded {
        val api = connection
        val engineReady = ensureEngineLoaded(api)
        if (engineReady) awaitIdleBeforeChange(api)
        withContext(Dispatchers.IO) {
            files.write(relativePath, content)
            files.touchIfExists("default.custom.yaml")
        }
        runTrackedDeploy(full = false)
    }

    // ------------------------------------------------------------------ internals

    private suspend fun runTrackedDeploy(full: Boolean): RimeDeployState.Finished {
        val handle = CompletableDeferred<RimeDeployState.Finished>()
        deployCycle = handle
        try {
            // After the engine starts, closing the initiating screen must not let other operations race it.
            return withContext(NonCancellable) {
                runDeployCycle(full).also {
                    _deploy.value = it
                    handle.complete(it)
                }
            }
        } catch (e: Throwable) {
            if (handle.isActive) {
                val result = RimeDeployState.Finished(full, false, _deploymentLog.value, listOf(failureMessage(e)))
                _deploy.value = result
                handle.complete(result)
            }
            throw e
        }
    }

    /**
     * Runs one deploy cycle: clear the native log, trigger, poll until the
     * maintenance ends, then read the log back. The result is published before
     * it is returned.
     */
    private suspend fun runDeployCycle(full: Boolean): RimeDeployState.Finished {
        val api = connection
        // Full installation can start cold. Recovery must precede installation, never run on staged files.
        if (!full && !ensureEngineLoaded(api)) {
            return RimeDeployState.Finished(full, false, "", listOf(engineFailure()))
        }
        _deploymentLog.value = ""
        _deploy.value = RimeDeployState.Running(full)
        _schemas.value = RimeSchemaState.Loading
        val priorTimedOut = !waitForStartedMaintenance(api)
        val timedOut = if (priorTimedOut) {
            true
        } else {
            api.runOnReady {
                rimeClearNativeLog()
                if (full) rimeDeployFull() else rimeReload()
            }
            !waitForStartedMaintenance(api, captureLog = true)
        }
        if (!timedOut) {
            // give stderr time to drain through the pipe
            delay(STDERR_DRAIN_DELAY_MS)
        }
        val log = api.runOnReady { rimeReadNativeLog() }
        _deploymentLog.value = log
        val outcome = RimeDeploymentOutcome.entries.getOrNull(api.runOnReady { rimeDeploymentOutcome() })
        val context = KeyboardApplication.getInstance()
        val loaded = api.runOnReady { rimeIsEngineLoaded() }
        val errors = when {
            timedOut -> listOf(context.getString(R.string.rime_deployment_timeout))
            !loaded -> parseNativeLog(log).errors.ifEmpty { listOf(context.getString(R.string.rime_no_usable_schema)) }
            outcome == RimeDeploymentOutcome.Success -> emptyList()
            outcome == RimeDeploymentOutcome.NoChanges && !full -> parseNativeLog(log).errors
            else -> parseNativeLog(log).errors.ifEmpty {
                listOf(context.getString(R.string.rime_deployment_result_failed))
            }
        }
        val result = RimeDeployState.Finished(full, success = errors.isEmpty(), log, errors)
        if (result.success) HistoryRefresh.changed()
        if (loaded) {
            refreshSchemasQuietly(api)
        } else {
            _engine.value = RimeEngineState.Unloaded
            _schemas.value = RimeSchemaState.Unavailable(errors.first())
        }
        return result
    }

    private suspend fun waitForStartedMaintenance(api: RimeConnection, captureLog: Boolean = false): Boolean {
        return try {
            withTimeout(MAINTENANCE_TIMEOUT_MS) { awaitMaintenanceEnd(api, captureLog) }
            true
        } catch (_: TimeoutCancellationException) {
            // A timeout is an operation failure. Keep the lock until the native worker stops
            // reading and writing the workspace, before an installer can restore its backup.
            awaitMaintenanceEnd(api, captureLog)
            false
        }
    }

    /** Polls until librime reports "not in maintenance" [MAINTENANCE_IDLE_CONFIRMATIONS] times in a row. */
    private suspend fun awaitMaintenanceEnd(api: RimeConnection, captureLog: Boolean = false) {
        var idleReadings = 0
        while (idleReadings < MAINTENANCE_IDLE_CONFIRMATIONS) {
            val inMaintenance = api.runOnReady { rimeIsMaintenanceMode() }
            _maintenance.value = inMaintenance
            if (captureLog) _deploymentLog.value = api.runOnReady { rimeReadNativeLog() }
            idleReadings = if (inMaintenance) 0 else idleReadings + 1
            if (idleReadings < MAINTENANCE_IDLE_CONFIRMATIONS) {
                delay(MAINTENANCE_POLL_INTERVAL_MS)
            }
        }
    }

    private suspend fun awaitIdleBeforeChange(api: RimeConnection) {
        if (!api.runOnReady { rimeIsMaintenanceMode() }) return
        try {
            _schemas.value = RimeSchemaState.Loading
            withTimeout(MAINTENANCE_TIMEOUT_MS) { awaitMaintenanceEnd(api) }
        } catch (e: TimeoutCancellationException) {
            throw IOException("Rime maintenance did not finish", e)
        }
    }

    private fun requireSuccessfulDeployment(result: RimeDeployState.Finished) {
        if (!result.success) throw IOException(result.errors.joinToString("\n"))
    }

    /** Makes sure librime is initialized and [engine] is up to date. Returns true when it is. */
    private suspend fun ensureEngineLoaded(api: RimeConnection): Boolean {
        if (_engine.value is RimeEngineState.Ready && api.runOnReady { rimeIsEngineLoaded() }) {
            return true
        }
        _engine.value = RimeEngineState.Loading
        val loaded = api.runOnReady { rimeEnsureEngine() }
        val version = if (loaded) api.runOnReady { rimeGetVersion() } else null
        val directories = if (loaded) api.runOnReady { rimeGetDirectories() } else null
        _engine.value = when {
            !loaded -> RimeEngineState.Failed(ENGINE_UNAVAILABLE)
            version == null || directories == null -> RimeEngineState.Failed(API_UNAVAILABLE)
            else -> RimeEngineState.Ready(version, directories)
        }
        return _engine.value is RimeEngineState.Ready
    }

    private suspend fun refreshLocked(api: RimeConnection) {
        if (!ensureEngineLoaded(api)) {
            _maintenance.value = false
            _schemas.value = RimeSchemaState.Unavailable(engineFailure())
            return
        }
        val inMaintenance = api.runOnReady { rimeIsMaintenanceMode() }
        _maintenance.value = inMaintenance
        if (inMaintenance) {
            // the lists are not stable until the deployment ends
            _schemas.value = RimeSchemaState.Loading
            return
        }
        try {
            val available = api.runOnReady { rimeGetAvailableSchemas() }
            val selected = api.runOnReady { rimeGetSelectedSchemas() }
            val current = api.runOnReady { rimeGetPreviousSchema() }
            _schemas.value = withContext(Dispatchers.IO) {
                val removable = runCatching {
                    schemaArchive.removable(available)
                }.getOrElse {
                    Timber.w(it, "Cannot verify Rime schema dependencies")
                    emptySet()
                }
                RimeSchemaState.Ready(
                    available = available, selected = selected,
                    current = current?.takeIf { it in selected } ?: selected.firstOrNull(),
                    removedCount = schemaArchive.archivedIds().size,
                    removable = removable
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _schemas.value = RimeSchemaState.Failed(failureMessage(e))
            throw e
        }
    }

    /** Refreshes the schema lists after a change; the change stands even when the refresh fails. */
    private suspend fun refreshSchemasQuietly(api: RimeConnection) {
        try {
            refreshLocked(api)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Failed to refresh the rime schemas")
        }
    }

    /** Serializes operations and tracks [busy]; a failure is logged and rethrown. */
    private suspend fun <T> guarded(tryOnly: Boolean = false, block: suspend () -> T): T {
        if (tryOnly) {
            if (!mutex.tryLock()) throw RimeInputBusyException()
        } else mutex.lock()
        try {
            _busy.value = true
            return block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e !is RimeInputBusyException) Timber.e(e, "Rime repository operation failed")
            throw e
        } finally {
            _busy.value = false
            mutex.unlock()
        }
    }

    private fun engineFailure(): String =
        (_engine.value as? RimeEngineState.Failed)?.message ?: ENGINE_UNAVAILABLE

    private fun failureMessage(e: Throwable): String =
        if (e is CancellationException) "cancelled" else e.message ?: e.javaClass.simpleName
}
