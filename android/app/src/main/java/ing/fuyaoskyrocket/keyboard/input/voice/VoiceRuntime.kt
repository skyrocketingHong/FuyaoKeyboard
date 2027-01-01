// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import android.content.Context
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class EngineState(
    val backend: Device? = null, val version: String = "", val loaded: Long = 0,
    val idle: Long = 0, val releaseAt: Long = 0, val released: Release? = null
)

internal fun releaseDelay(seconds: Int, idleMs: Long): Long? =
    if (seconds < 0) null else (seconds * 1000L - idleMs).coerceAtLeast(0)

/** The mutex covers the entire operation, including final decode, cancellation and file replacement. */
internal object VoiceRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val context: Context get() = KeyboardApplication.getInstance()
    val files by lazy { ModelFiles(context) }
    val history by lazy { VoiceHistory(files.root) }
    val status = MutableStateFlow(EngineState())
    val busy = MutableStateFlow<Action?>(null)
    private var timer: Job? = null
    private var connection: EngineConnection? = null
    private var configuration: ModelChoice? = null
    private var engine: IOfflineEngine? = null
    @Volatile private var owner: Job? = null

    internal suspend fun <T> stableFiles(action: suspend () -> T): T = lock.withLock {
        unload(Release.Manual)
        action()
    }

    internal suspend fun prepareRestore(directory: File, tokens: File, archive: File) {
        val asset = requireNotNull(files.contextModel)
        archive.verify(asset.bytes, asset.sha)
        val choice = voicePrefs.choice()
        try {
            BinaryCache(directory, files.key).build({ target ->
                unpackContext(archive, asset.url.substringAfterLast('/').removeSuffix(".tar.bz2"), target)
            }, { binary ->
                start(choice, Device.Htp, files.qnn, binary, Trace(Action.Prepare, choice, now()), Startup.Cold, tokens)
            })
        } finally {
            unload(Release.Manual)
        }
    }

    fun release(reason: Release, cancel: Boolean = false) {
        if (cancel) owner?.cancel()
        scope.launch { lock.withLock { unload(reason) } }
    }

    fun submitted(trace: Trace, since: Long) {
        val delivered = now()
        scope.launch { lock.withLock { runCatching { history.update(trace, since, delivered) } } }
    }

    fun disconnected(link: EngineConnection) {
        scope.launch {
            lock.withLock {
                if (link === connection && !link.alive) unload(Release.Fault)
            }
        }
    }

    fun reschedule() {
        scope.launch { lock.withLock { schedule(status.value.idle) } }
    }

    private fun unload(reason: Release) {
        timer?.cancel()
        timer = null
        val released = if (connection != null || reason != Release.Switch) reason else status.value.released
        connection?.close()
        connection = null
        engine = null
        configuration = null
        status.value = EngineState(released = released, loaded = status.value.loaded)
    }

    private fun schedule(idle: Long = now()) {
        timer?.cancel()
        if (engine == null) return
        val delayMs = releaseDelay(voicePrefs.idleSeconds(), (now() - idle) / 1_000_000)
        if (delayMs == 0L) return unload(Release.Idle)
        status.value = status.value.copy(idle = idle, releaseAt = delayMs?.let { now() + it * 1_000_000 } ?: 0)
        timer = delayMs?.let {
            scope.launch {
                delay(it)
                lock.withLock { if (status.value.idle == idle) unload(Release.Idle) }
            }
        }
    }

    suspend fun <T> exclusive(trace: Trace, run: suspend VoiceRuntime.() -> T): T = withContext(Dispatchers.IO) {
        if (!lock.tryLock()) fail(Problem.Busy)
        owner = currentCoroutineContext().job
        busy.value = trace.action
        val usesModel = trace.action !in listOf(Action.Microphone, Action.ClearHistory)
        try {
            if (usesModel) timer?.cancel()
            run()
        } catch (e: Exception) {
            trace.record.failure = e.problem(Problem.Storage)
            throw e
        } finally {
            try {
                if (usesModel) {
                    if (connection?.alive == false) unload(Release.Fault) else schedule()
                }
                if (trace.action !in setOf(Action.Release, Action.ClearCache, Action.Delete, Action.ClearHistory) &&
                    owner?.isActive == true) {
                    runCatching { history.save(trace.finish()) }
                }
            } finally {
                owner = null
                busy.value = null
                lock.unlock()
            }
        }
    }

    suspend fun manage(action: Action, trace: Trace, progress: ModelProgress): String? = exclusive(trace) {
        val choice = voicePrefs.choice()
        when (action) {
            Action.Release -> unload(Release.Manual)
            Action.ClearCache -> {
                unload(Release.Manual)
                files.cache.clear()
                files.official.delete()
                files.failed = false
            }
            Action.Delete -> {
                unload(Release.Manual)
                java.nio.file.Files.deleteIfExists(files.cpu.toPath())
                files.staging.deleteRecursively()
            }
            Action.ClearHistory -> history.save(null)
            Action.Download -> {
                unload(Release.Switch)
                files.assets(true, progress)
                fetchCpu(choice, trace, progress)
                if (choice.device != Device.Cpu) unload(Release.Switch)
                files.failed = false
            }
            Action.Probe, Action.Rebuild, Action.Prepare, Action.Load, Action.Test -> {
                if (action == Action.Probe || action == Action.Rebuild) {
                    unload(Release.Switch)
                    files.failed = false
                }
                if (action == Action.Probe && !files.ready(choice.device)) {
                    if (choice.device == Device.Htp) files.issue?.let { fail(it) }
                    return@exclusive null
                }
                val request = if (action == Action.Rebuild) choice.copy(device = Device.Htp) else choice
                load(request, trace, allowPrepare = action == Action.Prepare || action == Action.Rebuild, progress)
                if (action == Action.Test) {
                    val pcm = context.assets.open("voice/jfk.pcm").use { it.readBytes() }
                    val raw = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
                    val audio = FloatArray(pcm.size / 2) { raw.short / 32768f }
                    progress(Stage.Recognizing, 0)
                    return@exclusive decode(audio, choice, trace)
                }
            }
            else -> error("Not a management action")
        }
        null
    }

    private suspend fun start(choice: ModelChoice, device: Device, model: File, binary: File?,
                              trace: Trace, cold: Startup, tokens: File = files.tokens) {
        unload(Release.Switch)
        val link = EngineConnection(context)
        try {
            val api = link.connect()
            val before = api.memory()[0]
            val begin = now()
            // On a cache hit pass only the binary. A disappearing file must not trigger a live compile.
            val source = if (device == Device.Htp && cold == Startup.Cold) "" else model.path
            val build = api.open(source, tokens.path, binary?.path.orEmpty(), choice.language.code, choice.itn)
            trace.mark(if (cold == Startup.Compile) Metric.Compile else Metric.Init, begin)
            currentCoroutineContext().ensureActive()
            val (after, native) = api.memory()
            trace.put(Metric.PssBefore, before)
            trace.put(Metric.PssAfter, after)
            trace.put(Metric.PssDelta, after - before)
            trace.put(Metric.NativeHeap, native)
            trace.record.initialized = device
            trace.record.startup = cold
            engine = api
            connection = link
            configuration = choice
            status.value = EngineState(device, build, System.currentTimeMillis(), released = status.value.released)
        } catch (e: Throwable) {
            link.close()
            throw e
        }
    }

    private suspend fun fetchCpu(choice: ModelChoice, trace: Trace, progress: ModelProgress) {
        try {
            var checkStart = now()
            files.download({ stage, bytes ->
                if (stage == Stage.Checking) checkStart = now()
                progress(stage, bytes)
            }) { cpu ->
                trace.mark(Metric.Check, checkStart)
                progress(Stage.Loading, 0)
                start(choice, Device.Cpu, cpu, null, trace, Startup.Cold)
            }
        } catch (e: Exception) {
            unload(Release.Fault)
            fail(e.problem(Problem.Cpu))
        }
    }

    private suspend fun cpu(choice: ModelChoice, trace: Trace, install: Boolean, progress: ModelProgress) {
        try {
            val begin = now()
            if (files.cpu.length() != CPU_BYTES || files.cpu.digest() != CPU_SHA) {
                if (!install) fail(Problem.Integrity)
                fetchCpu(choice, trace, progress)
            } else {
                trace.mark(Metric.Check, begin)
                progress(Stage.Loading, 0)
                start(choice, Device.Cpu, files.cpu, null, trace, Startup.Cold)
            }
        } catch (e: Exception) {
            unload(Release.Fault)
            fail(e.problem(Problem.Cpu))
        }
    }

    suspend fun load(choice: ModelChoice, trace: Trace, allowPrepare: Boolean, progress: ModelProgress) {
        if (trace.action == Action.Prepare) files.failed = false
        val blocked = files.issue ?: if (files.failed) Problem.Htp else null
        if (choice.device == Device.Auto) trace.record.fallback = blocked
        val device = choose(choice.device, blocked != null)
        if (configuration == choice && connection?.alive == true && status.value.backend == device &&
            trace.action !in listOf(Action.Rebuild, Action.Prepare)) {
            trace.record.startup = Startup.Hot
            trace.record.initialized = device
            status.value = status.value.copy(idle = 0, releaseAt = 0)
            trace.mark(Metric.EngineReady)
            return
        }
        unload(Release.Switch)
        progress(Stage.Checking, 0)
        val begin = now()
        files.cache.sweep()
        files.assets(allowPrepare, progress)
        if (device == Device.Htp) {
            try {
                files.verifyQnn()
                val binary = if (trace.action == Action.Rebuild) null else files.cache.checked()
                trace.mark(Metric.Check, begin)
                if (binary == null) {
                    if (!allowPrepare) fail(Problem.Integrity)
                    prepareGraph(choice, trace, progress)
                } else {
                    progress(Stage.Loading, 0)
                    try {
                        start(choice, device, files.qnn, binary, trace, Startup.Cold)
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        if (!allowPrepare) throw e
                        prepareGraph(choice, trace, progress)
                    }
                }
                files.failed = false
            } catch (e: Exception) {
                unload(Release.Fault)
                val cause = e.problem(Problem.Htp)
                if (cause == Problem.Htp || cause == Problem.Integrity) files.failed = true
                // A failed NPU preparation must not initiate a second, unrequested 228 MiB transfer.
                if (choice.device != Device.Auto || files.cpu.length() != CPU_BYTES) fail(cause)
                trace.record.fallback = cause
                cpu(choice, trace, false, progress)
            }
        } else {
            cpu(choice, trace, allowPrepare, progress)
        }
        trace.mark(Metric.EngineReady)
    }

    private suspend fun prepareGraph(choice: ModelChoice, trace: Trace, progress: ModelProgress) {
        files.cache.build(compile = { temp ->
            if (files.universal) {
                files.space(512L shl 20)
                progress(Stage.Compiling, 0)
                start(choice, Device.Htp, files.qnn, temp, trace, Startup.Compile)
            } else {
                files.installContext(temp, progress)
            }
        }, reload = { temp ->
            progress(Stage.Loading, 0)
            start(choice, Device.Htp, files.qnn, temp, trace, Startup.Cold)
            if (files.universal) trace.record.startup = Startup.Compile
        })
    }

    fun resetVad(trace: Trace): Int {
        val begin = now()
        return checkNotNull(engine).resetVad(files.vad.path).also { trace.mark(Metric.Vad, begin) }
    }

    fun probability(frame: FloatArray) = checkNotNull(engine).probability(frame)

    suspend fun decode(samples: FloatArray, choice: ModelChoice, trace: Trace): String {
        currentCoroutineContext().ensureActive()
        val device = checkNotNull(status.value.backend)
        val begin = now()
        val bytes = try {
            checkNotNull(engine).decode(samples)
        } catch (e: Exception) {
            unload(Release.Fault)
            if (device == Device.Cpu) fail(Problem.Cpu)
            files.failed = true
            if (choice.device != Device.Auto || files.cpu.length() != CPU_BYTES) fail(Problem.Htp)
            trace.record.fallback = Problem.Htp
            cpu(choice, trace, false) { _, _ -> }
            resetVad(trace)
            return decode(samples, choice, trace)
        }
        trace.inference(device, samples.size, elapsed(begin))
        return bytes.decodeToString().replace('▁', ' ').trim()
    }
}
