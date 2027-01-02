// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.data.NATIVE_DICTIONARY_PREFERENCES
import ing.fuyaoskyrocket.keyboard.input.voice.digest
import ing.fuyaoskyrocket.keyboard.input.voice.sha256
import ing.fuyaoskyrocket.keyboard.lm.validModelUrl
import ing.fuyaoskyrocket.keyboard.rime.update.DownloadProgress
import ing.fuyaoskyrocket.keyboard.rime.update.HttpDownloader
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** A dictionary is always added by the user. Only its local subscription has an address.
 * Cached tables restored from a backup do not give the sender a network capability. */
internal object DictionaryUpdates {
    private const val JOB = 0x465944
    private const val LIMIT = 512L shl 20
    private val app get() = KeyboardApplication.getInstance()
    private val prefs get() = app.getSharedPreferences(NATIVE_DICTIONARY_PREFERENCES, Context.MODE_PRIVATE)
    private val writer = Mutex()
    private val scheduler get() = checkNotNull(app.getSystemService(JobScheduler::class.java))
    val automatic get() = prefs.getBoolean("automatic", true)
    fun subscribed(book: Lexicon) = prefs.contains(book.id)
    fun fixedVersion(book: Lexicon) = prefs.getString(book.id, null)?.let(::latestDictionaryLink) != null
    fun host(book: Lexicon) = prefs.getString(book.id, null)?.let { Uri.parse(it).host }

    @Synchronized
    fun schedule(enabled: Boolean? = null) {
        if (app.isDirectBootMode) return
        val on = enabled ?: automatic
        if (on && prefs.all.keys.any { it.length == 64 }) {
            if (scheduler.getPendingJob(JOB) == null) {
                val job = JobInfo.Builder(JOB, ComponentName(app, DictionaryUpdateJob::class.java))
                    .setPeriodic(TimeUnit.DAYS.toMillis(1)).setPersisted(true)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setRequiresStorageNotLow(true).setRequiresBatteryNotLow(true).build()
                check(scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS)
            }
        } else scheduler.cancel(JOB)
        if (enabled != null) prefs.edit().putBoolean("automatic", enabled).apply()
    }

    @Synchronized
    fun forget(book: Lexicon) {
        val id = book.id
        prefs.edit().remove(id).remove("tag:$id").remove("date:$id").remove("hash:$id").apply()
        runCatching { schedule() }
    }

    @Synchronized
    private fun rememberSource(id: String, url: String, hash: String, validator: HttpDownloader.Validator) {
        // A concurrent removal must not restore the subscription after the last byte arrives.
        if (NativeLexicons.library.list().none { it.id == id && it.active.sourceHash == hash }) return
        prefs.edit().putString(id, url).putString("tag:$id", validator.etag)
            .putLong("date:$id", validator.modified).putString("hash:$id", hash).apply()
        runCatching { schedule() }
    }

    suspend fun refresh(book: Lexicon, background: Boolean = false, progress: DownloadProgress? = null) {
        val url = checkNotNull(prefs.getString(book.id, null))
        install(book.method, book.category, book.table, url, null, progress, book, background)
    }

    suspend fun install(method: String, category: String, table: String, url: String, local: Uri?,
                        progress: DownloadProgress?, expected: Lexicon? = null, background: Boolean = false,
                        customName: String = "", autoUpdate: Boolean? = null) =
        withContext(Dispatchers.IO) {
            require((local != null && local.scheme == "content" && url.isEmpty()) ||
                (local == null && url.length <= 4096 && validModelUrl(url) && '#' !in url))
            require(table.length <= 256 && category in dictionaryKinds && validDictionaryName(customName))
            writer.withLock {
                val id = listOf(method, table, local?.toString() ?: url).joinToString("\u0000").encodeToByteArray().sha256()
                val old = NativeLexicons.library.list().find { it.id == id }
                if (expected != null) check(old == expected)
                if (background && old?.canAutoUpdate(subscribed(old), automatic) != true) return@withLock
                val label = customName.trim().ifEmpty { old?.customName.orEmpty() }
                val updates = autoUpdate ?: old?.autoUpdate ?: true
                val configured = old?.copy(customName = label, autoUpdate = updates,
                    category = category, paused = old.paused && expected == null)
                val work = Files.createTempDirectory(app.cacheDir.toPath(), "native-table-").toFile()
                try {
                    val present = old != null && NativeLexicons.library.hasIndex(old)
                    // A backup or a rollback may have switched the active source under a cached ETag.
                    val validator = if (old != null && present && !old.paused && subscribed(old) &&
                        prefs.getString("hash:$id", null) == old.active.sourceHash)
                        HttpDownloader.Validator(prefs.getString("tag:$id", null), prefs.getLong("date:$id", 0L))
                    else HttpDownloader.Validator()
                    val source = if (local != null) {
                        val file = work.resolve("input")
                        checkNotNull(app.contentResolver.openInputStream(local)).use { input ->
                            file.outputStream().use { output ->
                                val buffer = ByteArray(65536)
                                var total = 0L
                                while (true) {
                                    ensureActive()
                                    val count = input.read(buffer)
                                    if (count == -1) break
                                    total += count
                                    require(count > 0 && total <= LIMIT)
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                        file
                    } else HttpDownloader.download(url, work.resolve("source"), LIMIT, progress, validator)
                    if (source == null) {
                        // A 304 still needs to publish user edits made while re-adding the source.
                        if (configured != old) NativeLexicons.change(old, configured)
                        return@withLock
                    }
                    val hash = source.digest()
                    if (old?.active?.sourceHash != hash || !present) {
                        progress?.onProgress(0, 0)
                        val index = work.resolve("compiled")
                        val compiler = DictionaryCompiler(work, method)
                        val fallback by lazy { NativeLexicons.library.fallback() }
                        val name = RimeDictionaryReader.read(source, method, { fallback(it) }, table) { parts, text, score ->
                            ensureActive()
                            compiler.add(parts, text, score)
                        }
                        compiler.build(index)
                        val dictionary = Dictionary.open(index, validate = true)
                        val active = LexiconIndex(dictionary.fileChecksum, hash, name, dictionary.entries)
                        val next = configured?.copy(active = active, previous = when {
                            !present || configured.active.sha256 == active.sha256 -> configured.previous
                            else -> configured.active
                        }, paused = false)
                            ?: Lexicon(id, method, active, category = category, table = table,
                                customName = label, autoUpdate = updates,
                                priority = if (category in setOf("wiki", "moegirl", "names", "places", "poetry")) 0 else 1)
                        ensureActive()
                        if (background && !automatic) return@withLock
                        NativeLexicons.change(old, next, index)
                    } else if (configured != old) {
                        NativeLexicons.change(old, configured)
                    }
                    if (local == null) rememberSource(id, url, hash, validator)
                } finally {
                    work.deleteRecursively()
                }
            }
        }
}

class DictionaryUpdateJob : JobService() {
    private var task: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as KeyboardApplication
        if (app.isDirectBootMode || !DictionaryUpdates.automatic) return false
        task = app.coroutineScope.launch(Dispatchers.IO) {
            for (book in NativeLexicons.library.list()) {
                if (!isActive || !DictionaryUpdates.automatic) break
                if (!book.canAutoUpdate(DictionaryUpdates.subscribed(book), DictionaryUpdates.automatic) ||
                    DictionaryUpdates.fixedVersion(book)) continue
                try {
                    DictionaryUpdates.refresh(book, background = true)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // One unreachable source must not prevent updates to the remaining dictionaries.
                    continue
                }
            }
        }.also { job ->
            job.invokeOnCompletion {
                mainExecutor.execute {
                    if (task === job) {
                        task = null
                        jobFinished(params, false)
                    }
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        task = null
        return true
    }
}
