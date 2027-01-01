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

internal data class PersonalRun(val running: Boolean = false, val progress: Int = 0,
    val result: PersonalModel? = null, val message: String = "", val nativeTerms: Int = 0,
    val rimeTerms: Int = 0, val lastRun: Long = 0L, val waitingForRime: Boolean = false,
    val importUnavailable: Boolean = false)

private fun FrequencyModel.report(message: String = "", result: PersonalModel? = null) =
    PersonalRun(progress = 100, result = result, message = message, nativeTerms = native.terms,
        rimeTerms = rime.terms, lastRun = updated)

internal data class ObservedHistory(val native: Long, val rime: Long, val imported: Long) {
    fun sameNative(other: ObservedHistory) = native == other.native && imported == other.imported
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

    fun weight(dictionary: String, word: String) =
        if (ModelPolicy.training()) FrequencyModelStore.current?.weight(dictionary, word) ?: 0.0 else 0.0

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

    fun settingsChanged(startup: Boolean = false) {
        stop()
        val service = scheduler ?: return
        if (ModelPolicy.training()) {
            KeyboardApplication.getInstance().coroutineScope.launch(Dispatchers.IO) {
                val saved = FrequencyModelStore.load() ?: return@launch
                if (ModelPolicy.training() && saved === FrequencyModelStore.current) {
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

    fun nativeChanged(removed: Set<String>? = null) = invalidate(native = true, removed)
    fun rimeChanged() = invalidate(native = false)

    @Synchronized private fun invalidate(native: Boolean, removed: Set<String>? = null) {
        stop()
        observed = if (native) observed?.copy(native = -1) else observed?.copy(rime = -1)
        val kept = FrequencyModelStore.invalidate(native, removed)
        state.value = kept?.report() ?: PersonalRun()
    }

    @Synchronized fun stop() { task?.cancel() }

    @Synchronized fun start(defer: ((Long) -> Unit)? = null): Job? {
        val background = defer != null
        if (task?.isCompleted == false || !ModelPolicy.training() || background && !automatic) return null
        val ticket = ModelPolicy.trainingTicket
        val prior = state.value.copy(running = false, message = "", waitingForRime = false, importUnavailable = false)
        state.value = prior.copy(running = true, progress = 0)
        val job = KeyboardApplication.getInstance().coroutineScope.launch(Dispatchers.Default, start=CoroutineStart.LAZY) {
            val power = appContext.getSystemService(PowerManager::class.java)
            val battery = appContext.getSystemService(BatteryManager::class.java)
            val started = System.nanoTime()
            fun checkResources() {
                ensureActive()
                if (System.nanoTime() - started > 120_000_000_000L ||
                    !ModelPolicy.training(ticket) || typing || power == null || power.isPowerSaveMode ||
                    power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE ||
                    battery == null || background && !automatic ||
                    !battery.isCharging && battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) < 20) {
                    throw CancellationException()
                }
            }
            try {
                checkResources()
                val previous = withContext(Dispatchers.IO) { FrequencyModelStore.load() }
                val source = ObservedHistory(LocalLearning.revision.value, HistoryRefresh.revision, HistoryImports.revision)
                val revision = source.native
                var rimeRevision = source.rime
                val seen = observed
                if (source == seen) {
                    state.value = prior.copy(message = if (previous == null) "INSUFFICIENT" else "UNCHANGED")
                    return@launch
                }

                // Only authoritative data is read. Training and validation share the same immutable snapshot.
                val cachedNative = previous?.native?.takeIf { seen != null && source.sameNative(seen) }
                val snapshot = withContext(Dispatchers.IO) { LocalLearning.view(training = cachedNative == null) }
                checkResources()
                if (defer != null) {
                    val wait = trainingDelay(maxOf(snapshot.lastRun, previous?.updated ?: 0L), System.currentTimeMillis())
                    if (wait > 0L) {
                        state.value = prior
                        defer(wait)
                        return@launch
                    }
                }
                val blocked = snapshot.decisions.filterValues {
                    it.choice == Choice.Ignore || it.choice == Choice.Delete
                }.keys
                var importFailed = false
                val native = cachedNative ?: run {
                    val imported = try {
                        HistoryImports.trainingHistory()
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        importFailed = true
                        ModelLog.add(ModelEvent.Training, code = "IMPORT_UNAVAILABLE")
                        ImportedHistory.empty
                    }
                    checkResources()
                    FrequencyWeights.native(snapshot.receipts, snapshot.frequencies, blocked, previous?.native,
                        imported = imported)
                }
                // Native exclusions are enforced on native lookup, never applied to a Rime dictionary.
                var unavailable = false
                val canCompare = snapshot.hasCoverage && !snapshot.unchanged
                val rime = if (previous != null && seen?.rime == rimeRevision) previous.rime else try {
                    awaitTrainingSlot(manual = !background, onWait = {
                        checkResources()
                        state.value = prior.copy(running = true, progress = 0, waitingForRime = true)
                    }) {
                        checkResources()
                        RimeRepository.withTrainingHistory { files, captured ->
                            checkResources()
                            if (state.value.waitingForRime) state.value = prior.copy(running = true, progress = 0)
                            rimeRevision = captured
                            FrequencyWeights.rime(files, previous?.rime, ::checkResources)
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    if (error is RimeInputBusyException && (background || native.terms == 0 && !canCompare)) throw error
                    // No live editor is interrupted. Unavailable sources are retried at the next run.
                    unavailable = true
                    ModelLog.add(ModelEvent.Training, code = "RIME_UNAVAILABLE")
                    FrequencyWeights()
                }
                fun seenAt(revision: Long) = ObservedHistory(revision, if (unavailable) -1 else rimeRevision,
                    if (importFailed) -1 else source.imported)
                val base = TextModels.status.value.details
                fun checkCurrent() {
                    checkResources()
                    if (revision != LocalLearning.revision.value || !unavailable && rimeRevision != HistoryRefresh.revision ||
                        source.imported != HistoryImports.revision || base != TextModels.status.value.details)
                        throw CancellationException()
                }
                checkCurrent()
                val frequenciesChanged = previous == null || previous.native != native || previous.rime != rime
                if (native.terms == 0 && rime.terms == 0 && !canCompare) {
                    FrequencyModelStore.clear()
                    observed = seenAt(revision)
                    state.value = PersonalRun(message = if (unavailable) "RIME_UNAVAILABLE" else "INSUFFICIENT",
                        importUnavailable = importFailed)
                    return@launch
                }
                if (!frequenciesChanged && !canCompare) {
                    observed = seenAt(revision)
                    state.value = requireNotNull(previous).report(if (unavailable) "NATIVE_ONLY" else "UNCHANGED")
                        .copy(importUnavailable = importFailed)
                    return@launch
                }

                // Rime frequencies have no rival or chronology. Never invent pairs to reach MIN_PAIRS.
                val candidate = if (!canCompare) null else fitPersonal(snapshot.receipts, snapshot.versions.firstOrNull()) {
                    checkCurrent()
                    state.value = prior.copy(running = true, progress = it)
                }?.copy(baseHash = base?.sha256.orEmpty(), vocabularyHash = base?.vocabularyHash.orEmpty())
                checkCurrent()
                val learned = FrequencyModel(System.currentTimeMillis(), native, rime)
                withContext(Dispatchers.IO) { FrequencyModelStore.save(learned, ::checkCurrent) }
                checkCurrent()
                val result = when {
                    candidate == null -> "FREQUENCY"
                    candidate.passed -> {
                        LocalLearning.activate(candidate, revision, ticket)
                        "ACTIVE"
                    }
                    else -> {
                        val rollback = preferPrevious(snapshot.receipts, snapshot.versions)
                        checkCurrent()
                        LocalLearning.finishTraining(revision, ticket, rollback, candidate.evidenceHash)
                        if (rollback) "ROLLED_BACK" else "RETAINED"
                    }
                }
                checkResources()
                observed = seenAt(LocalLearning.revision.value)
                ModelLog.add(ModelEvent.Training, code = result, nanos = System.nanoTime() - started)
                state.value = learned.report(if (unavailable) "NATIVE_ONLY" else result, candidate)
                    .copy(importUnavailable = importFailed)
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
