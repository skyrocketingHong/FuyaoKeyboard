// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.app.Application
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SharedMemory
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

private object NativeText {
    init { System.loadLibrary("fuyao-text") }
    external fun open(fd: Int, vocabulary: Int, layers: Int, backend: Int,
                      device: IProjectionDevice?, arena: ByteBuffer?): Boolean
    external fun openDevices(cpu: Int, tensors: Int, layers: Int, backend: Int,
                             device: IProjectionDevice?, arena: ByteBuffer?): Boolean
    external fun openJoint(fd: Int): Boolean
    external fun openDraft(fd: Int): Boolean
    external fun draft(): FloatArray?
    external fun rank(packed: LongArray): FloatArray?
    external fun resetHistory()
    external fun infer(ids: LongArray, rows: Int, targets: IntArray): FloatArray?
    external fun failure(): String
    external fun close()
}

private object NativeProjection {
    init { System.loadLibrary("fuyao-projection") }
    external fun open(backend: Int, libraryDir: String, arena: ByteBuffer): String?
    external fun prepare(inner: Int, columns: Int): Int
    external fun multiply(slot: Int, rows: Int, zero: Int): Boolean
    external fun configure(layers: Int, cache: String?): Boolean
    external fun upload(bytes: Int): Boolean
    external fun forward(past: Int, count: Int, first: Int, shared: Int, span: Int): Boolean
    external fun verified(): Boolean
    external fun failure(): String
    external fun close()
}

// A stalled native call cannot be cancelled through Binder. Never terminate
// the IME or the speech process. Each worker owns its mapping until close.
private class Worker {
    private val watchdog = Handler(Looper.getMainLooper())
    private var buffer: ByteBuffer? = null

    fun map(memory: SharedMemory): ByteBuffer {
        require(memory.size == PROJECTION_BYTES)
        return memory.mapReadWrite().also { buffer = it }
    }

    fun unmap() {
        buffer?.let(SharedMemory::unmap)
        buffer = null
    }

    fun <T> bounded(ms: Long, block: () -> T): T {
        val stop = Runnable {
            if (Process.isIsolated() || Application.getProcessName().endsWith(":text_projection")) {
                Process.killProcess(Process.myPid())
            }
        }
        watchdog.postDelayed(stop, ms)
        return try { block() } finally { watchdog.removeCallbacks(stop) }
    }
}

internal const val PROJECTION_BYTES = 25 * 1024 * 1024

class TextModelService : Service() {
    private val worker = Worker()
    private val binder = object : ITextModel.Stub() {
        private var owner = 0L

        @Synchronized override fun open(weights: ParcelFileDescriptor, vocabulary: Int, layers: Int, backend: Int,
                                        device: IProjectionDevice?, arena: SharedMemory?, specialized: Boolean,
                                        tensors: ParcelFileDescriptor?) =
            weights.use { file ->
                arena.use { memory ->
                    tensors.use { extra ->
                        worker.bounded(if (backend == 3) 120000 else 20000) {
                            close()
                            val mapped = memory?.let(worker::map)
                            if (specialized) {
                                require(vocabulary == (if (layers in setOf(4006, 4012, 4016)) 16384 else 8192) && (backend == 0) == (extra == null))
                                NativeText.openDevices(file.fd, extra?.fd ?: -1, layers, backend, device, mapped)
                            } else NativeText.open(file.fd, vocabulary, layers, backend, device, mapped)
                        }
                    }
                }
            }

        @Synchronized override fun openJoint(graph: ParcelFileDescriptor) =
            graph.use { worker.bounded(10000) { NativeText.openJoint(it.fd) } }

        @Synchronized override fun openDraft(graph: ParcelFileDescriptor) =
            graph.use { worker.bounded(10000) { NativeText.openDraft(it.fd) } }

        @Synchronized override fun draft(scope: Long) =
            if (scope != owner || scope == 0L) null else worker.bounded(2500) { NativeText.draft() }

        @Synchronized override fun rank(packed: LongArray) =
            worker.bounded(2500) { NativeText.rank(packed) }

        // Scope zero is reserved for independent synthetic samples. Never
        // attribute a cached synthetic prefix to a benchmark speedup.
        @Synchronized override fun infer(ids: LongArray, rows: Int, targets: IntArray, scope: Long) =
            worker.bounded(2500) {
                if (scope == 0L || owner != scope) NativeText.resetHistory()
                owner = scope
                NativeText.infer(ids, rows, targets)
            }

        @Synchronized override fun forget(scope: Long) {
            if (owner == scope) {
                NativeText.resetHistory()
                owner = 0L
            }
        }
        @Synchronized override fun failure() = NativeText.failure()
        @Synchronized override fun close() = worker.bounded(5000) {
            owner = 0L
            NativeText.close()
            worker.unmap()
        }
    }

    override fun onBind(intent: Intent) = binder

    override fun onDestroy() {
        binder.close()
        super.onDestroy()
    }
}

/** Vendor drivers can require an app UID. Only this non-exported worker has
 * driver access. It never receives an ONNX file, editor connection or text. */
class ProjectionService : Service() {
    private val worker = Worker()
    private val binder = object : IProjectionDevice.Stub() {
        private var cache: File? = null
        private var confirmed = false
        private var previousTime = 0L

        @Synchronized override fun start(backend: Int, arena: SharedMemory, graphLayers: Int, cacheKey: String) = arena.use {
            check(Binder.getCallingUid() == Process.myUid())
            worker.bounded(20000) {
                close()
                val name = NativeProjection.open(backend, applicationInfo.nativeLibraryDir, worker.map(it))
                    ?: return@bounded ""
                if (graphLayers != 0) {
                    if (backend == 3) {
                        require(cacheKey.matches(modelChecksum))
                        val root = File(noBackupFilesDir, "keyboard-lm/htp")
                        if (root.isDirectory || root.mkdirs()) {
                            cache = root.resolve("$cacheKey.bin")
                            val file = checkNotNull(cache)
                            val digest = root.resolve("$cacheKey.sha256")
                            if (file.isFile && !runCatching {
                                file.length() in 4097..(512L * 1024 * 1024 + 4096) &&
                                    digest.length() == 64L && digest.readText() == fingerprint(file)
                            }.getOrDefault(false)) check(file.delete())
                            previousTime = file.lastModified()
                        }
                    }
                    if (!NativeProjection.configure(graphLayers, cache?.absolutePath)) return@bounded ""
                }
                name
            }
        }

        @Synchronized override fun upload(bytes: Int) =
            worker.bounded(100000) { NativeProjection.upload(bytes) }
        @Synchronized override fun forward(past: Int, count: Int, first: Int, shared: Int, span: Int) =
            worker.bounded(2200) { NativeProjection.forward(past, count, first, shared, span) }

        @Synchronized override fun verified(): String = worker.bounded(20000) {
            check(Binder.getCallingUid() == Process.myUid())
            check(NativeProjection.verified())
            confirmed = true
            val file = cache ?: return@bounded "GRAPH_OK"
            if (!file.isFile) return@bounded "CACHE_SKIPPED"
            if (previousTime != 0L && previousTime == file.lastModified()) return@bounded "CACHE_HIT"
            runCatching {
                val digest = file.resolveSibling(file.nameWithoutExtension + ".sha256")
                digest.writeText(fingerprint(file))
                file.parentFile?.listFiles()?.filter { it != file && it != digest }?.forEach { it.delete() }
                "CACHE_SAVED"
            }.getOrDefault("CACHE_SKIPPED")
        }

        @Synchronized override fun prepare(inner: Int, columns: Int) =
            worker.bounded(10000) { NativeProjection.prepare(inner, columns) }
        @Synchronized override fun multiply(slot: Int, rows: Int, zero: Int) =
            worker.bounded(2000) { NativeProjection.multiply(slot, rows, zero) }
        @Synchronized override fun failure() = NativeProjection.failure()
        @Synchronized override fun close() {
            check(Binder.getCallingUid() == Process.myUid())
            worker.bounded(5000) {
                NativeProjection.close()
                if (!confirmed) cache?.delete()
                confirmed = false
                cache = null
                previousTime = 0L
                worker.unmap()
            }
        }
    }

    private fun fingerprint(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val block = ByteArray(128 * 1024)
            while (true) {
                val size = input.read(block)
                if (size < 0) break
                hash.update(block, 0, size)
            }
        }
        return hash.digest().toHexString()
    }

    override fun onBind(intent: Intent) = binder

    override fun onDestroy() {
        binder.close()
        super.onDestroy()
    }
}
