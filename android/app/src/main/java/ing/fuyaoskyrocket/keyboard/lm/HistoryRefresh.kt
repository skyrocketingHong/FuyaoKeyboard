// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.rime.RimeInputBusyException
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.utils.appContext
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The history is a replaceable, local view of Rime. No remote transport or training events. */
internal object HistoryRefresh {
    private const val JOB = 478133
    val enabled get() = !KeyboardApplication.getInstance().isDirectBootMode &&
        ing.fuyaoskyrocket.keyboard.profiles.Profiles.current()?.native == false &&
        AppPrefs.getInstance().keyboard.run { lmLearning.getValue() && lmHistory.getValue() }

    fun settingsChanged() {
        val scheduler = appContext.getSystemService(JobScheduler::class.java) ?: return
        if (!enabled) {
            scheduler.cancel(JOB)
        } else if (scheduler.getPendingJob(JOB) == null) {
            scheduler.schedule(JobInfo.Builder(JOB, ComponentName(appContext, HistoryRefreshService::class.java))
                .setRequiresCharging(true).setRequiresDeviceIdle(true).setRequiresStorageNotLow(true)
                .setPeriodic(TimeUnit.HOURS.toMillis(6)).build())
        }
    }

    // A restore can finish while the regular engine is stopped. Keep pre-restore exports
    // out of the next process until the live databases have been synchronized successfully.
    private val stale get() = appContext.noBackupFilesDir.resolve("rime-history-stale")
    val snapshotStale get() = stale.exists()

    fun invalidateSnapshot() {
        stale.createNewFile()
        LocalLearning.releaseHistory()
    }

    fun snapshotReady() {
        if (stale.exists()) check(stale.delete())
    }
}

class HistoryRefreshService : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (!HistoryRefresh.enabled) return false
        val job = KeyboardApplication.getInstance().coroutineScope.launch(Dispatchers.IO) {
            try {
                RimeRepository.syncHistoryWhenIdle()
            } catch (e: CancellationException) {
                throw e
            } catch (_: RimeInputBusyException) {
                // Keep the current snapshot until the next idle period.
            } catch (_: Exception) {
                ModelLog.add(ModelEvent.Learning, code = "HISTORY_SYNC_FAILED")
            }
        }
        running = job
        job.invokeOnCompletion {
            mainExecutor.execute {
                if (running === job) {
                    running = null
                    jobFinished(params, false)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        running = null
        return HistoryRefresh.enabled
    }
}
