// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data.emoji

import android.content.Context
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AtomicFile
import androidx.annotation.MainThread
import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.picker.PickerData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** The settings screen and IME share one in-process snapshot, including after a rotation. */
internal object EmojiLibrary {
    private const val SOURCE = "https://www.unicode.org/Public/emoji/latest/emoji-test.txt"
    private const val MONO = "monochrome"
    private val application get() = KeyboardApplication.getInstance()
    private val storage get() = AtomicFile(File(application.noBackupFilesDir, "emoji-test.txt"))
    private val preferences get() = application.getSharedPreferences("emoji", Context.MODE_PRIVATE)
    private val groups get() = PickerData.Emoji.map { it.second }

    data class State(
        val catalog: EmojiCatalog? = null,
        val typeface: Typeface? = null,
        val ready: Boolean = false,
        val busy: Boolean = false,
        @StringRes val result: Int? = null
    )

    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()

    @MainThread
    fun load() {
        if (state.value.ready || application.isDirectBootMode) return
        runOperation {
            val file = storage
            val typeface = if (preferences.getBoolean(MONO, false)) application.resources.getFont(R.font.noto_emoji) else null
            val catalog = if (file.baseFile.exists()) {
                file.openRead().use { EmojiCatalog.parse(EmojiCatalog.readBounded(it), groups) }
            } else null
            State(catalog, typeface)
        }
    }

    @MainThread
    fun selectMonochrome(enabled: Boolean) = runOperation {
        val font = if (enabled) application.resources.getFont(R.font.noto_emoji) else null
        check(preferences.edit().putBoolean(MONO, enabled).commit())
        it.copy(typeface = font)
    }

    @MainThread
    fun restore() = runOperation {
        val file = storage
        file.delete()
        check(!file.baseFile.exists())
        it.copy(catalog = null, result = R.string.emoji_restored)
    }

    /** Only a manual update fetches data. The URL is constant and never includes typed text. */
    @MainThread
    fun update() = runOperation { current ->
        val bytes = download()
        val old = current.catalog
        val catalog = EmojiCatalog.parse(bytes, groups, old?.version ?: EmojiCatalog.BUILTIN_VERSION)
        if (old?.version == catalog.version) return@runOperation current.copy(result = R.string.emoji_current)
        val file = storage
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (failure: Throwable) {
            file.failWrite(stream)
            throw failure
        }
        // AtomicFile reports a few filesystem failures only in logcat. Publish the revision
        // to the keyboard only after verifying the bytes that a fresh process would read.
        check(file.openRead().use { EmojiCatalog.readBounded(it) }.contentEquals(bytes))
        current.copy(catalog = catalog, result = R.string.emoji_updated)
    }

    @MainThread
    private fun runOperation(block: (State) -> State) {
        val previous = state.value
        if (previous.busy || application.isDirectBootMode) return
        mutableState.value = previous.copy(busy = true, result = null)
        application.coroutineScope.launch {
            val next = try {
                withContext(Dispatchers.IO) { block(previous.copy(result = null)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                previous.copy(result = R.string.emoji_update_failed)
            }
            mutableState.value = next.copy(ready = true, busy = false)
        }
    }

    private fun download(): ByteArray {
        val connection = URL(SOURCE).openConnection() as HttpURLConnection
        val deadline = SystemClock.elapsedRealtime() + 30_000
        return try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.setRequestProperty("Accept-Encoding", "identity")
            check(connection.responseCode == HttpURLConnection.HTTP_OK)
            val expected = connection.contentLengthLong
            require(expected in -1L..EmojiCatalog.BYTE_LIMIT.toLong())
            val bytes = connection.inputStream.use { input ->
                EmojiCatalog.readBounded(input) { check(SystemClock.elapsedRealtime() < deadline) }
            }
            require(expected == -1L || expected == bytes.size.toLong())
            bytes
        } finally {
            connection.disconnect()
        }
    }
}
