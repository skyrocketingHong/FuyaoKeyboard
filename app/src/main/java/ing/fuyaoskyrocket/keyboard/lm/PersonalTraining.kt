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
    private val scheduler get() = appContext.getSystemService(JobScheduler::class.java)
    private val automatic get() = AppPrefs.getInstance().keyboard.lmTrain.getValue()
    val state = MutableStateFlow(PersonalRun())
    @Volatile var typing = false
    private var task: Job? = null

    fun schedule() {
        if (!ModelPolicy.learning() || !automatic) return
        val service = ComponentName(appContext, PersonalJobService::class.java)
        scheduler?.schedule(JobInfo.Builder(ID,service).setRequiresCharging(true).setRequiresDeviceIdle(true)
            .setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true).build())
    }

    fun settingsChanged() {
        stop()
        if (!ModelPolicy.learning() || !automatic) scheduler?.cancel(ID) else schedule()
    }

    fun reset() {
        stop()
        state.value = PersonalRun()
    }

    @Synchronized fun stop() { task?.cancel() }

    @Synchronized fun start(background: Boolean = false): Job? {
        if (task?.isCompleted == false || !ModelPolicy.learning() || background && !automatic) return null
        val ticket = ModelPolicy.current
        state.value = PersonalRun(running=true)
        val job = KeyboardApplication.getInstance().coroutineScope.launch(Dispatchers.Default, start=CoroutineStart.LAZY) {
            val power = appContext.getSystemService(PowerManager::class.java)
            val battery = appContext.getSystemService(BatteryManager::class.java)
            fun checkResources() {
                ensureActive()
                if (!ModelPolicy.learning(ticket) || typing || power == null || power.isPowerSaveMode ||
                    power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE ||
                    battery == null || background && !battery.isCharging ||
                    !battery.isCharging && battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) < 20) {
                    throw CancellationException()
                }
            }
            try {
                checkResources()
                val revision = LocalLearning.revision.value
                val snapshot = LocalLearning.view()
                val candidate = fitPersonal(snapshot.receipts, snapshot.versions.firstOrNull()) {
                    checkResources()
                    state.value = PersonalRun(running=true,progress=it)
                }
                checkResources()
                val result = when {
                    candidate == null -> "INSUFFICIENT"
                    !candidate.passed -> "RETAINED"
                    else -> {
                        LocalLearning.activate(candidate,revision,ticket)
                        "ACTIVE"
                    }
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
    private var running: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val job = PersonalTraining.start(background=true) ?: return false
        running = job
        job.invokeOnCompletion {
            mainExecutor.execute {
                if (running === job) {
                    running = null
                    jobFinished(params,it is CancellationException && ModelPolicy.learning())
                }
            }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        running = null
        return ModelPolicy.learning()
    }
}
