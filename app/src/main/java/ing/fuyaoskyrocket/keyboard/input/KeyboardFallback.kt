// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.text.TextRunShaper
import android.net.Uri
import android.text.SpannableString
import android.text.Spanned
import android.text.style.TypefaceSpan
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.text.BreakIterator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val MAX_FONT_BYTES = 128 * 1024 * 1024

/** Keep the previous mapping alive until the replacement has passed the platform font parser. */
internal object KeyboardFallback {
    private val lock = Mutex()
    private val active = MutableStateFlow<Typeface?>(null)
    val face = active.asStateFlow()
    private fun target(context: Context) = context.noBackupFilesDir.resolve("keyboard-fallback.font")

    internal fun open(file: File): Typeface {
        require(file.length() in 12L..MAX_FONT_BYTES.toLong())
        val font = Font.Builder(file).build()
        return Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build()).build()
    }

    suspend fun load(context: Context) = withContext(Dispatchers.IO) {
        lock.withLock {
            val file = target(context)
            if (file.isFile && active.value == null) active.value = runCatching { open(file) }.getOrNull()
        }
    }

    suspend fun replace(context: Context, uri: Uri?) = withContext(Dispatchers.IO) {
        lock.withLock {
            val file = target(context)
            if (uri == null) {
                Files.deleteIfExists(file.toPath())
                active.value = null
                return@withLock
            }
            require(uri.scheme == "content")
            val stage = file.resolveSibling("keyboard-fallback.tmp")
            try {
                val job = currentCoroutineContext()
                checkNotNull(context.contentResolver.openInputStream(uri)).use { source ->
                    source.copyFont(stage) { job.ensureActive() }
                }
                val next = open(stage)
                job.ensureActive()
                Files.move(stage.toPath(), file.toPath(), ATOMIC_MOVE)
                active.value = next
            } finally {
                stage.delete()
            }
        }
    }
}

internal fun InputStream.copyFont(file: File, limit: Int = MAX_FONT_BYTES, checkActive: () -> Unit = {}) {
    val buffer = ByteArray(65536)
    var total = 0
    file.outputStream().use { output ->
        while (true) {
            checkActive()
            val n = read(buffer)
            if (n < 0) break
            total += n
            require(n > 0 && total <= limit)
            output.write(buffer, 0, n)
        }
        output.fd.sync()
    }
    java.io.DataInputStream(file.inputStream()).use {
        require(it.readInt() in setOf(0x00010000, 0x4f54544f, 0x74746366, 0x74727565))
    }
}

// CustomFallbackBuilder puts custom families *before* Android. Instead, retain the
// window's actual face and style only clusters where the system shaped a missing glyph.
internal fun Paint.withFallback(source: CharSequence, fallback: Typeface): Spanned? {
    if (source.isEmpty()) return null
    val text = source.toString()
    fun missing(paint: Paint, start: Int, end: Int): Boolean {
        val run = TextRunShaper.shapeTextRun(text, start, end - start, start, end - start, 0f, 0f, false, paint)
        return (0 until run.glyphCount()).any { run.getGlyphId(it) == 0 }
    }
    if (!missing(this, 0, text.length)) return null
    val alternative = Paint(this).apply { typeface = fallback }
    val breaks = BreakIterator.getCharacterInstance().apply { setText(text) }
    var result: SpannableString? = null
    var start = breaks.first()
    while (start < text.length) {
        val end = breaks.next()
        if (missing(this, start, end) && !missing(alternative, start, end)) {
            if (result == null) result = SpannableString(source)
            result.setSpan(TypefaceSpan(fallback), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        start = end
    }
    return result
}
