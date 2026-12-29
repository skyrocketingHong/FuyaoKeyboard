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
import ing.fuyaoskyrocket.keyboard.utils.appContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

internal data class PersonalRun(val running: Boolean = false, val progress: Int = 0,
    val result: PersonalModel? = null, val message: String = "")

internal object PersonalTraining {
    private const val ID = 478132
    private const val PERIODIC = 478134
    private val scheduler get() = appContext.getSystemService(JobScheduler::class.java)
    private val automatic get() = AppPrefs.getInstance().keyboard.lmTrain.getValue()
    val state = MutableStateFlow(PersonalRun())
    @Volatile var typing = false
    private var task: Job? = null

    private fun job(id: Int) = JobInfo.Builder(id, ComponentName(appContext, PersonalJobService::class.java))
        .setRequiresDeviceIdle(true).setRequiresBatteryNotLow(true)
        .setRequiresStorageNotLow(true).setPersisted(true)

    @Synchronized fun schedule(delayMillis: Long = 0) {
        if (!ModelPolicy.learning() || !automatic || KeyboardApplication.getInstance().isDirectBootMode) return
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
        if (!ModelPolicy.learning() || !automatic) {
            service.cancel(ID)
            service.cancel(PERIODIC)
            return
        }
        runCatching {
            val periodic = service.getPendingJob(PERIODIC)
            if ((periodic == null || periodic.isRequireCharging || periodic.intervalMillis != AUTO_INTERVAL) &&
                service.schedule(job(PERIODIC).setPeriodic(AUTO_INTERVAL).build()) != JobScheduler.RESULT_SUCCESS)
                ModelLog.add(ModelEvent.Training,code="QUEUE_FAILED")
        }.onFailure { ModelLog.add(ModelEvent.Training,code="QUEUE_FAILED") }
        if (!startup || service.getPendingJob(ID)?.isRequireCharging == true) schedule()
    }

    fun reset() {
        stop()
        state.value = PersonalRun()
    }

    @Synchronized fun stop() { task?.cancel() }

    @Synchronized fun start(defer: ((Long) -> Unit)? = null): Job? {
        val background = defer != null
        if (task?.isCompleted == false || !ModelPolicy.learning() || background && !automatic) return null
        val ticket = ModelPolicy.current
        state.value = PersonalRun(running=true)
        val job = KeyboardApplication.getInstance().coroutineScope.launch(Dispatchers.Default, start=CoroutineStart.LAZY) {
            val power = appContext.getSystemService(PowerManager::class.java)
            val battery = appContext.getSystemService(BatteryManager::class.java)
            val started = System.nanoTime()
            fun checkResources() {
                ensureActive()
                if (System.nanoTime() - started > 120_000_000_000L ||
                    !ModelPolicy.learning(ticket) || typing || power == null || power.isPowerSaveMode ||
                    power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE ||
                    battery == null || background && !automatic ||
                    !battery.isCharging && battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) < 20) {
                    throw CancellationException()
                }
            }
            try {
                checkResources()
                val revision = LocalLearning.revision.value
                val snapshot = LocalLearning.view()
                if (defer != null) {
                    if (snapshot.unchanged || !snapshot.hasCoverage) {
                        state.value = PersonalRun()
                        return@launch
                    }
                    val wait = trainingDelay(snapshot.lastRun,System.currentTimeMillis())
                    if (wait > 0L) {
                        state.value = PersonalRun()
                        defer(wait)
                        return@launch
                    }
                }
                val base = TextModels.status.value.details
                val candidate = fitPersonal(snapshot.receipts, snapshot.versions.firstOrNull()) {
                    checkResources()
                    state.value = PersonalRun(running=true,progress=it)
                }?.copy(baseHash = base?.sha256.orEmpty(), vocabularyHash = base?.vocabularyHash.orEmpty())
                checkResources()
                if (base != TextModels.status.value.details) throw CancellationException()
                val result = if (candidate != null && candidate.passed) {
                    LocalLearning.activate(candidate,revision,ticket)
                    "ACTIVE"
                } else {
                    val rollback = candidate != null && preferPrevious(snapshot.receipts, snapshot.versions)
                    checkResources()
                    if (candidate != null) LocalLearning.finishTraining(revision, ticket, rollback,candidate.evidenceHash)
                    if (rollback) "ROLLED_BACK" else if (candidate == null) "INSUFFICIENT" else "RETAINED"
                }
                ModelLog.add(ModelEvent.Training,code=result,nanos=candidate?.millis?.times(1000000))
                state.value = PersonalRun(progress=100,result=candidate,message=result)
            } catch (e: CancellationException) {
                state.value = PersonalRun(message="STOPPED")
                throw e
            } catch (_: Exception) {
                state.value = PersonalRun(message="FAILED")
                ModelLog.add(ModelEvent.Training,code="FAILED")
            }
        }
        task = job
        job.invokeOnCompletion {
            if (it is CancellationException && state.value.running) state.value = PersonalRun(message="STOPPED")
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
                    jobFinished(params,it is CancellationException && ModelPolicy.learning() &&
                        AppPrefs.getInstance().keyboard.lmTrain.getValue())
                    if (it == null && delay > 0) PersonalTraining.schedule(delay)
                }
            }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return ModelPolicy.learning() && AppPrefs.getInstance().keyboard.lmTrain.getValue()
    }
}
