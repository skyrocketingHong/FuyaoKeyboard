/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.data.clipboard

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.annotation.Keep
import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ing.fuyaoskyrocket.keyboard.data.CLIPBOARD_DB
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardDao
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardDatabase
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardDatabase_Impl
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardEntry
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.utils.WeakHashSet
import ing.fuyaoskyrocket.keyboard.utils.appContext
import ing.fuyaoskyrocket.keyboard.utils.clipboardManager
import java.util.concurrent.atomic.AtomicReference
import timber.log.Timber

object ClipboardManager : ClipboardManager.OnPrimaryClipChangedListener,
    CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.Default) {
    private lateinit var clbDb: ClipboardDatabase
    private lateinit var clbDao: ClipboardDao

    fun interface OnClipboardUpdateListener {
        fun onUpdate(entry: ClipboardEntry)
    }

    private val clipboardManager = appContext.clipboardManager

    private val mutex = Mutex()

    /** Keep background clipboard capture out of the database while its files are copied or replaced. */
    internal suspend fun <T> withStableHistory(action: suspend () -> T): T = mutex.withLock { action() }

    internal suspend fun backupEstimate() = ing.fuyaoskyrocket.keyboard.data.PartEstimate(
        clbDao.itemCount(), clbDao.backupBytes())

    internal suspend fun backupRows(consume: (ClipboardEntry) -> Unit) = withStableHistory {
        var after = 0
        while (true) {
            val batch = clbDao.backupRows(after)
            if (batch.isEmpty()) break
            batch.forEach(consume)
            after = batch.last().id
        }
    }

    internal suspend fun stageHistory(file: java.io.File, populate: suspend (ClipboardDao) -> Unit) {
        val database = Room.databaseBuilder<ClipboardDatabase>(appContext, file.absolutePath,
            factory = ::ClipboardDatabase_Impl)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE).build()
        try {
            populate(database.clipboardDao())
        } finally {
            database.close()
        }
    }

    var itemCount: Int = 0
        private set

    private suspend fun updateItemCount() {
        itemCount = clbDao.itemCount()
    }

    private val onUpdateListeners = WeakHashSet<OnClipboardUpdateListener>()

    var transformer: ((String) -> String)? = null

    fun addOnUpdateListener(listener: OnClipboardUpdateListener) {
        onUpdateListeners.add(listener)
    }

    fun removeOnUpdateListener(listener: OnClipboardUpdateListener) {
        onUpdateListeners.remove(listener)
    }

    private val enabledPref = AppPrefs.getInstance().clipboard.clipboardListening

    @Keep
    private val enabledListener = ManagedPreference.OnChangeListener<Boolean> { _, value ->
        if (value) {
            clipboardManager.addPrimaryClipChangedListener(this)
        } else {
            clipboardManager.removePrimaryClipChangedListener(this)
        }
    }

    private val limitPref = AppPrefs.getInstance().clipboard.clipboardHistoryLimit

    @Keep
    private val limitListener = ManagedPreference.OnChangeListener<Int> { _, _ ->
        launch { removeOutdated() }
    }

    private val latest = AtomicReference<ClipboardEntry?>()
    val lastEntry: ClipboardEntry? get() = latest.get()

    /** A view recreated after a paste must not restore the chip or discard a newer copy. */
    fun consumeSuggestion(entry: ClipboardEntry) {
        latest.compareAndSet(entry, null)
    }

    private fun updateLastEntry(entry: ClipboardEntry) {
        latest.set(entry)
        onUpdateListeners.forEach { it.onUpdate(entry) }
    }

    internal fun replaceHistory(action: () -> Unit) {
        clbDb.close()
        try {
            action()
        } finally {
            openDatabase(appContext)
        }
    }

    private fun openDatabase(context: Context) {
        // A missing Room implementation must fail the variant at compile time, before startup.
        clbDb = Room
            .databaseBuilder<ClipboardDatabase>(context, CLIPBOARD_DB, factory = ::ClipboardDatabase_Impl)
            // allow wipe the database instead of crashing when downgrade
            .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
            .build()
        clbDao = clbDb.clipboardDao()
    }

    fun init(context: Context) {
        openDatabase(context)
        enabledListener.onChange(enabledPref.key, enabledPref.getValue())
        enabledPref.registerOnChangeListener(enabledListener)
        limitListener.onChange(limitPref.key, limitPref.getValue())
        limitPref.registerOnChangeListener(limitListener)
        launch { updateItemCount() }
    }

    suspend fun get(id: Int) = clbDao.get(id)

    suspend fun haveUnpinned() = clbDao.haveUnpinned()

    fun allEntries() = clbDao.allEntries()

    suspend fun pin(id: Int) = mutex.withLock { clbDao.updatePinStatus(id, true) }

    suspend fun unpin(id: Int) = mutex.withLock { clbDao.updatePinStatus(id, false) }

    suspend fun updateText(id: Int, text: String) = mutex.withLock {
        lastEntry?.let {
            if (id == it.id) updateLastEntry(it.copy(text = text))
        }
        clbDao.updateText(id, text)
    }

    // History expiry and manual removal share the same soft-delete flag. A previous panel
    // may finish cleanup while another panel still offers Undo.
    private val undoable = mutableSetOf<Int>()

    private suspend fun markForUndo(ids: IntArray) {
        clbDao.markAsDeleted(*ids)
        for (id in ids) undoable.add(id)
        updateItemCount()
    }

    suspend fun delete(id: Int) = mutex.withLock { markForUndo(intArrayOf(id)) }

    suspend fun deleteAll(skipPinned: Boolean = true): IntArray = mutex.withLock {
        val ids = if (skipPinned) {
            clbDao.findUnpinnedIds()
        } else {
            clbDao.findAllIds()
        }
        markForUndo(ids)
        ids
    }

    suspend fun undoDelete(vararg ids: Int) = mutex.withLock {
        clbDao.undoDelete(*ids)
        for (id in ids) undoable.remove(id)
        updateItemCount()
    }

    suspend fun finishDelete(vararg ids: Int) = mutex.withLock {
        for (id in ids) undoable.remove(id)
        clbDao.purgeDeletedExcept(*undoable.toIntArray())
    }

    suspend fun nukeTable() = mutex.withLock {
        withContext(coroutineContext) {
            clbDb.clearAllTables()
        }
        undoable.clear()
        updateItemCount()
    }

    private var lastClipTimestamp = -1L
    private var lastClipHash = 0

    override fun onPrimaryClipChanged() {
        val clip = clipboardManager.primaryClip ?: return
        /**
         * skip duplicate ClipData
         * https://developer.android.com/reference/android/content/ClipboardManager.OnPrimaryClipChangedListener#onPrimaryClipChanged()
         */
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val timestamp = clip.description.timestamp
            if (timestamp == lastClipTimestamp) return
            lastClipTimestamp = timestamp
        } else {
            val timestamp = System.currentTimeMillis()
            val hash = clip.hashCode()
            if (timestamp - lastClipTimestamp < 100L && hash == lastClipHash) return
            lastClipTimestamp = timestamp
            lastClipHash = hash
        }
        launch {
            mutex.withLock {
                val entry = ClipboardEntry.fromClipData(clip, transformer) ?: return@withLock
                if (entry.text.isBlank()) return@withLock
                try {
                    clbDao.find(entry.text, entry.sensitive)?.let {
                        updateLastEntry(it.copy(timestamp = entry.timestamp))
                        clbDao.updateTime(it.id, entry.timestamp)
                        return@withLock
                    }
                    val insertedEntry = clbDb.withTransaction {
                        val rowId = clbDao.insert(entry)
                        removeOutdated()
                        // new entry can be deleted immediately if clipboard limit == 0
                        clbDao.get(rowId) ?: entry
                    }
                    updateLastEntry(insertedEntry)
                    updateItemCount()
                } catch (exception: Exception) {
                    Timber.w("Failed to update clipboard database: ${exception.javaClass.simpleName}")
                    updateLastEntry(entry)
                }
            }
        }
    }

    private suspend fun removeOutdated() {
        val limit = limitPref.getValue()
        val unpinned = clbDao.getAllUnpinned()
        if (unpinned.size > limit) {
            // the last one we will keep
            val last = unpinned
                .sortedBy { it.id }
                .getOrNull(unpinned.size - limit)
            // delete all unpinned before that, or delete all when limit <= 0
            clbDao.markUnpinnedAsDeletedEarlierThan(last?.timestamp ?: System.currentTimeMillis())
        }
    }

}
