// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.os.BatteryManager
import android.os.PowerManager
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.rime.RimeInputBusyException
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.awaitTrainingSlot
import ing.fuyaoskyrocket.keyboard.utils.appContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

internal enum class TrainingStage { Dictionary, WaitingForRime, Rime }

internal data class PersonalRun(val running: Boolean = false, val progress: Int = 0,
    val result: PersonalModel? = null, val message: String = "", val nativeTerms: Int = 0,
    val rimeTerms: Int = 0, val lastRun: Long = 0L, val stage: TrainingStage = TrainingStage.Dictionary)

private fun FrequencyModel.report(message: String = "", result: PersonalModel? = null) =
    PersonalRun(progress = 100, result = result, message = message, nativeTerms = native.terms,
        rimeTerms = rime.terms, lastRun = updated)

internal data class ObservedHistory(val native: Long, val rime: Long) {
    fun completed(nativeReady: Boolean, rimeReady: Boolean) =
        ObservedHistory(if (nativeReady) native else -1, if (rimeReady) rime else -1)
}

internal object PersonalTraining {
    private const val ID = 478132
    private const val PERIODIC = 478134
    private val scheduler get() = appContext.getSystemService(JobScheduler::class.java)
    private val automatic get() = AppPrefs.getInstance().keyboard.lmTrain.getValue()
    val state = MutableStateFlow(PersonalRun())
    // A late unbind from the previous IME service must not release a newer service's input gate.
    @Volatile private var inputOwner: Any? = null
    val typing get() = inputOwner != null

    @Synchronized fun beginInput(owner: Any) {
        inputOwner = owner
        stop()
    }

    @Synchronized fun finishInput(owner: Any) {
        if (inputOwner === owner) inputOwner = null
    }

    private var task: Job? = null
    @Volatile private var observed: ObservedHistory? = null

    fun weight(dictionary: String, word: String, preferences: Preferences? = null) =
        if (ModelPolicy.training()) FrequencyModelStore.current?.weight(dictionary, word, preferences) ?: 0.0 else 0.0

    private fun job(id: Int) = JobInfo.Builder(id, ComponentName(appContext, PersonalJobService::class.java))
        .setRequiresDeviceIdle(true).setRequiresBatteryNotLow(true)
        .setRequiresStorageNotLow(true).setPersisted(true)

    @Synchronized fun schedule(delayMillis: Long = 0) {
        if (!ModelPolicy.training() || !automatic) return
        runCatching {
            val service = scheduler ?: return
            // Replace old persisted jobs which still require charging.
            if (service.getPendingJob(ID)?.isRequireCharging != false &&
                service.schedule(job(ID).setMinimumLatency(delayMillis).build()) != JobScheduler.RESULT_SUCCESS)
                ModelLog.add(ModelEvent.Training,code="QUEUE_FAILED")
        }.onFailure { ModelLog.add(ModelEvent.Training,code="QUEUE_FAILED") }
    }

    // The latest fit determines the evidence and scheduling, even when an older version is active.
    private fun latestFrequency() = FrequencyModelStore.versions().maxByOrNull { it.updated }

    fun settingsChanged(startup: Boolean = false) {
        stop()
        val service = scheduler ?: return
        if (ModelPolicy.training()) {
            KeyboardApplication.getInstance().coroutineScope.launch(Dispatchers.IO) {
                val saved = latestFrequency() ?: return@launch
                if (ModelPolicy.training() && saved === latestFrequency()) {
                    state.compareAndSet(PersonalRun(), saved.report())
                }
            }
        }
        if (!ModelPolicy.training() || !automatic) {
            service.cancel(ID)
            service.cancel(PERIODIC)
            return
        }
        runCatching {
            val periodic = service.getPendingJob(PERIODIC)
            if ((periodic == null || periodic.isRequireCharging || periodic.intervalMillis != AUTO_INTERVAL) &&
                service.schedule(job(PERIODIC).setPeriodic(AUTO_INTERVAL).build()) != JobScheduler.RESULT_SUCCESS)
                ModelLog.add(ModelEvent.Training,code="QUEUE_FAILED")
            if (!startup || periodic == null || service.getPendingJob(ID)?.isRequireCharging == true) schedule()
        }.onFailure { ModelLog.add(ModelEvent.Training,code="QUEUE_FAILED") }
    }

    @Synchronized fun reset() {
        stop()
        observed = null
        FrequencyModelStore.clear()
        state.value = PersonalRun()
    }

    /** A training task may itself be waiting for this one-time migration. Never cancel it. */
    @Synchronized fun vocabularyMigrated() {
        observed = null
        // Migration moves the same observations. Recheck the combined digest without
        // discarding a user's previously selected fit or replaying the old import.
        if (!state.value.running) state.value = latestFrequency()?.report() ?: PersonalRun()
    }

    fun nativeChanged(removed: Set<String>? = null) = invalidate(native = true, removed)
    fun rimeChanged() = invalidate(native = false)

    @Synchronized private fun invalidate(native: Boolean, removed: Set<String>? = null) {
        stop()
        observed = if (native) observed?.copy(native = -1) else observed?.copy(rime = -1)
        FrequencyModelStore.invalidate(native, removed)
        state.value = latestFrequency()?.report() ?: PersonalRun()
    }

    /** Keep a manual model edit and the start of a training task mutually exclusive. */
    @Synchronized fun editVersions(action: () -> Unit) {
        check(task?.isCompleted != false && !state.value.running && !ModelPolicy.restoring)
        action()
        // Saved models come from the committed database. Only an unsuccessful fit is transient.
        if (state.value.result?.passed == true) state.value = state.value.copy(result = null, message = "")
    }

    fun editFrequencyVersion(version: Long, expected: Long, delete: Boolean) = editVersions {
        check(FrequencyModelStore.revision.value == expected)
        FrequencyModelStore.editVersion(version,delete)
        observed = null
        state.value = checkNotNull(latestFrequency()).report()
    }

    @Synchronized fun stop() { task?.cancel() }

    @Synchronized fun start(defer: ((Long) -> Unit)? = null): Job? {
        val background = defer != null
        if (task?.isCompleted == false || !ModelPolicy.training() || background && !automatic) return null
        val ticket = ModelPolicy.trainingTicket
        val prior = state.value.copy(running = false, message = "", stage = TrainingStage.Dictionary)
        state.value = prior.copy(running = true, progress = 0)
        val job = KeyboardApplication.getInstance().coroutineScope.launch(Dispatchers.Default, start=CoroutineStart.LAZY) {
            val power = appContext.getSystemService(PowerManager::class.java)
            val battery = appContext.getSystemService(BatteryManager::class.java)
            var started = 0L
            fun checkResources() {
                ensureActive()
                if ((started != 0L && System.nanoTime() - started > 120_000_000_000L) ||
                    !ModelPolicy.training(ticket) || typing || power == null || power.isPowerSaveMode ||
                    power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE ||
                    battery == null || background && !automatic ||
                    !battery.isCharging && battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) < 20) {
                    throw CancellationException()
                }
            }
            try {
                checkResources()
                // Wait for the database owner before taking any revisions or model snapshots.
                // A large one-time import has its own lifecycle and does not consume the fit budget.
                try {
                    HistoryImports.migrate()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    ModelLog.add(ModelEvent.Training, code = "MIGRATION_FAILED")
                    state.value = prior.copy(message = "MIGRATION_FAILED")
                    return@launch
                }
                started = System.nanoTime()
                checkResources()
                val previous = withContext(Dispatchers.IO) { latestFrequency() }
                val source = ObservedHistory(LocalLearning.revision.value, HistoryRefresh.revision)
                val revision = source.native
                var rimeRevision = source.rime
                val seen = observed
                if (source == seen) {
                    state.value = prior.copy(message = if (previous == null) "INSUFFICIENT" else "UNCHANGED")
                    return@launch
                }

                // Fit only real selections from the native ledger. A Rime-only change must not
                // trigger a second dictionary scan, create rival candidates or replay old inputs.
                val base = TextModels.status.value.details
                fun checkNative() {
                    checkResources()
                    if (revision != LocalLearning.revision.value || base != TextModels.status.value.details)
                        throw CancellationException()
                }
                var nativeReady = true
                val snapshot = if (seen?.native == revision) null else try {
                    withContext(Dispatchers.IO) { LocalLearning.view(training = true) }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    nativeReady = false
                    ModelLog.add(ModelEvent.Training, code = "NATIVE_UNAVAILABLE")
                    null
                }
                checkNative()
                if (defer != null) {
                    val wait = trainingDelay(maxOf(snapshot?.lastRun ?: 0L, previous?.updated ?: 0L), System.currentTimeMillis())
                    if (wait > 0L) {
                        state.value = prior
                        defer(wait)
                        return@launch
                    }
                }
                val native = when {
                    snapshot != null -> {
                        val blocked = snapshot.decisions.filterValues {
                            it.choice == Choice.Ignore || it.choice == Choice.Delete
                        }.keys
                        FrequencyWeights.native(snapshot.receipts, snapshot.frequencies, blocked, previous?.native)
                    }
                    nativeReady && previous != null -> previous.native
                    else -> FrequencyWeights()
                }
                val candidate = if (snapshot != null && snapshot.hasCoverage && !snapshot.unchanged) {
                    fitPersonal(snapshot.receipts, snapshot.versions.firstOrNull()) {
                        checkNative()
                        state.value = prior.copy(running = true, progress = it)
                    }?.copy(baseHash = base?.sha256.orEmpty(), vocabularyHash = base?.vocabularyHash.orEmpty())
                } else null
                checkNative()

                // Rime supplies only aggregate observations, after native training. Reuse its
                // source-local prior across native edits, including imports into the dictionary.
                var rimeReady = true
                val rime = if (seen?.rime == rimeRevision) previous?.rime ?: FrequencyWeights() else try {
                    state.value = state.value.copy(stage = TrainingStage.Rime)
                    awaitTrainingSlot(manual = !background, onWait = {
                        checkNative()
                        state.value = state.value.copy(stage = TrainingStage.WaitingForRime)
                    }) {
                        checkNative()
                        RimeRepository.withTrainingHistory { files, captured ->
                            checkNative()
                            state.value = state.value.copy(stage = TrainingStage.Rime)
                            rimeRevision = captured
                            FrequencyWeights.rime(files, previous?.rime, ::checkNative)
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    if (error is RimeInputBusyException && (background || native.terms == 0 && candidate == null)) throw error
                    rimeReady = false
                    ModelLog.add(ModelEvent.Training, code = "RIME_UNAVAILABLE")
                    FrequencyWeights()
                }
                fun seenAt(nativeRevision: Long) = ObservedHistory(nativeRevision, rimeRevision)
                    .completed(nativeReady, rimeReady)
                fun checkCurrent() {
                    checkNative()
                    if (rimeReady && rimeRevision != HistoryRefresh.revision) throw CancellationException()
                }
                checkCurrent()
                val frequenciesChanged = previous == null || previous.native != native || previous.rime != rime
                if (native.terms == 0 && rime.terms == 0 && candidate == null) {
                    if (!nativeReady || !rimeReady) {
                        // An inaccessible source is not an empty dictionary. Keep its saved fits
                        // and their selection, and retry the unavailable source on the next run.
                        state.value = prior.copy(message = if (nativeReady) "RIME_UNAVAILABLE" else "FAILED")
                        return@launch
                    }
                    FrequencyModelStore.clear()
                    observed = seenAt(revision)
                    state.value = PersonalRun(message = "INSUFFICIENT")
                    return@launch
                }
                fun message(result: String) = when {
                    !nativeReady -> "RIME_ONLY"
                    !rimeReady -> "NATIVE_ONLY"
                    else -> result
                }
                if (!frequenciesChanged && candidate == null) {
                    observed = seenAt(revision)
                    state.value = requireNotNull(previous).report(message("UNCHANGED"))
                    return@launch
                }
                val learned = if (frequenciesChanged && (native.terms != 0 || rime.terms != 0)) {
                    val timestamp = maxOf(System.currentTimeMillis(),(previous?.updated ?: 0L) + 1)
                    withContext(Dispatchers.IO) {
                        FrequencyModelStore.save(FrequencyModel(timestamp,native,rime),::checkCurrent)
                        checkNotNull(latestFrequency())
                    }
                } else previous
                checkCurrent()
                val result = when {
                    candidate == null -> "FREQUENCY"
                    candidate.passed -> {
                        LocalLearning.activate(candidate, revision, ticket)
                        "ACTIVE"
                    }
                    else -> {
                        val evidence = checkNotNull(snapshot)
                        val rollback = preferPrevious(evidence.receipts, evidence.versions)
                        checkCurrent()
                        LocalLearning.finishTraining(revision, ticket, rollback, candidate.evidenceHash)
                        if (rollback) "ROLLED_BACK" else "RETAINED"
                    }
                }
                checkResources()
                observed = seenAt(LocalLearning.revision.value)
                ModelLog.add(ModelEvent.Training, code = result, nanos = System.nanoTime() - started)
                state.value = learned?.report(message(result),candidate)
                    ?: PersonalRun(message = message(result), result = candidate)
            } catch (e: CancellationException) {
                if (state.value.running) state.value = prior.copy(message = "STOPPED")
                throw e
            } catch (_: RimeInputBusyException) {
                state.value = prior.copy(message = "BUSY")
                defer?.invoke(60_000L)
            } catch (_: Exception) {
                state.value = prior.copy(message = "FAILED")
            }
        }
        task = job
        job.invokeOnCompletion {
            if (it is CancellationException && state.value.running) state.value = prior.copy(message = "STOPPED")
        }
        job.start()
        return job
    }
}

class PersonalJobService : JobService() {
    private val running = mutableMapOf<Int, Job>()
    override fun onStartJob(params: JobParameters): Boolean {
        var delay = 0L
        val job = PersonalTraining.start { delay = it } ?: return false
        running[params.jobId] = job
        job.invokeOnCompletion {
            mainExecutor.execute {
                if (running[params.jobId] === job) {
                    running.remove(params.jobId)
                    jobFinished(params,it is CancellationException && ModelPolicy.training() &&
                        AppPrefs.getInstance().keyboard.lmTrain.getValue())
                    if (it == null && delay > 0) PersonalTraining.schedule(delay)
                }
            }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return ModelPolicy.training() && AppPrefs.getInstance().keyboard.lmTrain.getValue()
    }
}
