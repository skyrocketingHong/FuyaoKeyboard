// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.app.Service
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.Handler
import android.os.Looper
import android.os.Process

private object NativeText {
    init { System.loadLibrary("fuyao-text") }
    external fun open(fd: Int, vocabulary: Int, layers: Int, backend: Int): String?
    external fun infer(ids: LongArray, rows: Int, targets: IntArray): FloatArray?
    external fun close()
}

class TextModelService : Service() {
    // A synchronous Binder call cannot cancel a stalled native graph. Only this isolated
    // worker may be terminated, never the keyboard or a running speech recognizer.
    private val watchdog = Handler(Looper.getMainLooper())
    private inline fun <T> bounded(ms: Long, block: () -> T): T {
        val stop = Runnable { if (Process.isIsolated()) Process.killProcess(Process.myPid()) }
        watchdog.postDelayed(stop, ms)
        return try { block() } finally { watchdog.removeCallbacks(stop) }
    }

    private val binder = object : ITextModel.Stub() {
        @Synchronized override fun open(weights: ParcelFileDescriptor, vocabulary: Int, layers: Int, backend: Int) =
            bounded(15000) { weights.use { NativeText.open(it.fd, vocabulary, layers, backend) } }

        @Synchronized override fun infer(ids: LongArray, rows: Int, targets: IntArray) =
            bounded(2500) { NativeText.infer(ids, rows, targets) }
    }

    override fun onBind(intent: Intent) = binder

    override fun onDestroy() {
        synchronized(binder) { NativeText.close() }
        super.onDestroy()
    }
}
