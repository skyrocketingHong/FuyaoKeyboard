// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data.emoji

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import androidx.annotation.MainThread
import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import ing.fuyaoskyrocket.keyboard.rime.update.HttpException
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** One serialized update and one snapshot shared by settings, candidates and the picker. */
internal object EmojiLibrary {
    private const val SELECTED = "font_id"
    private val app get() = KeyboardApplication.getInstance()
    private val preferences get() = app.getSharedPreferences("emoji", Context.MODE_PRIVATE)
    private fun store(source: EmojiResource) = EmojiStore(app.noBackupFilesDir, source)

    data class State(
        val catalog: EmojiCatalog? = null,
        val selected: EmojiResource? = null,
        val typeface: Typeface? = null,
        val installed: Map<EmojiResource, InstalledEmoji> = emptyMap(),
        val ready: Boolean = false,
        val busy: Boolean = false,
        val working: EmojiResource? = null,
        val percent: Int = -1,
        val pending: EmojiUpdate? = null,
        val statusFor: EmojiResource? = null,
        @StringRes val result: Int? = null
    ) {
        val choices get() = listOf(null) + EmojiResource.fonts.filter { it in installed }
        private val glyphs by lazy { Paint().apply { typeface = this@State.typeface } }

        @MainThread
        fun faceFor(text: String) = typeface?.takeIf { selected?.supportsTone(text) == true && glyphs.hasGlyph(text) }

        fun applied(item: InstalledEmoji, source: EmojiResource, face: Typeface?, list: EmojiCatalog?) = copy(
            installed = installed + (source to item),
            typeface = if (selected == source) face else typeface,
            catalog = if (source == EmojiResource.Unicode) checkNotNull(list) else catalog,
            result = R.string.emoji_applied
        )
    }

    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    val appearance = state.map { it.catalog to it.typeface }.distinctUntilChanged()
    val faceChanges = state.map { it.typeface }.distinctUntilChanged()
    private var job: Job? = null

    @MainThread
    fun load() {
        if (state.value.ready) return
        runOperation { initial ->
            val root = app.noBackupFilesDir
            root.resolve("emoji-fonts/download").deleteRecursively()
            val installed = mutableMapOf<EmojiResource, InstalledEmoji>()
            var catalog: EmojiCatalog? = null
            var error: Int? = null
            for (source in EmojiResource.entries) {
                try {
                    val item = store(source).installed() ?: continue
                    if (source == EmojiResource.Unicode) {
                        check(item.verified())
                        catalog = parse(item.file, EmojiCatalog.BUILTIN_VERSION)
                    }
                    installed[source] = item
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = R.string.emoji_update_failed
                }
            }
            val saved = EmojiResource.saved(preferences.getString(SELECTED, null),
                preferences.getBoolean("monochrome", false))
            val available = initial.copy(installed = installed, catalog = catalog, result = error)
            if (saved == null) return@runOperation available
            try {
                available.copy(selected = saved, typeface = open(saved, installed.getValue(saved)))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                preferences.edit().putString(SELECTED, "system").remove("monochrome").apply()
                available.copy(result = R.string.emoji_font_fallback)
            }
        }
    }

    private suspend fun open(font: EmojiResource, item: InstalledEmoji): Typeface {
        check(item.verified())
        return EmojiFont.open(item.file, font)
    }

    @MainThread
    fun select(font: EmojiResource?) {
        if (!state.value.ready || font !in state.value.choices) return
        runOperation { previous ->
            val face = font?.let { open(it, previous.installed.getValue(it)) }
            check(preferences.edit().putString(SELECTED, font?.id ?: "system").remove("monochrome").commit())
            previous.copy(selected = font, typeface = face)
        }
    }

    /** First install uses the latest snapshot. Replacements show the revision and size before transfer. */
    @MainThread
    fun checkLatest(source: EmojiResource) {
        if (!state.value.ready) return
        runOperation(source) { previous ->
            val latest = EmojiUpdates.latest(source, previous.catalog?.version ?: EmojiCatalog.BUILTIN_VERSION)
            val old = previous.installed[source]
            when {
                old == null -> install(previous, latest)
                latest.revision.matches(old.revision) && old.verified() ->
                    previous.copy(result = R.string.emoji_current)
                else -> previous.copy(pending = latest)
            }
        }
    }

    @MainThread
    fun confirmUpdate() {
        val update = state.value.pending ?: return
        runOperation(update.source) { install(it, update) }
    }

    @MainThread
    fun dismissUpdate() {
        if (!state.value.busy) mutable.value = state.value.copy(pending = null)
    }

    private fun parse(file: File, minimum: String) = file.inputStream().use {
        EmojiCatalog.parse(EmojiCatalog.readBounded(it), EmojiUpdates.groups, minimum)
    }

    private suspend fun install(previous: State, update: EmojiUpdate): State {
        val source = update.source
        // Waiting for download headers is already part of installation.
        mutable.value = mutable.value.copy(percent = 0)
        var face: Typeface? = null
        var catalog: EmojiCatalog? = null
        val installed = store(source).install(update, { percent ->
            val current = mutable.value
            if (current.percent != percent) mutable.value = current.copy(percent = percent)
        }) { file ->
            if (source == EmojiResource.Unicode) {
                catalog = parse(file, previous.catalog?.version ?: EmojiCatalog.BUILTIN_VERSION)
                check(catalog.version == update.revision.version)
            } else {
                // Check the real rendered glyph before changing the on-disk receipt.
                face = EmojiFont.open(file, source)
            }
        }
        return previous.applied(installed, source, face, catalog)
    }

    @MainThread
    fun cancel() {
        if (state.value.working != null && state.value.percent < 100) job?.cancel()
    }

    @MainThread
    fun remove(source: EmojiResource) {
        if (source !in state.value.installed) return
        runOperation { previous ->
            store(source).delete()
            val next = previous.copy(installed = previous.installed - source)
            when (source) {
                EmojiResource.Unicode -> next.copy(catalog = null, result = R.string.emoji_restored)
                previous.selected -> {
                    preferences.edit().putString(SELECTED, "system").apply()
                    next.copy(selected = null, typeface = null)
                }
                else -> next
            }
        }
    }

    @MainThread
    private fun runOperation(source: EmojiResource? = null, block: suspend (State) -> State) {
        if (state.value.busy || app.isDirectBootMode) return
        val previous = state.value.copy(result = null, statusFor = source, pending = null)
        mutable.value = previous.copy(busy = true, working = source)
        job = app.coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val next = try {
                withContext(Dispatchers.IO) { block(previous) }
            } catch (_: CancellationException) {
                previous
            } catch (_: InsufficientEmojiSpace) {
                previous.copy(result = R.string.emoji_font_no_space)
            } catch (error: Exception) {
                val progress = mutable.value.percent
                previous.copy(result = when {
                    source == null -> R.string.emoji_font_failed
                    error is HttpException && error.statusCode in listOf(403, 429) -> R.string.emoji_access_limited
                    error is SocketTimeoutException -> R.string.emoji_timeout
                    error is UnknownHostException || error is SocketException || error is SSLException ->
                        R.string.emoji_connection_failed
                    progress < 0 && error is IOException -> R.string.emoji_connection_failed
                    progress < 0 -> R.string.emoji_version_invalid
                    progress < 100 -> R.string.emoji_download_failed
                    else -> R.string.emoji_update_failed
                })
            }
            mutable.value = next.copy(ready = true)
        }
    }
}
