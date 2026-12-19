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
import java.nio.ByteBuffer

private object NativeText {
    init { System.loadLibrary("fuyao-text") }
    external fun open(fd: Int, vocabulary: Int, layers: Int, backend: Int,
                      device: IProjectionDevice?, arena: ByteBuffer?): Boolean
    external fun infer(ids: LongArray, rows: Int, targets: IntArray): FloatArray?
    external fun failure(): String
    external fun close()
}

private object NativeProjection {
    init { System.loadLibrary("fuyao-projection") }
    external fun open(backend: Int, libraryDir: String, arena: ByteBuffer): String?
    external fun prepare(inner: Int, columns: Int): Int
    external fun multiply(slot: Int, rows: Int, zero: Int): Boolean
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

internal const val PROJECTION_BYTES = 20 * 1024 * 1024

class TextModelService : Service() {
    private val worker = Worker()
    private val binder = object : ITextModel.Stub() {
        @Synchronized override fun open(weights: ParcelFileDescriptor, vocabulary: Int, layers: Int, backend: Int,
                                        device: IProjectionDevice?, arena: SharedMemory?) =
            weights.use { file ->
                arena.use { memory ->
                    worker.bounded(if (backend == 3) 60000 else 20000) {
                        close()
                        NativeText.open(file.fd, vocabulary, layers, backend, device, memory?.let(worker::map))
                    }
                }
            }

        @Synchronized override fun infer(ids: LongArray, rows: Int, targets: IntArray) =
            worker.bounded(2500) { NativeText.infer(ids, rows, targets) }
        @Synchronized override fun failure() = NativeText.failure()
        @Synchronized override fun close() = worker.bounded(5000) {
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
        @Synchronized override fun start(backend: Int, arena: SharedMemory) = arena.use {
            check(Binder.getCallingUid() == Process.myUid())
            worker.bounded(15000) {
                close()
                NativeProjection.open(backend, applicationInfo.nativeLibraryDir, worker.map(it)).orEmpty()
            }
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
                worker.unmap()
            }
        }
    }

    override fun onBind(intent: Intent) = binder

    override fun onDestroy() {
        binder.close()
        super.onDestroy()
    }
}
