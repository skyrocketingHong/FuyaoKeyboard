/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.Process
import android.util.AtomicFile
import androidx.core.content.ContextCompat
import androidx.annotation.Keep
import androidx.core.content.edit
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.nativeime.DictionaryUpdates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import ing.fuyaoskyrocket.keyboard.input.KeyboardFallback
import kotlinx.coroutines.plus
import ing.fuyaoskyrocket.keyboard.daemon.RimeDaemon
import ing.fuyaoskyrocket.keyboard.data.clipboard.ClipboardManager
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.prefs.CRASH_LOG_KEY
import ing.fuyaoskyrocket.keyboard.utils.safeTrace
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.ui.main.LogActivity
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import ing.fuyaoskyrocket.keyboard.utils.setupForest
import ing.fuyaoskyrocket.keyboard.utils.startActivity
import ing.fuyaoskyrocket.keyboard.utils.userManager
import timber.log.Timber
import java.io.File
import kotlin.system.exitProcess

class KeyboardApplication : Application() {

    val coroutineScope = MainScope() + CoroutineName("KeyboardApplication")

    @Keep private val verboseListener = ManagedPreference.OnChangeListener<Boolean> { _, verbose ->
        Timber.setupForest(verbose)
        RimeDaemon.getFirstConnectionOrNull()?.runIfReady { setLogRule(verbose) }
    }

    @Keep private val modelListener = ManagedPreference.OnChangeListener<Any> { key, _ ->
        ModelPolicy.invalidate()
        with(AppPrefs.getInstance().keyboard) {
            if (key in setOf(inputModel.key, lmLearning.key)) LocalLearning.prepare()
            if (key in setOf(inputModel.key, lmLearning.key, lmTrain.key)) {
                ModelPolicy.trainingChanged()
                PersonalTraining.settingsChanged()
            }
        }
        RimeDaemon.getFirstConnectionOrNull()?.runIfReady { refreshModel() }
        if (key == AppPrefs.getInstance().keyboard.inputModel.key && !ModelPolicy.enabled()) {
            TextModels.cancelBenchmark()
            coroutineScope.launch(Dispatchers.IO) {
                TextModels.release()
                LocalCandidates.release()
            }
        }
    }

    private val shutdownReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_SHUTDOWN) return
            Timber.d("Device shutting down, trying to save Rime state...")
            val rimeConnection = RimeDaemon.getFirstConnectionOrNull()
                ?: return Timber.d("No active Rime connection, skipping")
            rimeConnection.runImmediately { save() }
        }
    }

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_USER_UNLOCKED) return
            if (!isDirectBootMode) return
            Timber.d("Device unlocked, app will exit now and restart to normal mode")
            RimeDaemon.getFirstConnectionOrNull()?.also {
                // try to shutdown Rime gracefully
                RimeDaemon.stopRime()
            }
            AppUtil.exit()
        }
    }

    private val restartRimeInstanceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_RESTART_RIME_INSTANCE) return
            if (RimeDaemon.getFirstConnectionOrNull() != null) {
                Timber.i("Received broadcast '${intent.action}', try to restart Rime instance ...")
                RimeDaemon.restartRime()
            } else {
                Timber.i("Received broadcast '${intent.action}', but there's no Rime instance")
            }
        }
    }

    var isDirectBootMode = false
        private set

    val directBootAwareContext: Context
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isDirectBootMode) {
            createDeviceProtectedStorageContext()
        } else {
            applicationContext
        }

    private fun isWorkerProcess() = Process.isIsolated() || getProcessName() == "$packageName:inference" ||
        getProcessName() == "$packageName:text_projection" ||
        (BuildConfig.DEBUG && getProcessName() == "$packageName:fuyao_error")

    override fun onCreate() {
        super.onCreate()
        if (isWorkerProcess()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !userManager.isUserUnlocked) {
            isDirectBootMode = true
            registerReceiver(unlockReceiver, IntentFilter(Intent.ACTION_USER_UNLOCKED))
        }
        val ctx = directBootAwareContext

        if (!BuildConfig.DEBUG) {
            Thread.setDefaultUncaughtExceptionHandler { _, e ->
                val crashTime = System.currentTimeMillis()
                val sharedPreferences = ctx.getSharedPreferences("${ctx.packageName}_preferences", android.content.Context.MODE_PRIVATE)
                if (!sharedPreferences.getBoolean(CRASH_LOG_KEY, true)) exitProcess(10)
                val lastCrashTimePrefKey = "last_crash_time"
                val lastCrashTime = sharedPreferences.getLong(lastCrashTimePrefKey, -1L)
                // make sure it was written to persistent storage
                sharedPreferences.edit(commit = true) {
                    putLong(lastCrashTimePrefKey, crashTime)
                }
                if (crashTime - lastCrashTime <= 10_000L) {
                    // continuous crashes within 10 seconds, maybe in a crash loop. just bail
                    exitProcess(10)
                }
                val truncated = ("Fuyao Keyboard ${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_GIT_HASH.take(8)})\n" + safeTrace(e)).let {
                    if (it.length > MAX_STACKTRACE_SIZE)
                        it.take(MAX_STACKTRACE_SIZE) + "<truncated>"
                    else
                        it
                }
                val saved = runCatching {
                    val trace = crashTraceFile(ctx)
                    val output = trace.startWrite()
                    try {
                        output.write(truncated.encodeToByteArray())
                        trace.finishWrite(output)
                    } catch (error: Exception) {
                        trace.failWrite(output)
                        throw error
                    }
                }.isSuccess
                startActivity<LogActivity> {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    putExtra(LogActivity.FROM_CRASH, true)
                    if (!saved) putExtra(LogActivity.CRASH_STACK_TRACE, truncated)
                }
                exitProcess(10)
            }
        }

        instance = this
        if (!isDirectBootMode) {
            // Capture only previous-process workspaces, before any new transfer can start.
            val abandoned = cacheDir.listFiles { file -> file.name.matches(Regex("user-data-[0-9]+")) }.orEmpty()
            if (abandoned.isNotEmpty()) coroutineScope.launch(Dispatchers.IO) {
                abandoned.forEach { it.deleteRecursively() }
            }
            ing.fuyaoskyrocket.keyboard.data.RestoreTransaction(noBackupFilesDir).recover {
                ing.fuyaoskyrocket.keyboard.lm.LocalLearning.committed(it)
            }
        }
        val sharedPrefs = ctx.getSharedPreferences("${ctx.packageName}_preferences", android.content.Context.MODE_PRIVATE)
        AppPrefs.init(sharedPrefs)
        val verbose = AppPrefs.getInstance().internal.verboseLog
        Timber.setupForest(verbose.getValue())
        verbose.registerOnChangeListener(verboseListener)
        with(AppPrefs.getInstance().keyboard) {
            listOf(inputModel, lmLearning, lmAutoWords, lmTrain, lmMemory, lmSpecial, lmSentenceLearning, lmAssociation, lmRecall, lmKeyLearning, lmContext, lmCursor, lmRight, lmNext, lmPhrases, lmCorrection, lmSentences, lmDevice, schemaProfiles, modelExclusions)
                .forEach { it.registerOnChangeListener(modelListener) }
        }

        Timber.d("isDirectBootMode=$isDirectBootMode")

        // record last pid for crash logs
        AppPrefs.getInstance().internal.pid.apply {
            val currentPid = Process.myPid()
            lastPid = getValue()
            Timber.d("Last pid is $lastPid. Set it to current pid: $currentPid")
            setValue(currentPid)
        }
        ClipboardManager.init(ctx)
        ThemeManager.init(resources.configuration)
        if (!isDirectBootMode) coroutineScope.launch {
            ing.fuyaoskyrocket.keyboard.data.LearningTransfers.initialize()
            KeyboardFallback.load(this@KeyboardApplication)
            LocalLearning.prepare()
            PersonalTraining.settingsChanged(startup = true)
            launch(Dispatchers.IO) {
                runCatching { DictionaryUpdates.schedule() }
            }
            // Awaiting callers share the same idempotent upgrade, including the first training job.
            runCatching { HistoryImports.migrate() }.onFailure {
                ModelLog.add(ModelEvent.Learning, code = "VOCABULARY_MIGRATION_FAILED")
            }
        }
        registerReceiver(shutdownReceiver, IntentFilter(Intent.ACTION_SHUTDOWN))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !isDirectBootMode) {
            AppPrefs.getInstance().syncToDeviceEncryptedStorage()
            ThemeManager.syncToDeviceEncryptedStorage()
        }
        ContextCompat.registerReceiver(
            this,
            restartRimeInstanceReceiver,
            IntentFilter(ACTION_RESTART_RIME_INSTANCE),
            PERMISSION_TEST_INPUT_METHOD,
            null,
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isWorkerProcess()) return
        if (!isDirectBootMode) ing.fuyaoskyrocket.keyboard.profiles.Profiles.refreshNames(this)
        ThemeManager.onSystemPlatteChange(newConfig)
    }

    companion object {
        private var lastPid: Int? = null
        private var instance: KeyboardApplication? = null
        fun getInstance() =
            instance ?: throw IllegalStateException("KeyboardApplication has not been created!")

        fun getLastPid() = lastPid
        private const val MAX_STACKTRACE_SIZE = 128000

        fun hasCrashStackTrace(): Boolean = crashTraceFile(getInstance().directBootAwareContext).baseFile.isFile

        fun readCrashStackTrace(): String? =
            runCatching { crashTraceFile(getInstance().directBootAwareContext).readFully().decodeToString() }
                .getOrNull()

        fun clearCrashStackTrace(): Boolean {
            val file = crashTraceFile(getInstance().directBootAwareContext)
            file.delete()
            return !file.baseFile.exists() && file.lastModifiedTime == 0L
        }

        private fun crashTraceFile(context: Context): AtomicFile =
            AtomicFile(File(context.noBackupFilesDir, "last-crash.txt"))

        const val ACTION_RESTART_RIME_INSTANCE =
            "${BuildConfig.APPLICATION_ID}.action.RESTART_RIME_INSTANCE"

        /**
         * This permission is requested by com.android.shell, makes it possible to restart
         * Rime instance from `adb shell am` command:
         * ```sh
         * adb shell am broadcast -a ing.fuyaoskyrocket.keyboard.action.RESTART_RIME_INSTANCE
         * ```
         * https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-7.0.0_r1/packages/Shell/AndroidManifest.xml#67
         *
         * other candidate: android.permission.TEST_INPUT_METHOD requires Android 14
         * https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-14.0.0_r1/packages/Shell/AndroidManifest.xml#628
         */
        const val PERMISSION_TEST_INPUT_METHOD = "android.permission.READ_INPUT_STATE"
    }
}
