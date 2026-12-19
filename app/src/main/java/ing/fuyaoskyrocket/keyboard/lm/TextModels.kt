// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.os.ParcelFileDescriptor
import ing.fuyaoskyrocket.keyboard.input.voice.digest
import ing.fuyaoskyrocket.keyboard.input.voice.publish
import ing.fuyaoskyrocket.keyboard.rime.update.writeDirectoryPackage
import ing.fuyaoskyrocket.keyboard.utils.appContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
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

internal data class ModelStatus(val name: String? = null, val previous: Boolean = false, val failed: Boolean = false)

/** One reader/writer lock for immutable model directories and the single remote session.
 * No caller on the Rime dispatcher waits for it. */
internal object TextModels {
    private val lock = Mutex()
    private val root get() = File(appContext.noBackupFilesDir, "keyboard-lm")
    private val pointer get() = root.resolve("active")
    private var binding: Binding? = null
    private var model: CharacterModel? = null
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
        model = null
        binding = null
    }

    suspend fun release() = withContext(Dispatchers.IO) { lock.withLock { close() } }

    private suspend fun open(pack: ModelPackage): CharacterModel {
        close()
        val client = Binding()
        check(appContext.bindService(Intent(appContext, TextModelService::class.java), client, Context.BIND_AUTO_CREATE))
        binding = client
        try {
            val remote = checkNotNull(withTimeoutOrNull(5000) { client.connected.await() })
            ParcelFileDescriptor.open(pack.file, ParcelFileDescriptor.MODE_READ_ONLY).use {
                check(remote.open(it, pack.tokens.size))
            }
            return CharacterModel(pack.tokens, pack.length) { ids, rows, targets ->
                checkNotNull(remote.infer(ids, rows, targets))
            }.also { model = it }
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    suspend fun inspect() = withContext(Dispatchers.IO) {
        lock.withLock {
            val dirs = installed()
            sweep(dirs)
            if (dirs.isEmpty()) status.value = ModelStatus()
            else status.value = try {
                ModelStatus(ModelPackage.read(dirs.first()).name, dirs.size > 1, status.value.failed)
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                ModelStatus(previous = dirs.size > 1, failed = true)
            }
        }
    }

    // Finish a cold open once even if the initiating keystroke has already been superseded.
    // No editor context is accessed until the model is available.
    suspend fun ready() = use { true } == true

    suspend fun <T> use(block: (CharacterModel) -> T): T? = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                val ready = model ?: withContext(NonCancellable) {
                    val dirs = installed()
                    val pack = ModelPackage.read(dirs.firstOrNull() ?: return@withContext null)
                    open(pack).also { status.value = ModelStatus(pack.name, dirs.size > 1) }
                } ?: return@withLock null
                currentCoroutineContext().ensureActive()
                block(ready)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                close()
                status.value = status.value.copy(failed = true)
                null
            }
        }
    }

    private suspend fun activate(dirs: List<File>) {
        val pack = ModelPackage.read(dirs.first())
        val test = open(pack)
        try {
            val sample = pack.tokens[4]
            check(test.scores("", listOf(sample, sample + sample)).size == 2)
            test.predict("", false)
            currentCoroutineContext().ensureActive()
            root.resolve("next").apply { writeText(dirs.joinToString("\n") { it.name }) }.publish(pointer)
            revision++
            status.value = ModelStatus(pack.name, dirs.size > 1)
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
        require(hash.matches(Regex("[0-9A-Fa-f]{64}")))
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
