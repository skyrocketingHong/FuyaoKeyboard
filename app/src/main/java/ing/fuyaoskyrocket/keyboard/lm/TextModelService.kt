// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.app.Service
import android.content.Intent
import android.os.ParcelFileDescriptor

private object NativeText {
    init { System.loadLibrary("fuyao-text") }
    external fun open(fd: Int, vocabulary: Int): Boolean
    external fun infer(ids: LongArray, rows: Int, targets: IntArray): FloatArray?
    external fun close()
}

class TextModelService : Service() {
    private val binder = object : ITextModel.Stub() {
        @Synchronized override fun open(weights: ParcelFileDescriptor, vocabulary: Int) =
            weights.use { NativeText.open(it.fd, vocabulary) }

        @Synchronized override fun infer(ids: LongArray, rows: Int, targets: IntArray) =
            NativeText.infer(ids, rows, targets)
    }

    override fun onBind(intent: Intent) = binder

    override fun onDestroy() {
        synchronized(binder) { NativeText.close() }
        super.onDestroy()
    }
}
