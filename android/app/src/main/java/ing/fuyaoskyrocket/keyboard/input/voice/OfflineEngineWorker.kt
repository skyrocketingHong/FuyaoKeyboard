// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import android.app.Service
import android.content.*
import android.os.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

private object NativeSpeech {
    init { System.loadLibrary("sherpa-onnx-jni") }

    external fun open(model: String, tokens: String, cache: String, libraries: String, language: String, itn: Boolean): String
    external fun resetVad(file: String): Int
    external fun probability(frame: FloatArray): Float
    external fun decode(audio: FloatArray): ByteArray
    external fun close()
}

/** sherpa can call _Exit on a malformed graph or a vendor failure. Keep it outside the IME. */
class OfflineEngineWorker : Service() {
    private val binder = object : IOfflineEngine.Stub() {
        @Synchronized override fun open(model: String, tokens: String, cache: String, language: String, itn: Boolean) =
            NativeSpeech.open(model, tokens, cache, applicationInfo.nativeLibraryDir, language, itn)
        @Synchronized override fun resetVad(file: String) = NativeSpeech.resetVad(file)
        @Synchronized override fun probability(samples: FloatArray) = NativeSpeech.probability(samples)
        @Synchronized override fun decode(samples: FloatArray) = NativeSpeech.decode(samples)
        @Synchronized override fun release() = NativeSpeech.close()
        override fun memory() = longArrayOf(Debug.getPss() * 1024, Debug.getNativeHeapAllocatedSize())
    }

    override fun onBind(intent: Intent) = binder
    override fun onDestroy() {
        runCatching { binder.release() }
        super.onDestroy()
    }
}

internal class EngineConnection(private val context: Context) : ServiceConnection, AutoCloseable {
    private val ready = CompletableDeferred<IOfflineEngine>()
    private var bound = false
    private var remote: IOfflineEngine? = null
    val alive get() = remote?.asBinder()?.isBinderAlive == true

    suspend fun connect(): IOfflineEngine {
        bound = context.bindService(Intent(context, OfflineEngineWorker::class.java), this, Context.BIND_AUTO_CREATE)
        check(bound)
        return withTimeout(10_000) { ready.await() }.also { remote = it }
    }

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        ready.complete(IOfflineEngine.Stub.asInterface(service))
    }
    override fun onServiceDisconnected(name: ComponentName) {
        ready.completeExceptionally(DeadObjectException())
        VoiceRuntime.disconnected(this)
    }

    override fun close() {
        runCatching { remote?.release() }
        if (bound) context.unbindService(this)
        bound = false
        remote = null
    }
}
