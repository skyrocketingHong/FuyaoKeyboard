// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data.emoji

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.text.TextRunShaper
import androidx.annotation.MainThread
import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files

/** The catalog and the appearance are independent. Only an explicit download goes online. */
internal object EmojiFonts {
    private const val SELECTED = "font_id"
    private val app get() = KeyboardApplication.getInstance()
    private val preferences get() = app.getSharedPreferences("emoji", Context.MODE_PRIVATE)
    private val root get() = File(app.noBackupFilesDir, "emoji-fonts")

    data class State(
        val selected: EmojiFont = EmojiFont.System,
        val typeface: Typeface? = null,
        val installed: Set<EmojiFont> = emptySet(),
        val ready: Boolean = false,
        val busy: Boolean = false,
        val downloading: EmojiFont? = null,
        val percent: Int = 0,
        @StringRes val error: Int? = null
    ) {
        val choices get() = EmojiFont.entries.filter { it.asset == null || it in installed }
        // Fall back for the entire sequence instead of drawing separate people, tones or flags.
        private val glyphs by lazy { Paint().apply { typeface = this@State.typeface } }

        @MainThread
        fun faceFor(text: String) = typeface?.takeIf { selected.supportsTone(text) && glyphs.hasGlyph(text) }
    }

    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    val faceChanges = state.map { it.typeface }.distinctUntilChanged()
    private var job: Job? = null

    @MainThread
    fun load() {
        if (state.value.ready) return
        runOperation { previous ->
            File(root, "download").deleteRecursively()
            val installed = EmojiFont.online.filterTo(mutableSetOf()) {
                val asset = checkNotNull(it.asset)
                asset.present(asset.file(root))
            }
            val saved = EmojiFont.saved(preferences.getString(SELECTED, null),
                preferences.getBoolean("monochrome", false))
            val available = previous.copy(installed = installed)
            try {
                available.copy(selected = saved, typeface = open(saved))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A later download must not reactivate a missing face before the user selects it.
                preferences.edit().putString(SELECTED, EmojiFont.System.id).apply()
                available.copy(error = R.string.emoji_font_fallback)
            }
        }
    }

    @MainThread
    fun select(font: EmojiFont) {
        if (!state.value.ready || font !in state.value.choices) return
        runOperation { previous ->
            val face = open(font)
            check(preferences.edit().putString(SELECTED, font.id).remove("monochrome").commit())
            previous.copy(selected = font, typeface = face)
        }
    }

    @MainThread
    fun download(font: EmojiFont) {
        val asset = font.asset ?: return
        if (!state.value.ready || font in state.value.installed) return
        runOperation(font) { previous ->
            asset.install(root) { percent ->
                val current = mutable.value
                if (current.percent != percent) mutable.value = current.copy(percent = percent)
            }
            previous.copy(installed = previous.installed + font)
        }
    }

    @MainThread
    fun cancel() {
        if (state.value.downloading != null && state.value.percent < 100) job?.cancel()
    }

    @MainThread
    fun delete(font: EmojiFont) {
        val asset = font.asset ?: return
        if (font !in state.value.installed) return
        runOperation { previous ->
            Files.deleteIfExists(asset.file(root).toPath())
            val next = previous.copy(installed = previous.installed - font)
            if (font == previous.selected) {
                preferences.edit().putString(SELECTED, EmojiFont.System.id).apply()
                next.copy(selected = EmojiFont.System, typeface = null)
            } else next
        }
    }

    @MainThread
    private fun runOperation(download: EmojiFont? = null, block: suspend (State) -> State) {
        if (state.value.busy || app.isDirectBootMode) return
        val previous = state.value.copy(error = null)
        mutable.value = previous.copy(busy = true, downloading = download)
        job = app.coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val next = try {
                withContext(Dispatchers.IO) { block(previous) }
            } catch (_: CancellationException) {
                previous
            } catch (_: InsufficientFontSpace) {
                previous.copy(error = R.string.emoji_font_no_space)
            } catch (_: Exception) {
                previous.copy(error = if (download == null) R.string.emoji_font_failed else R.string.emoji_font_download_failed)
            }
            mutable.value = next.copy(ready = true)
        }
    }

    private suspend fun open(style: EmojiFont): Typeface? {
        if (style == EmojiFont.System) return null
        if (style == EmojiFont.Monochrome) return app.resources.getFont(R.font.noto_emoji)
        val asset = checkNotNull(style.asset)
        val file = asset.file(root)
        asset.verify(file)
        // Font.Builder maps the file. Keep large bitmap tables off the managed heap.
        val font = Font.Builder(file).build()
        val face = Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build()).build()
        checkColorGlyph(font, face)
        return face
    }

    // A successful Typeface build alone can mask an unsupported bitmap table or a system fallback.
    private fun checkColorGlyph(font: Font, face: Typeface) {
        val sample = "😀"
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textSize = 48f }
        val run = TextRunShaper.shapeTextRun(sample, 0, sample.length, 0, sample.length, 0f, 0f, false, paint)
        check(run.glyphCount() == 1 && run.getGlyphId(0) != 0 &&
            run.getFont(0).sourceIdentifier == font.sourceIdentifier)
        val bitmap = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bitmap).drawText(sample, 8f, 56f, paint)
            val pixels = IntArray(80 * 80)
            bitmap.getPixels(pixels, 0, 80, 0, 0, 80, 80)
            check(pixels.any { Color.alpha(it) > 128 && Color.red(it) != Color.blue(it) })
        } finally {
            bitmap.recycle()
        }
    }
}
