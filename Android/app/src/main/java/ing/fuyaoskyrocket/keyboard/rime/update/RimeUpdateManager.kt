/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.nio.file.Files

internal const val RIME_INSTALL_WORK_DIR = "install"

/** Stores the installed version of each source, which is where the next update starts. */
interface LocalVersionStore {
    fun get(sourceId: String): RimeReleaseVersion?

    fun set(sourceId: String, version: RimeReleaseVersion)

    fun invalidate()
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Importing : UpdateState
    /** [total] is -1 when the size of the package is unknown, in which case [progress] stays 0. */
    data class Downloading(val progress: Float, val bytes: Long, val total: Long) : UpdateState
    data object Installing : UpdateState
    data object Deploying : UpdateState
    data class UpToDate(val version: RimeReleaseVersion) : UpdateState

    /** [local] is null when no version of the source is installed yet. */
    data class UpdateAvailable(val local: RimeReleaseVersion?, val latest: RimeReleaseVersion) : UpdateState

    /** The installed version is newer than the release; it is never replaced by an older one. */
    data class LocalNewer(val local: RimeReleaseVersion, val latest: RimeReleaseVersion) : UpdateState

    data class Success(val target: RimeReleaseVersion, val wasDiff: Boolean) : UpdateState
    data class Failed(val error: Throwable) : UpdateState

    val canCancel: Boolean
        get() = this is Checking || this is Downloading || this is Importing

    val isInProgress: Boolean
        get() = canCancel || this is Installing || this is Deploying
}

/**
 * Checks for and installs Rime config packages: latest version, package choice, download, install, version
 * bookkeeping and redeployment. Blocking work runs on [Dispatchers.IO].
 *
 * One job runs at a time. A call to [check], [update] or [installLocal] while a job is running is ignored and
 * returns an already completed [Job]. [cancel] stops retrieval; after installation starts, deployment
 * must either succeed or restore the previous files and redeploy them. Source bookkeeping is committed
 * only after deployment succeeds.
 */
class RimeUpdateManager(
    private val scope: CoroutineScope,
    private val rimeDir: File,
    private val workRoot: File,
    private val localVersions: LocalVersionStore,
    private val withDeployment: suspend (action: suspend (redeploy: suspend () -> Unit) -> Unit) -> Unit
) {
    private val installer = RimeConfigInstaller()
    private val lock = Any()
    private var runningJob: Job? = null
    private var recoveryError: Exception? = null
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    internal fun reportRecoveryFailure(error: Exception) = synchronized(lock) {
        recoveryError = error
        _state.value = UpdateState.Failed(error)
    }

    internal fun clearRecoveryFailure() {
        synchronized(lock) {
            if (recoveryError == null) return
            recoveryError = null
            _state.value = UpdateState.Idle
        }
    }

    /** Looks up the latest version of [source] and compares it with the installed one. Nothing is installed. */
    fun check(source: RimeConfigSource): Job = startJob {
        _state.value = UpdateState.Checking
        val latest = source.fetchLatestVersion()
        val local = withContext(Dispatchers.IO) { localVersionOf(source) }
        _state.value = when (val choice = choosePackage(local, latest)) {
            PackageChoice.UpToDate -> UpdateState.UpToDate(latest)
            is PackageChoice.LocalNewer -> UpdateState.LocalNewer(choice.local, latest)
            is PackageChoice.Full -> UpdateState.UpdateAvailable(local, latest)
            is PackageChoice.Diff -> UpdateState.UpdateAvailable(choice.from, latest)
        }
    }

    /** Brings [source] to its latest version, or reports that there is nothing to do. */
    fun update(source: RimeConfigSource, forceFull: Boolean = false): Job = startJob {
        _state.value = UpdateState.Checking
        val latest = source.fetchLatestVersion()
        val local = withContext(Dispatchers.IO) { localVersionOf(source) }
        when (val choice = choosePackage(local, latest)) {
            PackageChoice.UpToDate -> if (forceFull) {
                withDownloadDirectory { installAndDeploy(source, null, latest, it) }
            } else {
                _state.value = UpdateState.UpToDate(latest)
            }
            is PackageChoice.LocalNewer -> _state.value = UpdateState.LocalNewer(choice.local, latest)
            else -> withDownloadDirectory { installAndDeploy(source, local.takeUnless { forceFull }, latest, it) }
        }
    }

    /** Reads and installs a selected package using the same queue as network updates. */
    fun installLocal(import: suspend (File) -> LocalPackageSource): Job = startJob {
        _state.value = UpdateState.Importing
        withDownloadDirectory {
            val source = import(it)
            installAndDeploy(source, null, source.target, it)
        }
    }

    fun cancel() {
        synchronized(lock) {
            if (!_state.value.canCancel) return
            runningJob?.cancel(CancellationException("Rime config update cancelled"))
        }
    }

    /** The FuyaoRime marker can also be written by the standalone updater. */
    private fun localVersionOf(source: RimeConfigSource): RimeReleaseVersion? =
        if (source.id == FuyaoRimeReleaseSource.ID) RimeConfigInstaller.readLocalVersion(rimeDir)
        else localVersions.get(source.id)

    private suspend fun installAndDeploy(
        source: RimeConfigSource,
        local: RimeReleaseVersion?,
        latest: RimeReleaseVersion,
        downloadDir: File
    ) {
        val fetched = if (source is LocalPackageSource) {
            source.fetchPackage(local, latest, downloadDir, progress = null)
        } else {
            fetch(source, local, latest, downloadDir)
        }
        val isFuyao = source.id == FuyaoRimeReleaseSource.ID ||
            source is LocalPackageSource && source.isFuyaoPackage
        try {
            deployPackage(source.id, fetched, isFuyao)
        } catch (e: InvalidPackageException) {
            if (fetched !is FetchedPackage.Diff) throw e
            Timber.w(e, "Diff package rejected by the installer, falling back to the full package")
            deployPackage(source.id, fetch(source, null, latest, downloadDir), isFuyao)
        }
    }

    private suspend fun deployPackage(sourceId: String, fetched: FetchedPackage, writeFuyaoMarker: Boolean) =
        withDeployment { redeploy ->
            val context = currentCoroutineContext()
            synchronized(lock) {
                context.ensureActive()
                _state.value = UpdateState.Installing
            }
            withContext(NonCancellable) {
                val installation = withContext(Dispatchers.IO) {
                    installer.prepare(
                        fetched.file, rimeDir, File(workRoot, RIME_INSTALL_WORK_DIR), fetched.target, writeFuyaoMarker
                    )
                }
                var versionChanged = false
                try {
                    _state.value = UpdateState.Deploying
                    redeploy()
                    withContext(Dispatchers.IO) {
                        installation.recordVersion()
                        versionChanged = true
                        localVersions.set(sourceId, installation.result.target)
                        installation.commit()
                    }
                } catch (error: Throwable) {
                    val restored = withContext(Dispatchers.IO) {
                        if (versionChanged) {
                            runCatching { localVersions.invalidate() }.onFailure(error::addSuppressed)
                        }
                        installation.rollback(error)
                    }
                    if (restored) {
                        try {
                            redeploy()
                        } catch (recoveryError: Throwable) {
                            if (error !== recoveryError) error.addSuppressed(recoveryError)
                        }
                    }
                    throw error
                }
                _state.value = UpdateState.Success(installation.result.target, installation.result.isDiff)
            }
        }

    private suspend fun withDownloadDirectory(action: suspend (File) -> Unit) {
        var directory: File? = null
        try {
            withContext(Dispatchers.IO) {
                directory = Files.createTempDirectory(Files.createDirectories(workRoot.toPath()), "download-").toFile()
            }
            action(checkNotNull(directory))
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { directory?.deleteRecursively() }
        }
    }

    private suspend fun fetch(
        source: RimeConfigSource,
        local: RimeReleaseVersion?,
        latest: RimeReleaseVersion,
        downloadDir: File
    ): FetchedPackage {
        _state.value = UpdateState.Downloading(0f, 0, -1)
        val progress = DownloadProgress { bytes, total ->
            val fraction = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
            _state.value = UpdateState.Downloading(fraction, bytes, total)
        }
        return source.fetchPackage(local, latest, downloadDir, progress)
    }

    /**
     * Runs [action] as the only job. Calls made while a job is running are ignored and get a completed [Job].
     */
    private fun startJob(action: suspend () -> Unit): Job = synchronized(lock) {
        val current = runningJob
        if (recoveryError != null || (current != null && !current.isCompleted)) return Job().apply { complete() }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val self = currentCoroutineContext()[Job]
            try {
                action()
            } catch (e: CancellationException) {
                _state.value = UpdateState.Idle
                throw e
            } catch (e: Throwable) {
                Timber.e(e, "Rime config update failed")
                _state.value = UpdateState.Failed(e)
            } finally {
                synchronized(lock) {
                    if (runningJob === self) runningJob = null
                }
            }
        }
        runningJob = job
        job.start()
        job
    }

}
