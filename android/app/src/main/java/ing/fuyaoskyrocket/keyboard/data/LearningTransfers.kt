// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.AtomicFile
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.lm.HistoryImports
import ing.fuyaoskyrocket.keyboard.lm.ModelPolicy
import ing.fuyaoskyrocket.keyboard.lm.LocalLearning
import javax.net.ssl.HttpsURLConnection
import ing.fuyaoskyrocket.keyboard.lm.PersonalTraining
import ing.fuyaoskyrocket.keyboard.lm.TermCipher
import ing.fuyaoskyrocket.keyboard.rime.RimeInputBusyException
import ing.fuyaoskyrocket.keyboard.rime.backup.BackupPasswordException
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Transient
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Separate device-local credentials from every shared preference file and transferable backup. */
@Serializable
private data class Schedule(val config: TransferConfig, val report: TransferReport, @Transient val status: Int = 0) {
    fun view(message: Int = status) = LearningTransferState(
        config.copy(password = "", passphrase = ""), report, message
    )
}

private val TransferMode.jobId get() = if (this == TransferMode.Backup) 478135 else 478136

internal object LearningTransfers {
    private val app get() = KeyboardApplication.getInstance()
    private val scheduler get() = checkNotNull(app.getSystemService(JobScheduler::class.java))
    private val state = MutableStateFlow<Map<TransferMode, LearningTransferState>>(emptyMap())
    val states = state.asStateFlow()
    private val storageIO = Dispatchers.IO.limitedParallelism(1)
    private val initialized = CompletableDeferred<Unit>()
    private var active: Job? = null

    private fun id(mode: TransferMode) = "learning-transfer-v1-" + mode.name
    private fun file(mode: TransferMode) = AtomicFile(app.noBackupFilesDir.resolve(id(mode)))

    private fun read(mode: TransferMode): Schedule? {
        val storage = file(mode)
        if (!storage.baseFile.exists() && !storage.baseFile.resolveSibling(storage.baseFile.name + ".bak").exists()) return null
        val data = TermCipher.openBytes(id(mode), storage.readFully())
        return try {
            val saved = Json.decodeFromString<Schedule>(data.decodeToString())
            saved.config.validate(mode)
            saved.copy(config = saved.config.migrated())
        } finally { data.fill(0) }
    }

    private fun write(mode: TransferMode, value: Schedule) {
        value.config.validate(mode)
        val storage = file(mode)
        val bytes = Json.encodeToString(value).encodeToByteArray()
        val cipher = try { TermCipher.sealBytes(id(mode), bytes) } finally { bytes.fill(0) }
        val out = storage.startWrite()
        try {
            out.write(cipher)
            storage.finishWrite(out)
        } catch (error: Throwable) {
            storage.failWrite(out)
            throw error
        }
    }

    private fun schedule(mode: TransferMode, settings: Schedule?, delay: Long = 0) {
        if (settings == null || !settings.config.enabled) {
            scheduler.cancel(mode.jobId)
            return
        }
        val config = settings.config
        val interval = if (mode == TransferMode.Backup) TimeUnit.DAYS.toMillis(config.intervalDays.toLong())
            else TimeUnit.HOURS.toMillis(6)
        val due = (settings.report.lastSuccess + interval - System.currentTimeMillis()).coerceIn(0, interval)
        val job = JobInfo.Builder(mode.jobId, ComponentName(app, LearningTransferJob::class.java))
            .setMinimumLatency(maxOf(delay, due)).setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true)
            .setPersisted(true)
        if (mode == TransferMode.Backup) job.setRequiresCharging(true)
        if (config.url.isNotEmpty()) job.setRequiredNetworkType(
            if (config.wifiOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY
        )
        check(scheduler.schedule(job.build()) == JobScheduler.RESULT_SUCCESS)
    }

    fun initialize() {
        if (app.isDirectBootMode || initialized.isCompleted) return
        app.coroutineScope.launch {
            val saved = withContext(storageIO) {
                TransferMode.entries.associateWith { mode ->
                    runCatching {
                        val settings = read(mode)
                        if (settings != null && scheduler.getPendingJob(mode.jobId) == null) schedule(mode, settings)
                        settings?.view() ?: LearningTransferState()
                    }.getOrElse { LearningTransferState(message = R.string.sync_settings_error) }
                }
            }
            state.value = saved
            initialized.complete(Unit)
        }
    }

    private fun update(mode: TransferMode, done: (Boolean) -> Unit = {}, change: (Schedule?) -> Schedule?) {
        if (active?.isCompleted == false) { done(false); return }
        active = app.coroutineScope.launch {
            initialized.await()
            val oldState = state.value[mode] ?: LearningTransferState()
            state.value += mode to oldState.copy(busy = true)
            try {
                val next = withContext(storageIO) {
                    val current = if (oldState.message == R.string.sync_settings_error) null else read(mode)
                    val next = change(current)
                    if (next == null) file(mode).delete() else write(mode, next)
                    try {
                        schedule(mode, next)
                    } catch (failure: Exception) {
                        if (current == null) file(mode).delete() else write(mode, current)
                        throw failure
                    }
                    val oldUri = current?.config?.tree.orEmpty()
                    if (oldUri.isNotEmpty() && oldUri != next?.config?.tree &&
                        state.value.none { (kind, status) -> kind != mode && status.config?.tree == oldUri }) {
                        runCatching { app.contentResolver.releasePersistableUriPermission(Uri.parse(oldUri),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                    }
                    next
                }
                state.value += mode to (next?.view() ?: LearningTransferState())
                done(true)
            } catch (e: Exception) {
                state.value += mode to oldState.copy(message = R.string.sync_invalid)
                done(false)
            }
        }
    }

    fun save(mode: TransferMode, config: TransferConfig, done: (Boolean) -> Unit = {}) = update(mode, done) { current ->
        val old = current?.config
        val same = old != null && old.tree == config.tree && old.url == config.url && old.username == config.username
        val existing = if (same) checkNotNull(current).report else TransferReport()
        val settings = if (same) config.copy(source = old.source, blocked = old.blocked) else config
        Schedule(settings, existing.reconfigured(old?.parts.orEmpty(), settings.parts))
    }

    fun pause(mode: TransferMode, paused: Boolean) = update(mode) {
        checkNotNull(it).copy(config = it.config.copy(enabled = !paused))
    }

    fun block(id: String, blocked: Boolean) = update(TransferMode.Sync) {
        val current = checkNotNull(it)
        val config = current.config
        require(id in current.report.peers || !blocked && id in current.config.blocked)
        current.copy(config = config.copy(blocked = if (blocked) config.blocked + id else config.blocked - id),
            report = current.report.copy(receipts = emptyMap(), dictionaries = current.report.dictionaries - id))
    }

    fun disconnect(mode: TransferMode) = update(mode) { null }
    fun stop() { if (states.value.values.any { it.message == R.string.sync_running }) active?.cancel() }
    fun start(mode: TransferMode) { execute(mode, false) }

    internal fun execute(mode: TransferMode, scheduled: Boolean): Job? {
        if (active?.isCompleted == false) return null
        val job = app.coroutineScope.launch(start = CoroutineStart.LAZY) {
            initialized.await()
            val old = state.value.getValue(mode)
            if (old.config == null || scheduled && !old.config.enabled) return@launch
            state.value += mode to old.copy(busy = true, message = R.string.sync_running)
            var next = old
            try {
                val saved = withContext(Dispatchers.IO) {
                    val settings = withContext(storageIO) { checkNotNull(read(mode)) }
                    val config = settings.config
                    if (scheduled && !config.enabled) return@withContext settings
                    if (PersonalTraining.typing) throw RimeInputBusyException()
                    val ticket = ModelPolicy.trainingTicket
                    val deferNative = mode == TransferMode.Sync && config.languages.isNotEmpty() && !ModelPolicy.training(ticket)
                    if (deferNative && BackupPart.Dictionaries !in config.parts) throw RimeInputBusyException()
                    val network = if (config.url.isNotEmpty() && config.wifiOnly) {
                        val cm = checkNotNull(app.getSystemService(ConnectivityManager::class.java))
                        val current = cm.activeNetwork
                        val caps = cm.getNetworkCapabilities(current)
                        if (current == null || caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true ||
                            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
                            return@withContext settings.copy(status = R.string.sync_wait_wifi)
                        current
                    } else null
                    if (!BackupTransfer.gate.tryLock()) throw RimeInputBusyException()
                    try {
                        val work = Files.createTempDirectory(app.cacheDir.toPath(), "user-data-").toFile()
                        try {
                            val report = when (mode) {
                                TransferMode.Backup -> scheduledBackup(work, config, SyncFolder(Uri.parse(config.tree)), settings.report)
                                TransferMode.Sync -> {
                                    val dav = if (config.url.isEmpty()) null else
                                        SyncDav(config.url, config.username, config.password) { url ->
                                            // Pin Wi-Fi-only runs for all requests, even across a network change.
                                            if (config.wifiOnly) requireNotNull(network).openConnection(url) as HttpsURLConnection
                                            else url.openConnection() as HttpsURLConnection
                                        }
                                    val native = !deferNative && config.languages.isNotEmpty()
                                    if (native && BackupPart.PersonalMandarin in config.parts) HistoryImports.migrate()
                                    val origin = if (native) LocalLearning.eventSource() else config.source
                                    LearningExchange(work, config, settings.report, dav, origin, deferNative) {
                                        (!native || ModelPolicy.training(ticket)) && !PersonalTraining.typing
                                    }.sync(LocalLearning::merge) { LocalLearning.withSnapshot { it } }
                                }
                            }
                            val status = when {
                                deferNative -> R.string.sync_rime_only
                                report.changed -> R.string.sync_changed
                                else -> R.string.sync_no_changes
                            }
                            settings.copy(report = report, status = status).also {
                                withContext(storageIO) { write(mode, it) }
                            }
                        } finally { work.deleteRecursively() }
                    } finally { BackupTransfer.gate.unlock() }
                }
                next = saved.view()
            } catch (e: Exception) {
                next = old.copy(message = when (e) {
                    is CancellationException -> 0
                    is BackupPasswordException -> R.string.sync_bad_key
                    is SyncConflict -> R.string.sync_conflict
                    is RimeInputBusyException -> R.string.sync_blocked
                    else -> R.string.sync_failed
                })
                if (e is CancellationException) throw e
            } finally {
                state.value += mode to next
                // One-shot jobs are rescheduled after completion, never while the same service is running.
                if (!scheduled && next.report.lastSuccess != old.report.lastSuccess) reschedule(mode)
            }
        }
        active = job
        job.start()
        return job
    }

    internal fun reschedule(mode: TransferMode) {
        app.coroutineScope.launch(storageIO) {
            runCatching { schedule(mode, read(mode), TimeUnit.MINUTES.toMillis(30)) }
        }
    }
}

class LearningTransferJob : JobService() {
    private val work = mutableMapOf<Int, Job>()
    override fun onStartJob(params: JobParameters): Boolean {
        val mode = TransferMode.entries.single { it.jobId == params.jobId }
        val job = LearningTransfers.execute(mode, true)
        if (job == null) {
            LearningTransfers.reschedule(mode)
            return false
        }
        work[params.jobId] = job
        job.invokeOnCompletion {
            mainExecutor.execute {
                if (work[params.jobId] === job) {
                    work.remove(params.jobId)
                    jobFinished(params, false)
                    LearningTransfers.reschedule(mode)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work.remove(params.jobId)?.cancel()
        return true
    }
}
