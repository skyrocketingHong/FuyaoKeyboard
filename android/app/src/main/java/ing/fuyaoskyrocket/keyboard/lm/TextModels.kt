// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.RemoteException
import android.os.SharedMemory
import ing.fuyaoskyrocket.keyboard.BuildConfig
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import ing.fuyaoskyrocket.keyboard.input.voice.digest
import ing.fuyaoskyrocket.keyboard.input.voice.QAIRT
import ing.fuyaoskyrocket.keyboard.input.voice.publish
import ing.fuyaoskyrocket.keyboard.input.voice.sha256
import ing.fuyaoskyrocket.keyboard.profiles.Profiles
import ing.fuyaoskyrocket.keyboard.rime.update.writeDirectoryPackage
import ing.fuyaoskyrocket.keyboard.utils.appContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.URI
import java.net.URL
import java.nio.file.Files
import javax.net.ssl.HttpsURLConnection

private class Binding<T : Any>(private val asInterface: (IBinder) -> T) : ServiceConnection {
    private val connected = CompletableDeferred<T>()
    suspend fun await() = checkNotNull(withTimeoutOrNull(5000) { connected.await() })
    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        connected.complete(asInterface(service))
    }
    override fun onServiceDisconnected(name: ComponentName) {
        connected.completeExceptionally(IllegalStateException())
    }
    override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
    override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
}

enum class ModelDevice(override val stringRes: Int, val nativeId: Int) : ManagedPreferenceEnum {
    Auto(R.string.lm_auto, -1),
    Gpu(R.string.lm_gpu, 1), Npu(R.string.lm_npu, 2), Cpu(R.string.lm_cpu, 0);

    internal fun candidates(int8: Boolean) = when {
        !int8 || this == Cpu || this == Auto -> listOf(Cpu)
        this == Npu -> listOf(Npu, Gpu, Cpu)
        else -> listOf(Gpu, Cpu)
    }
}

internal data class Execution(
    val preferred: ModelDevice, val backend: TextBackend, val driver: String,
    val errors: List<Attempt>, val readyNanos: Long, val graphStatus: String? = null
) {
    val actual get() = backend.device
}
internal data class ModelStatus(
    val details: ModelDetails? = null, val previous: Boolean = false,
    val failed: Boolean = false, val execution: Execution? = null,
    val failures: List<Attempt> = emptyList(), val fastest: DeviceTiming? = null
)

internal data class ModelImportReceipt(val choice: ModelChoice, val selected: Boolean, val enabled: Boolean)

private data class Loaded(
    val model: CharacterModel, val execution: Execution,
    val infer: (LongArray, Int, IntArray) -> FloatArray
)
private class InferenceFailure(val code: String, val attempts: List<Attempt> = emptyList()) : Exception(code)

internal fun validModelUrl(value: String) = runCatching {
    val uri = URI(value)
    uri.scheme.equals("https", true) && !uri.host.isNullOrEmpty() && uri.rawUserInfo == null &&
        uri.port in -1..65535 && uri.port != 0
}.getOrDefault(false)

internal val modelChecksum = Regex("[0-9A-Fa-f]{64}")

/** One reader/writer lock for immutable model directories and the single remote session.
 * No caller on the Rime dispatcher waits for it. */
internal object TextModels {
    private val lock = Mutex()
    private val root get() = File(appContext.noBackupFilesDir, "keyboard-lm")
    // Debug archives stay out of stable backups, restore transactions and rollback slots.
    private val debugRoot get() = File(appContext.noBackupFilesDir, "keyboard-lm-debug")
    private val selection get() = Profiles.current()?.modelId.orEmpty()
    private var loadedSelection: String? = null
    private var inspectedSelection: String? = null
    val inventoryRevision = MutableStateFlow(0L)
    private val knowledge get() = KnowledgeStore(File(appContext.noBackupFilesDir, "keyboard-knowledge"))

    private val knowledgeSnapshot = MutableStateFlow<KnowledgeStore.Snapshot?>(null)
    val knowledgeStatus = knowledgeSnapshot.asStateFlow()
    private var knowledgeLoaded = false

    /** Only verified immutable mappings cross the lock. A native lookup never waits for inference. */
    suspend fun loadKnowledge(): KnowledgeLexicon? = withContext(Dispatchers.IO) {
        lock.withLock { readKnowledge()?.lexicon }
    }

    private suspend fun readKnowledge(): KnowledgeStore.Snapshot? {
        if (!knowledgeLoaded) {
            knowledgeSnapshot.value = try {
                knowledge.load()
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                // A corrupted optional index cannot disable a valid base dictionary or model.
                null
            }
            knowledgeLoaded = true
        }
        return knowledgeSnapshot.value
    }

    private suspend fun readLocal(dir: File) = ModelPackage.read(dir, readKnowledge(),
        allowDebug = BuildConfig.DEBUG && dir.parentFile == debugRoot)

    private var binding: Binding<ITextModel>? = null
    private var projectionBinding: Binding<IProjectionDevice>? = null
    private var remoteModel: ITextModel? = null
    private var remoteDevice: IProjectionDevice? = null
    private val preference get() = AppPrefs.getInstance().keyboard.lmDevice
    private var loaded: Loaded? = null
    private var inferenceScope = 0L
    @Volatile private var measurement: Job? = null
    private val measuring get() = measurement != null
    fun cancelBenchmark() { measurement?.cancel() }
    val status = MutableStateFlow(ModelStatus())
    @Volatile var revision = 0L
        private set

    internal suspend fun <T> stableFiles(action: suspend () -> T): T = lock.withLock { action() }

    internal fun modelFiles(directory: File): List<File> {
        val active = directory.resolve("active")
        if (!active.exists()) return emptyList()
        require(active.length() in 1..128)
        return active.readLines().also { require(it.size in 1..2 && it.distinct() == it) }.map {
            require(it.matches(Regex("model-[0-9]+")))
            directory.resolve(it)
        }
    }

    internal suspend fun checkRestore(directory: File) {
        close()
        try {
            val dirs = modelFiles(directory)
            require(dirs.isNotEmpty() && directory.listFiles()!!.toSet() == dirs.toSet() + directory.resolve("active"))
            for (dir in dirs) {
                require(dir.isDirectory && dir.listFiles()!!.all { it.isFile && it.length() <= 128L shl 20 })
                require(dir.resolve("manifest.json").length() in 1..65536)
                require(dir.resolve("vocabulary.json").length() in 1..1048576)
                require(dir.resolve("overlay").length() <= 256)
                open(ModelPackage.read(dir, allowDebug = false), preferred = ModelDevice.Cpu)
                close()
            }
        } finally {
            close()
        }
    }

    private fun slots() = ModelSlots(modelFiles(root), if (BuildConfig.DEBUG) modelFiles(debugRoot) else emptyList()) { dir ->
        runCatching { ModelPackage.describe(dir, allowDebug = BuildConfig.DEBUG && dir.parentFile == debugRoot) }.getOrNull()
    }

    private fun installed(id: String = selection) = slots().selected(id)

    suspend fun choices() = withContext(Dispatchers.IO) { lock.withLock { slots().choices } }

    private fun sweep(directory: File) {
        val keep = modelFiles(directory)
        directory.listFiles()?.filter { it.name.startsWith("model-") && it !in keep }?.forEach { it.deleteRecursively() }
    }

    private suspend fun connectModel(): ITextModel {
        val client = Binding(ITextModel.Stub::asInterface)
        check(appContext.bindService(Intent(appContext, TextModelService::class.java), client, Context.BIND_AUTO_CREATE))
        binding = client
        return client.await().also { remoteModel = it }
    }

    private suspend fun connectProjection(): IProjectionDevice {
        val client = Binding(IProjectionDevice.Stub::asInterface)
        check(appContext.bindService(Intent(appContext, ProjectionService::class.java), client, Context.BIND_AUTO_CREATE))
        projectionBinding = client
        return client.await().also { remoteDevice = it }
    }

    private fun close() {
        ModelPolicy.active.value = false
        loaded = null
        loadedSelection = null
        runCatching { remoteModel?.close() }
        runCatching { remoteDevice?.close() }
        remoteModel = null
        remoteDevice = null
        binding?.let { appContext.unbindService(it) }
        projectionBinding?.let { appContext.unbindService(it) }
        binding = null
        projectionBinding = null
    }

    suspend fun release() = withContext(Dispatchers.IO) { lock.withLock { close() } }

    suspend fun forget(scope: Long) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (loaded != null && loadedSelection != selection) close()
            loaded?.model?.codec?.paths?.forget(scope)
            if (status.value.details?.specialized == true) {
                runCatching { remoteModel?.forget(scope) }.onFailure { close() }
            }
        }
    }

    private fun failure(): String {
        if (remoteDevice?.asBinder()?.isBinderAlive == false) return "DEVICE_DISCONNECTED"
        if (remoteModel?.asBinder()?.isBinderAlive == false) return "MODEL_DISCONNECTED"
        val driver = runCatching { remoteDevice?.failure() }.getOrNull()
        val graph = runCatching { remoteModel?.failure() }.getOrNull()
        return diagnosticCode(driver?.takeIf { it.isNotBlank() } ?: graph)
    }

    private suspend fun open(
        pack: ModelPackage,
        preferred: ModelDevice = preference.getValue(),
        strict: Boolean = false,
        retry: List<Attempt> = emptyList(),
        typingTicket: Long? = null
    ): Loaded {
        fun checkMode() {
            if (typingTicket != null && !ModelPolicy.enabled(typingTicket)) throw CancellationException()
        }
        close()
        val errors = retry.toMutableList()
        val routes = preferred.backends(pack.details.int8 && retry.isEmpty(), strict, pack.details.specialized,
            if (preferred == ModelDevice.Auto) pack.profile else null)
        if (routes.isEmpty()) throw InferenceFailure("INT8_REQUIRED")
        for (backend in routes) {
            checkMode()
            currentCoroutineContext().ensureActive()
            val start = System.nanoTime()
            ModelLog.add(ModelEvent.Open, backend, pack.details)
            var stage = "MODEL_BIND"
            try {
                val remote = connectModel()
                checkMode()
                val hardware = backend != TextBackend.Cpu
                val projection = if (hardware) {
                    stage = "DEVICE_BIND"
                    connectProjection()
                } else null
                stage = "ARENA"
                val arena = if (hardware) SharedMemory.create("text-projection", PROJECTION_BYTES) else null
                val driver = arena.use {
                    stage = "DEVICE_START"
                    val graphLayers = if (pack.details.specialized) pack.details.graphCode else 0
                    val cacheKey = if (graphLayers != 0 && backend == TextBackend.Htp)
                        deviceFingerprint(pack.details.sha256) else ""
                    val name = if (projection == null || it == null) "ONNX Runtime"
                        else projection.start(backend.id, it, graphLayers, cacheKey)
                    if (name.isNullOrBlank()) throw InferenceFailure(failure())
                    checkMode()
                    stage = "MODEL_OPEN"
                    ParcelFileDescriptor.open(pack.file, ParcelFileDescriptor.MODE_READ_ONLY).use { weights ->
                        pack.hardware(backend.device)?.let { file ->
                            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                        }.use { tensors ->
                            if (!remote.open(weights, pack.tokens.size, pack.details.graphCode, backend.id, projection,
                                    it, pack.details.specialized, tensors)) throw InferenceFailure(failure())
                        }
                    }
                    name
                }
                stage = "SMOKE"
                val infer: (LongArray, Int, IntArray) -> FloatArray = { ids, rows, targets ->
                    try {
                        remote.infer(ids, rows, targets, inferenceScope) ?: throw InferenceFailure(failure())
                    } catch (_: RemoteException) {
                        throw InferenceFailure("INFER_IPC")
                    }
                }
                val joint: ((LongArray) -> FloatArray)? = pack.joint?.let { file ->
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use {
                        if (!remote.openJoint(it)) throw InferenceFailure(failure())
                    }
                    return@let { packed: LongArray ->
                        try {
                            remote.rank(packed) ?: throw InferenceFailure(failure())
                        } catch (_: RemoteException) {
                            throw InferenceFailure("INFER_IPC")
                        }
                    }
                }
                val draft: (() -> FloatArray)? = pack.future?.let { file ->
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use {
                        if (!remote.openDraft(it)) throw InferenceFailure(failure())
                    }
                    return@let { remote.draft(inferenceScope) ?: throw InferenceFailure(failure()) }
                }
                val model = CharacterModel(pack.tokens, pack.length, joint, pack.codec, draft, infer)
                val sample = pack.tokens[if (pack.codec == null) 4 else 384]
                check(model.scores("", listOf(sample, sample + sample), ::checkMode).size == 2)
                model.predict("", false, checkActive = ::checkMode)
                currentCoroutineContext().ensureActive()
                val graphStatus = if (pack.details.specialized && hardware) projection?.verified() else null
                val elapsed = System.nanoTime() - start
                val receipt = Execution(preferred, backend, driver, errors.toList(), elapsed, graphStatus)
                val event = if (receipt.actual == preferred || preferred == ModelDevice.Auto && errors.isEmpty())
                    ModelEvent.Ready else ModelEvent.Fallback
                ModelLog.add(event, backend, pack.details, graphStatus ?:
                    if (hardware) "VERIFIED_${pack.details.layers * 4}" else "OK", elapsed)
                return Loaded(model, receipt, infer).also { loaded = it }
            } catch (error: Exception) {
                val elapsed = System.nanoTime() - start
                close()
                if (error is CancellationException) throw error
                val reason = when (error) {
                    is InferenceFailure -> error.code
                    is RemoteException -> "${stage}_IPC"
                    is SecurityException -> "${stage}_DENIED"
                    else -> stage
                }
                errors.add(Attempt(backend, reason, elapsed))
                ModelLog.add(ModelEvent.Failed, backend, pack.details, reason, elapsed)
            }
        }
        throw InferenceFailure(errors.last().code, errors)
    }

    suspend fun inspect(onlyIfChanged: Boolean = false) = withContext(Dispatchers.IO) {
        lock.withLock {
            readKnowledge()
            if (onlyIfChanged && inspectedSelection == selection) return@withLock
            try {
                sweep(root)
                if (BuildConfig.DEBUG) sweep(debugRoot)
                inspectSelected()
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                status.value = ModelStatus(failed = true)
            }
        }
    }

    private suspend fun inspectSelected() {
        val id = selection
        val dirs = installed(id)
        if (loaded != null && loadedSelection != id) close()
        status.value = if (dirs.isEmpty()) ModelStatus(failed = id.isNotEmpty()) else try {
            val pack = readLocal(dirs.first())
            val details = pack.details
            val previous = status.value.takeIf { it.details == details }
            ModelStatus(details, dirs.size > 1, previous?.failed == true,
                previous?.execution?.takeIf { it.preferred == preference.getValue() }, previous?.failures.orEmpty(),
                pack.profile?.order?.firstOrNull())
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            ModelStatus(previous = dirs.size > 1, failed = true)
        }
        inspectedSelection = id
    }

    // Finish a cold open once even if the initiating keystroke has already been superseded.
    // No editor context is accessed until the model is available.
    suspend fun ready() = !measuring && use { true } == true

    suspend fun benchmark(expected: ModelDetails, progress: (Benchmark) -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            measurement = currentCoroutineContext().job
            revision++
            var state = Benchmark(expected)
            try {
                close()
                val pack = readLocal(installed().first())
                check(pack.details == expected)
                for (device in Benchmark.devices) {
                    currentCoroutineContext().ensureActive()
                    state = state.copy(current = device, completed = 0)
                    progress(state)
                    ModelLog.add(ModelEvent.Benchmark, model = expected, code = "START_${device.name.uppercase()}")
                    val result = try {
                        val active = open(pack, preferred = device, strict = true)
                        state.measure(active.execution, active.infer, progress).also {
                            ModelLog.timing(expected, it)
                        }
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        val reason = if (error is InferenceFailure) {
                            error.attempts.joinToString("\n") { "${it.backend.display}  ${it.code}" }.ifEmpty { error.code }
                        } else "INVALID_OUTPUT"
                        ModelLog.add(ModelEvent.Benchmark, loaded?.execution?.backend, expected,
                            (error as? InferenceFailure)?.code ?: "INVALID_OUTPUT")
                        Measurement.Unavailable(device, reason)
                    } finally {
                        close()
                    }
                    currentCoroutineContext().ensureActive()
                    state = Benchmark(expected, state.results + result)
                    progress(state)
                }
                currentCoroutineContext().ensureActive()
                val profile = state.profile(deviceFingerprint(expected.sha256))
                if (profile != null) {
                    profile.save(checkNotNull(pack.file.parentFile))
                    val fastest = profile.order.first()
                    val auto = preference.getValue() == ModelDevice.Auto
                    val verified = state.results.filterIsInstance<Measurement.Timed>()
                        .single { it.execution.backend == fastest.backend }.execution
                    status.value = if (auto) {
                        ModelStatus(expected, status.value.previous, execution = verified.copy(preferred = ModelDevice.Auto),
                            fastest = fastest)
                    } else status.value.copy(fastest = fastest)
                    ModelLog.add(ModelEvent.Selected, fastest.backend, expected, if (auto) "AUTO" else "RECOMMENDED")
                } else {
                    Files.deleteIfExists(pack.file.resolveSibling("timings.json").toPath())
                    status.value = status.value.copy(fastest = null, failed = true, execution = null)
                }
            } catch (cancel: CancellationException) {
                ModelLog.add(ModelEvent.Benchmark, model = expected, code = "CANCELLED")
                throw cancel
            } finally {
                measurement = null
            }
        }
    }

    fun matchesLanguage(info: ModelDetails? = status.value.details) = info != null &&
        (info.declaredHans || AppPrefs.getInstance().keyboard.modelExclusions.getValue()["legacy:" + info.sha256] == "zh-Hans")

    private suspend fun loadCurrent(retry: List<Attempt> = emptyList(), typingTicket: Long? = null): Loaded? {
        val id = selection
        if (loaded != null && loadedSelection != id) close()
        val dirs = installed(id)
        if (dirs.isEmpty()) {
            close()
            status.value = ModelStatus(failed = id.isNotEmpty())
            return null
        }
        val pack = readLocal(dirs.first())
        if (typingTicket != null && !matchesLanguage(pack.details)) {
            status.value = ModelStatus(pack.details, dirs.size > 1)
            return null
        }
        val active = try {
            open(pack, retry = retry, typingTicket = typingTicket)
        } catch (failure: InferenceFailure) {
            status.value = ModelStatus(pack.details, dirs.size > 1, failed = true, failures = failure.attempts)
            throw failure
        }
        if (id != selection || typingTicket != null && !ModelPolicy.enabled(typingTicket)) {
            close()
            return null
        }
        loadedSelection = id
        inspectedSelection = id
        status.value = ModelStatus(pack.details, dirs.size > 1, execution = active.execution,
            fastest = pack.profile?.order?.firstOrNull())
        return active
    }

    suspend fun verify(device: ModelDevice = preference.getValue()) = withContext(Dispatchers.IO) {
        lock.withLock {
            revision++
            preference.setValue(device)
            close()
            status.value = status.value.copy(execution = null, failures = emptyList())
            ModelLog.add(ModelEvent.Verify, model = status.value.details, code = device.name.uppercase())
            try {
                loadCurrent()
                // Reuse a verified accelerator for the next keystroke. The IME releases
                // the session on memory pressure and shutdown.
                if (!ModelPolicy.enabled()) close()
            } catch (error: Exception) {
                close()
                currentCoroutineContext().ensureActive()
                status.value = status.value.copy(failed = true)
                throw error
            }
        }
    }

    suspend fun <T> use(editor: ModelEditor? = null, block: (CharacterModel) -> T): T? = withContext(Dispatchers.IO) {
        val ticket = ModelPolicy.current
        if (measuring || !ModelPolicy.enabled(ticket)) return@withContext null
        lock.withLock {
            try {
                val requested = selection
                fun current() = editor?.valid != false && ModelPolicy.enabled(ticket) && requested == selection
                if (!current()) return@withLock null
                val power = if (loadedSelection != requested || status.value.details?.packageFormat == 6)
                    appContext.getSystemService(PowerManager::class.java) else null
                val thermal = power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
                if (thermal >= PowerManager.THERMAL_STATUS_SEVERE) {
                    close()
                    return@withLock null
                }
                val constrained = thermal >= PowerManager.THERMAL_STATUS_MODERATE || power?.isPowerSaveMode == true
                val ready = loaded?.takeIf {
                    loadedSelection == requested && it.execution.preferred == preference.getValue() && matchesLanguage()
                }
                    ?: withContext(NonCancellable) { loadCurrent(typingTicket = ticket) } ?: return@withLock null
                currentCoroutineContext().ensureActive()
                if (!current()) return@withLock null
                inferenceScope = editor?.cacheId ?: 0L
                ready.model.codec?.paths?.bind(inferenceScope, constrained)
                val start = System.nanoTime()
                try {
                    block(ready.model)
                } catch (failure: InferenceFailure) {
                    val attempt = Attempt(ready.execution.backend, failure.code, System.nanoTime() - start)
                    ModelLog.add(ModelEvent.Runtime, attempt.backend, status.value.details, attempt.code, attempt.nanos)
                    if (ready.execution.actual == ModelDevice.Cpu) throw failure
                    // Retry only model computation. Text delivery and learning
                    // are outside this callback and must never be replayed.
                    close()
                    inferenceScope = 0L
                    currentCoroutineContext().ensureActive()
                    if (!current()) return@withLock null
                    val cpu = withContext(NonCancellable) { loadCurrent(ready.execution.errors + attempt, ticket) }
                        ?: return@withLock null
                    currentCoroutineContext().ensureActive()
                    if (!current()) return@withLock null
                    inferenceScope = editor?.cacheId ?: 0L
                    cpu.model.codec?.paths?.bind(inferenceScope, constrained)
                    block(cpu.model)
                }.takeIf { current() }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                close()
                status.value = status.value.copy(failed = true, execution = null)
                null
            } finally {
                inferenceScope = 0L
            }
        }
    }

    private suspend fun activate(dirs: List<File>): Boolean {
        val pack = readLocal(dirs.first())
        try {
            val test = importStep(ImportProblem.Trial) { open(pack) }
            currentCoroutineContext().ensureActive()
            val directory = checkNotNull(dirs.first().parentFile)
            require(dirs.all { it.parentFile == directory })
            directory.resolve("next").apply { writeText(dirs.joinToString("\n") { it.name }) }.publish(directory.resolve("active"))
            revision++
            inventoryRevision.value++
            ModelPolicy.invalidate()
            val id = selection
            val current = installed(id)
            val selected = current.firstOrNull() == dirs.first()
            if (selected) {
                inspectedSelection = id
                status.value = ModelStatus(pack.details, current.size > 1, execution = test.execution,
                    fastest = pack.profile?.order?.firstOrNull())
            } else inspectSelected()
            return selected
        } finally {
            close()
        }
    }

    private suspend fun updateKnowledge(archive: File?) {
        val next = if (archive == null) knowledge.rollback() else knowledge.install(archive)
        close()
        knowledgeLoaded = true
        knowledgeSnapshot.value = next
        revision++
        ModelPolicy.invalidate()
        val prior = status.value
        val details = prior.details
        if (details?.packageFormat == 6) {
            status.value = prior.copy(details = details.copy(knowledgeVersion = next.lexicon.version,
                priorKnowledge = next.rollback), execution = null)
        }
    }

    suspend fun rollbackKnowledge() = withContext(Dispatchers.IO) {
        lock.withLock { updateKnowledge(null) }
    }

    private suspend fun updateTerms(dirs: List<File>, archive: File?) {
        val dir = dirs.first()
        val pack = ModelPackage.read(dir)
        checkNotNull(pack.terms).apply(archive)
        close()
        revision++
        ModelPolicy.invalidate()
        status.value = ModelStatus(readLocal(dir).details, dirs.size > 1)
    }

    suspend fun rollbackTerms() = withContext(Dispatchers.IO) {
        lock.withLock { updateTerms(installed(), null) }
    }

    suspend fun rollback() = withContext(Dispatchers.IO) {
        lock.withLock { activate(installed().also { require(it.size == 2) }.reversed()) }
    }

    suspend fun remove() = withContext(Dispatchers.IO) {
        lock.withLock {
            close()
            ModelPolicy.invalidate()
            revision++
            try {
                for (directory in listOf(root, debugRoot)) {
                    Files.deleteIfExists(directory.resolve("active").toPath())
                    check(directory.deleteRecursively())
                }
                status.value = ModelStatus()
            } finally {
                inventoryRevision.value++
            }
        }
    }

    suspend fun importFrom(uri: Uri, tree: Boolean, dynamic: Boolean = false) = install(dynamic) { zip, limit ->
        val resolver = appContext.contentResolver
        if (tree) writeDirectoryPackage(resolver, uri, zip)
        else checkNotNull(resolver.openInputStream(uri)).use { it.copyBounded(zip, limit) }
    }

    suspend fun download(url: String, hash: String, dynamic: Boolean = false) = install(dynamic) { zip, limit ->
        require(hash.matches(modelChecksum) && validModelUrl(url))
        val source = URL(url)
        require(source.protocol == "https" && source.userInfo == null)
        val connection = source.openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.instanceFollowRedirects = false
            check(connection.responseCode == 200)
            connection.inputStream.use { it.copyBounded(zip, limit) }
            if (!hash.equals(zip.digest(), ignoreCase = true)) throw ModelImportFailure(ImportProblem.Damaged)
        } finally {
            connection.disconnect()
        }
    }

    private val installing = Mutex()
    private suspend fun install(dynamic: Boolean, source: suspend (File, Int) -> Unit): ModelImportReceipt? = withContext(Dispatchers.IO) {
        installing.withLock {
            val zip = importStep(ImportProblem.Access) { File.createTempFile("lm-", ".zip", appContext.cacheDir) }
            try {
                importStep(ImportProblem.Access) { source(zip, if (dynamic) 5 shl 20 else MODEL_ZIP_LIMIT) }
                lock.withLock {
                    if (dynamic) {
                        importStep(ImportProblem.Dictionary) { updateKnowledge(zip) }
                        null
                    } else importStep(ImportProblem.Damaged) { installArchive(zip) }
                }
            } finally {
                zip.delete()
            }
        }
    }

    // Existing Beta users can keep reading the old slot. Retire a duplicate only
    // after an explicit reimport has verified and atomically selected the new copy.
    private fun retireLegacyDuplicate(id: String) {
        val legacy = modelFiles(debugRoot)
        val keep = legacy.filterNot { runCatching { ModelPackage.describe(it).id }.getOrNull() == id }
        if (keep.size == legacy.size) return
        val pointer = debugRoot.resolve("active")
        try {
            if (keep.isEmpty()) Files.deleteIfExists(pointer.toPath())
            else debugRoot.resolve("next").apply { writeText(keep.joinToString("\n") { it.name }) }.publish(pointer)
        } catch (_: java.io.IOException) {
            // The new pointer is committed. Leave both copies readable if cleanup fails.
        }
    }

    private suspend fun installArchive(zip: File): ModelImportReceipt? {
        java.util.zip.ZipFile(zip).use { archive ->
            if (archive.getEntry("lexicon.bin") != null) throw ModelImportFailure(ImportProblem.Dictionary)
            if (archive.getEntry("overlay.json") != null) {
                importStep(ImportProblem.Dictionary) { updateTerms(installed(), zip) }
                return null
            }
        }
        root.mkdirs()
        val stage = Files.createTempDirectory(root.toPath(), "model-").toFile()
        try {
            extractModel(zip, stage)
            val choice = ModelPackage.describe(stage)
            val dir = if (choice.debug) {
                debugRoot.mkdirs()
                val target = debugRoot.resolve(stage.name)
                Files.move(stage.toPath(), target.toPath())
                target
            } else stage
            val selected = activate(slots().installing(dir, choice))
            if (choice.preview && BuildConfig.DEBUG) retireLegacyDuplicate(choice.id)
            return ModelImportReceipt(choice, selected, selected && ModelPolicy.enabled() && matchesLanguage())
        } finally {
            sweep(root)
            if (BuildConfig.DEBUG) sweep(debugRoot)
        }
    }
}

internal fun deviceFingerprint(hash: String): String =
    "v2:$hash:$QAIRT:${Build.FINGERPRINT}:${BuildConfig.BUILD_GIT_HASH}:${Build.SOC_MODEL}:${Build.SUPPORTED_ABIS.first()}"
        .encodeToByteArray().sha256()
