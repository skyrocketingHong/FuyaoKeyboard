// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import ing.fuyaoskyrocket.keyboard.input.voice.digest
import ing.fuyaoskyrocket.keyboard.input.voice.publish
import ing.fuyaoskyrocket.keyboard.rime.update.writeDirectoryPackage
import ing.fuyaoskyrocket.keyboard.utils.appContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.URI
import java.net.URL
import java.nio.file.Files
import javax.net.ssl.HttpsURLConnection

private class Binding : ServiceConnection {
    val connected = CompletableDeferred<ITextModel>()
    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        connected.complete(ITextModel.Stub.asInterface(service))
    }
    override fun onServiceDisconnected(name: ComponentName) {
        connected.completeExceptionally(IllegalStateException())
    }
    override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
    override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
}

enum class ModelDevice(override val stringRes: Int, val nativeId: Int) : ManagedPreferenceEnum {
    Gpu(R.string.lm_gpu, 1), Npu(R.string.lm_npu, 2), Cpu(R.string.lm_cpu, 0);

    internal fun candidates(int8: Boolean) = when {
        !int8 || this == Cpu -> listOf(Cpu)
        this == Npu -> listOf(Npu, Gpu, Cpu)
        else -> listOf(Gpu, Cpu)
    }
}

internal data class Execution(val preferred: ModelDevice, val actual: ModelDevice, val driver: String)
internal data class ModelStatus(
    val details: ModelDetails? = null, val previous: Boolean = false,
    val failed: Boolean = false, val execution: Execution? = null
)

private data class Loaded(val model: CharacterModel, val execution: Execution)
private class InferenceFailure : Exception()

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
    private val pointer get() = root.resolve("active")
    private var binding: Binding? = null
    private val preference get() = AppPrefs.getInstance().keyboard.lmDevice
    private var loaded: Loaded? = null
    val status = MutableStateFlow(ModelStatus())
    @Volatile var revision = 0L
        private set

    private fun installed() = if (!pointer.isFile) emptyList() else pointer.readLines().map {
        require(it.matches(Regex("model-[0-9]+")))
        root.resolve(it)
    }

    private fun sweep(keep: List<File>) {
        root.listFiles()?.filter { it.name.startsWith("model-") && it !in keep }?.forEach { it.deleteRecursively() }
    }

    private fun close() {
        binding?.let { appContext.unbindService(it) }
        loaded = null
        binding = null
    }

    suspend fun release() = withContext(Dispatchers.IO) { lock.withLock { close() } }

    private suspend fun open(pack: ModelPackage, cpuOnly: Boolean = false): Loaded {
        close()
        val preferred = preference.getValue()
        for (device in preferred.candidates(pack.details.int8 && !cpuOnly)) {
            currentCoroutineContext().ensureActive()
            try {
                val client = binding ?: Binding().also {
                    check(appContext.bindService(Intent(appContext, TextModelService::class.java), it, Context.BIND_AUTO_CREATE))
                    binding = it
                }
                val remote = checkNotNull(withTimeoutOrNull(5000) { client.connected.await() })
                val driver = ParcelFileDescriptor.open(pack.file, ParcelFileDescriptor.MODE_READ_ONLY).use {
                    remote.open(it, pack.tokens.size, pack.details.layers, device.nativeId)
                } ?: continue
                val model = CharacterModel(pack.tokens, pack.length) { ids, rows, targets ->
                    try {
                        remote.infer(ids, rows, targets) ?: throw InferenceFailure()
                    } catch (_: RemoteException) {
                        throw InferenceFailure()
                    }
                }
                val sample = pack.tokens[4]
                check(model.scores("", listOf(sample, sample + sample)).size == 2)
                model.predict("", false)
                return Loaded(model, Execution(preferred, device, driver)).also { loaded = it }
            } catch (error: Exception) {
                close()
                if (error is CancellationException || device == ModelDevice.Cpu) throw error
            }
        }
        close()
        throw InferenceFailure()
    }

    suspend fun inspect() = withContext(Dispatchers.IO) {
        lock.withLock {
            val dirs = installed()
            sweep(dirs)
            if (dirs.isEmpty()) status.value = ModelStatus()
            else status.value = try {
                val details = ModelPackage.read(dirs.first()).details
                val previous = status.value.takeIf { it.details == details }
                ModelStatus(details, dirs.size > 1, previous?.failed == true,
                    previous?.execution?.takeIf { it.preferred == preference.getValue() })
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                ModelStatus(previous = dirs.size > 1, failed = true)
            }
        }
    }

    // Finish a cold open once even if the initiating keystroke has already been superseded.
    // No editor context is accessed until the model is available.
    suspend fun ready() = use { true } == true

    private suspend fun loadCurrent(cpuOnly: Boolean = false): Loaded? {
        val dirs = installed()
        val pack = ModelPackage.read(dirs.firstOrNull() ?: return null)
        val active = open(pack, cpuOnly)
        status.value = ModelStatus(pack.details, dirs.size > 1, execution = active.execution)
        return active
    }

    suspend fun verify(device: ModelDevice = preference.getValue()) = withContext(Dispatchers.IO) {
        lock.withLock {
            revision++
            preference.setValue(device)
            close()
            status.value = status.value.copy(execution = null)
            try {
                if (loadCurrent() == null) status.value = ModelStatus()
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                status.value = status.value.copy(failed = true)
                throw error
            } finally {
                close()
            }
        }
    }

    suspend fun <T> use(block: (CharacterModel) -> T): T? = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                val ready = loaded?.takeIf { it.execution.preferred == preference.getValue() }
                    ?: withContext(NonCancellable) { loadCurrent() } ?: return@withLock null
                currentCoroutineContext().ensureActive()
                try {
                    block(ready.model)
                } catch (failure: InferenceFailure) {
                    if (ready.execution.actual == ModelDevice.Cpu) throw failure
                    // Retry only model computation. Text delivery and learning
                    // are outside this callback and must never be replayed.
                    close()
                    val cpu = withContext(NonCancellable) { loadCurrent(cpuOnly = true) } ?: return@withLock null
                    currentCoroutineContext().ensureActive()
                    block(cpu.model)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                close()
                status.value = status.value.copy(failed = true, execution = null)
                null
            }
        }
    }

    private suspend fun activate(dirs: List<File>) {
        val pack = ModelPackage.read(dirs.first())
        try {
            val test = open(pack)
            currentCoroutineContext().ensureActive()
            root.resolve("next").apply { writeText(dirs.joinToString("\n") { it.name }) }.publish(pointer)
            revision++
            status.value = ModelStatus(pack.details, dirs.size > 1, execution = test.execution)
        } finally {
            close()
        }
    }

    suspend fun rollback() = withContext(Dispatchers.IO) {
        lock.withLock { activate(installed().also { require(it.size == 2) }.reversed()) }
    }

    suspend fun remove() = withContext(Dispatchers.IO) {
        lock.withLock {
            close()
            Files.deleteIfExists(pointer.toPath())
            revision++
            status.value = ModelStatus()
            check(root.deleteRecursively())
        }
    }

    suspend fun importFrom(uri: Uri, tree: Boolean) = install { zip ->
        val resolver = appContext.contentResolver
        if (tree) writeDirectoryPackage(resolver, uri, zip)
        else checkNotNull(resolver.openInputStream(uri)).use { it.copyBounded(zip, MAX_ARCHIVE) }
    }

    suspend fun download(url: String, hash: String) = install { zip ->
        require(hash.matches(modelChecksum) && validModelUrl(url))
        val source = URL(url)
        require(source.protocol == "https" && source.userInfo == null)
        val connection = source.openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.instanceFollowRedirects = false
            check(connection.responseCode == 200)
            connection.inputStream.use { it.copyBounded(zip, MAX_ARCHIVE) }
            require(hash.equals(zip.digest(), ignoreCase = true))
        } finally {
            connection.disconnect()
        }
    }

    private const val MAX_ARCHIVE = 192 * 1024 * 1024
    private val installing = Mutex()
    private suspend fun install(source: suspend (File) -> Unit) = withContext(Dispatchers.IO) {
        installing.withLock {
            root.mkdirs()
            val zip = File.createTempFile("lm-", ".zip", appContext.cacheDir)
            try {
                source(zip)
                lock.withLock {
                    val old = installed()
                    val stage = Files.createTempDirectory(root.toPath(), "model-").toFile()
                    try {
                        extractModel(zip, stage)
                        activate(listOf(stage) + old.take(1))
                    } finally {
                        sweep(installed())
                    }
                }
            } finally {
                zip.delete()
            }
        }
    }
}
