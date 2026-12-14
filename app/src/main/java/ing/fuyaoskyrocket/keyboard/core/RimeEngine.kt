/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.core

import ing.fuyaoskyrocket.keyboard.rime.schemaSwitches

import android.content.Context
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.data.DataManager
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigLeaf
import ing.fuyaoskyrocket.keyboard.rime.RimeDirectories
import ing.fuyaoskyrocket.keyboard.rime.RimeFrame
import ing.fuyaoskyrocket.keyboard.rime.RimeMenu
import ing.fuyaoskyrocket.keyboard.rime.RimeNative
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaInfo
import ing.fuyaoskyrocket.keyboard.rime.backup.RimeBackups
import ing.fuyaoskyrocket.keyboard.rime.backup.UserDictionaryTransaction
import ing.fuyaoskyrocket.keyboard.rime.update.RimeUpdateService
import timber.log.Timber
import java.io.File
import java.util.concurrent.Executors

/** One serial librime owner shared by the IME and settings. */
class RimeEngine(private val context: Context) : RimeApi, RimeLifecycleOwner {
    private val dispatcher = Executors.newSingleThreadExecutor { Thread(it, "rime-main") }.asCoroutineDispatcher()
    // A slow UI collector may suspend emit(). Do not let a second job enter the same session then.
    private val sessionLock = Mutex()
    private val lifecycleRegistry = RimeLifecycleRegistry()
    override val lifecycle: RimeLifecycle get() = lifecycleRegistry
    override val isReady get() = lifecycle.currentState == RimeLifecycle.State.READY

    // Back pressure preserves commits and forwarded keys even if the main thread lags.
    private val events = MutableSharedFlow<RimeEvent<*>>(extraBufferCapacity = 64)
    override val eventFlow = events.asSharedFlow()
    private val menu = RimeMenu(context)
    private val chinese = InputMethodEntry("rime", "Rime")
    private val english = InputMethodEntry("keyboard-us", context.getString(R.string.rime_ascii_mode))
    @Volatile override var inputMethodEntryCached = chinese
        private set
    @Volatile override var statusAreaActionsCached: Array<Action> = emptyArray()
        private set
    @Volatile override var inputPanelCached = RimeEvent.InputPanelEvent.Data()
        private set
    // Composition belongs to the keyboard's preedit panel, including remote and TYPE_NULL editors.
    override val clientPreeditCached = FormattedText.Empty

    private var clientUid: Int? = null
    private var bypass = false
    private var paged = false
    private var workspaceBusy = false
    private var schema = ""
    private var ascii = false
    private var restoreMode = false
    private var hasCandidates = false
    @Volatile private var verbose = AppPrefs.getInstance().internal.verboseLog.getValue()

    private suspend inline fun <T> onEngine(crossinline block: suspend () -> T): T =
        withContext(dispatcher) { sessionLock.withLock { block() } }

    // All attempts, including retries from settings, must finish recovery before opening the DB.
    private var fullDeploymentRequired = false

    private fun prepareWorkspace() {
        val application = KeyboardApplication.getInstance()
        DataManager.sync()
        val user = RimeRepository.rimeDir
        if (!application.isDirectBootMode) {
            if (RimeRepository.recoverSchemaChange()) fullDeploymentRequired = true
            UserDictionaryTransaction.recover(user, RimeBackups.workspace)
            val external = application.getExternalFilesDir(null) ?: application.filesDir
            if (RimeUpdateService.recoverInterruptedUpdate(external)) fullDeploymentRequired = true
        }
        check(user.isDirectory || user.mkdirs()) { "Cannot create the Rime user directory" }
    }

    private fun initialize(): Boolean {
        if (RimeNative.isEngineLoaded()) return true
        return try {
            prepareWorkspace()
            // A clean installation still needs direct typing to enter the download source.
            if (!RimeRepository.files.hasSchemaSource()) return false
            startEngine(fullDeploymentRequired)
        } catch (error: Exception) {
            Timber.e(error, "Could not prepare Rime data")
            false
        }
    }

    private fun startEngine(full: Boolean): Boolean {
        val loaded = RimeNative.start(
            RimeRepository.rimeDir.absolutePath, DataManager.rimeSharedDir.absolutePath, verbose, full
        )
        if (loaded) fullDeploymentRequired = false
        return loaded
    }

    fun start() {
        if (lifecycle.currentState != RimeLifecycle.State.STOPPED) return
        lifecycleRegistry.postEvent(RimeLifecycle.Event.ON_START)
        lifecycle.lifecycleScope.launch(dispatcher) {
            initialize()
            // A failed startup still allows direct input and retry from settings.
            lifecycleRegistry.postEvent(RimeLifecycle.Event.ON_READY)
            events.emit(RimeEvent.ReadyEvent())
        }
    }

    fun stop() {
        if (!isReady) return
        lifecycleRegistry.postEvent(RimeLifecycle.Event.ON_STOP)
        runBlocking(dispatcher) {
            RimeNative.stop()
            clearMenu()
            inputPanelCached = RimeEvent.InputPanelEvent.Data()
            hasCandidates = false
            workspaceBusy = false
            bypass = false
            restoreMode = true
            clientUid = null
        }
        lifecycleRegistry.postEvent(RimeLifecycle.Event.ON_STOPPED)
    }

    override fun setLogRule(verbose: Boolean) {
        this.verbose = verbose
    }

    override suspend fun save() = onEngine {
        if (!workspaceBusy && !RimeRepository.busy.value && RimeNative.isEngineLoaded() &&
            !RimeNative.isMaintenanceMode()) {
            prepareMaintenance()
            RimeNative.sync()
        }
    }

    override suspend fun reloadConfig() {
        RimeRepository.deploy(full = false)
    }

    private fun canInput(): Boolean = !workspaceBusy && !bypass &&
            RimeNative.isEngineLoaded() && !RimeNative.isMaintenanceMode()

    private fun restoreAsciiMode() {
        if (restoreMode) {
            RimeNative.setOption("ascii_mode", ascii)
            restoreMode = false
        }
    }

    override suspend fun sendKey(key: String, states: UInt, code: Int, up: Boolean, timestamp: Int) {
        if (key.isEmpty()) return
        if (key.codePointCount(0, key.length) > 1) {
            if (!up) commitLiteral(key)
            return
        }
        sendKey(RimeKeys.symbol(key.codePointAt(0)), KeyStates(states), code, up, timestamp)
    }

    override suspend fun sendKey(c: Char, states: UInt, code: Int, up: Boolean, timestamp: Int) =
        sendKey(RimeKeys.symbol(c.code), KeyStates(states), code, up, timestamp)

    override suspend fun sendKey(sym: Int, states: UInt, code: Int, up: Boolean, timestamp: Int) =
        sendKey(KeySym(sym), KeyStates(states), code, up, timestamp)

    override suspend fun sendKey(sym: KeySym, states: KeyStates, code: Int, up: Boolean, timestamp: Int) =
        onEngine {
            var handled = false
            if (!bypass && !workspaceBusy) {
                if (restoreMode && canInput()) restoreAsciiMode()
                // In the normal typing path one JNI call processes the key and returns its output.
                val frame = RimeNative.processKey(sym.sym, RimeKeys.modifiers(states, up), paged)
                handled = frame?.handled == true
                refresh(frame = frame)
            }
            if (!handled && (!states.virtual || !up)) {
                val unicode = RimeKeys.unicode(sym)
                if (states.virtual && unicode > 0) finishBeforeLiteral()
                events.emit(RimeEvent.KeyEvent(
                    RimeEvent.KeyEvent.Data(sym, states, unicode, up, timestamp)
                ))
            }
        }

    override suspend fun commitLiteral(text: String, target: LiteralTarget?) = onEngine {
        if (target != null && !target.enqueue()) return@onEngine
        // Decide under the engine lock, before a literal could force the user's candidate to commit.
        if (target?.deferIfBusy(inputPanelCached.preedit.isNotEmpty()) == true) return@onEngine
        finishBeforeLiteral(target)
        commit(text, target = target, last = true)
    }

    override suspend fun sendEditorKey(keyCode: Int) = onEngine {
        finishBeforeLiteral()
        events.emit(RimeEvent.EditorKeyEvent(keyCode))
    }

    private suspend fun finishBeforeLiteral(target: LiteralTarget? = null) {
        val preedit = inputPanelCached.preedit
        if (preedit.isEmpty()) return
        if (canInput()) {
            if (RimeNative.commitComposition()) {
                refresh(target = target)
            } else {
                // Some schemas have preedit but no candidate (e.g. partial codes).
                commit(preedit.toString(), target = target)
                clearComposition()
            }
        } else clearPanel()
    }

    private suspend fun commit(
        text: String, selected: Boolean = false, target: LiteralTarget? = null, last: Boolean = false
    ) {
        events.emit(RimeEvent.CommitStringEvent(RimeEvent.CommitStringEvent.Data(text, -1, selected, target, last)))
    }

    private suspend fun refresh(
        selected: Boolean = false, frame: RimeFrame? = RimeNative.snapshot(paged), target: LiteralTarget? = null
    ) {
        if (frame == null) {
            clearPanel()
            return
        }
        if (frame.commit.isNotEmpty()) commit(frame.commit, selected, target)
        updateMode(frame)
        val preedit = if (frame.preedit.isEmpty()) FormattedText.Empty else
            FormattedText.fromByteCursor(arrayOf(frame.preedit), intArrayOf(0), frame.cursorBytes)
        updatePanel(preedit)
        if (frame.candidates.isEmpty() && !hasCandidates) return
        hasCandidates = frame.candidates.isNotEmpty()
        if (paged) {
            events.emit(RimeEvent.PagedCandidateEvent(RimeEvent.PagedCandidateEvent.Data(
                frame.candidates, frame.highlighted, RimeEvent.PagedCandidateEvent.LayoutHint.NotSet,
                frame.hasPrevious, frame.hasNext
            )))
        } else {
            events.emit(RimeEvent.CandidateListEvent(RimeEvent.CandidateListEvent.Data(
                if (frame.hasNext) -1 else frame.candidates.size, frame.candidates
            )))
        }
    }

    private suspend fun updatePanel(preedit: FormattedText) {
        if (inputPanelCached.preedit == preedit) return
        inputPanelCached = RimeEvent.InputPanelEvent.Data(preedit)
        events.emit(RimeEvent.InputPanelEvent(inputPanelCached))
    }

    private suspend fun clearPanel() {
        updatePanel(FormattedText.Empty)
        if (hasCandidates) {
            hasCandidates = false
            events.emit(RimeEvent.CandidateListEvent(RimeEvent.CandidateListEvent.Data(0)))
            events.emit(RimeEvent.PagedCandidateEvent(RimeEvent.PagedCandidateEvent.Data.Empty))
        }
    }

    private suspend fun clearComposition() {
        if (canInput()) RimeNative.clearComposition()
        clearPanel()
    }

    private fun clearMenu() {
        schema = ""
        menu.clear()
        statusAreaActionsCached = emptyArray()
    }

    private suspend fun prepareMaintenance() {
        restoreMode = true
        clearMenu()
        clearPanel()
    }

    private suspend fun updateMode(frame: RimeFrame) {
        if (schema != frame.schemaId) {
            clearMenu()
            schema = frame.schemaId
        }
        ascii = frame.ascii
        updateEntry(if (ascii) english else chinese.copy(
            schemaName = frame.schemaName, schemaId = frame.schemaId
        ))
    }

    private suspend fun updateEntry(entry: InputMethodEntry) {
        if (inputMethodEntryCached == entry) return
        inputMethodEntryCached = entry
        events.emit(RimeEvent.IMChangeEvent(entry))
    }

    override suspend fun select(idx: Int) = onEngine { selectCandidate(idx, paged) }
    override suspend fun selectOnCurrentPage(idx: Int) = onEngine { selectCandidate(idx, true) }

    private suspend fun selectCandidate(index: Int, currentPage: Boolean): Boolean {
        if (index < 0 || !canInput() || !hasCandidates) return false
        val selected = RimeNative.selectCandidate(index, currentPage)
        refresh(selected)
        return selected
    }

    override suspend fun isEmpty() = onEngine { !hasCandidates && inputPanelCached.preedit.isEmpty() }
    override suspend fun reset() = onEngine { clearComposition() }
    override suspend fun moveCursor(position: Int) = onEngine {
        if (canInput()) {
            val raw = RimeNative.rawInput() ?: return@onEngine
            if (raw.isEmpty()) return@onEngine
            RimeNative.setCaret(rawCaretBytes(inputPanelCached.preedit.toString(), raw, position))
            refresh()
        }
    }

    override suspend fun searchWords(input: String) = onEngine {
        if (!canInput() || schema.isBlank() || input.isBlank() || input.length > 48) emptyList()
        else RimeNative.searchWords(schema, input).orEmpty().map { it.text }.filter(String::isNotBlank)
    }

    private fun installedInputs() = RimeNative.getEnabledSchemas().orEmpty().mapNotNull { row ->
        val id = row.firstOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        chinese.copy(schemaId = id, schemaName = row.getOrNull(1).orEmpty().ifBlank { id })
    }.distinctBy { it.schemaId }

    override suspend fun inputSchemas() = onEngine {
        if (canInput()) installedInputs() else emptyList()
    }

    override suspend fun selectInputSchema(id: String) = onEngine {
        if (!canInput() || installedInputs().none { it.schemaId == id }) return@onEngine false
        if (id != schema && !RimeNative.switchSchema(id)) return@onEngine false
        if (ascii) RimeNative.clearComposition()
        RimeNative.setOption("ascii_mode", false)
        restoreMode = false
        refresh()
        schema == id && !ascii
    }

    override suspend fun enabledIme() = arrayOf(chinese, english)
    override suspend fun currentIme() = inputMethodEntryCached
    override suspend fun toggleIme() = onEngine { setAscii(!ascii) }
    override suspend fun activateIme(ime: String) = onEngine { setAscii(ime == english.uniqueName) }

    private suspend fun setAscii(enabled: Boolean) {
        if (ascii != enabled) clearComposition()
        ascii = enabled
        restoreMode = true
        if (canInput()) {
            restoreAsciiMode()
            refresh()
        } else {
            updateEntry(if (ascii || bypass) english else chinese)
        }
    }

    override suspend fun focus(focus: Boolean) = onEngine {
        if (!focus) clearComposition()
        else if (canInput()) {
            restoreAsciiMode()
            refresh()
        }
    }

    override suspend fun focusOutIn() = reset()
    override suspend fun activate(uid: Int, pkgName: String) = onEngine {
        if (uid != clientUid) clearComposition()
        clientUid = uid
        RimeNative.setClient(pkgName)
    }

    override suspend fun deactivate(uid: Int) = onEngine {
        if (uid == clientUid) {
            clearComposition()
            clientUid = null
            RimeNative.setClient("")
        }
    }

    override suspend fun setCapFlags(flags: CapabilityFlags) = onEngine {
        val direct = RimeKeys.requiresDirectInput(flags)
        if (direct != bypass) {
            clearComposition()
            bypass = direct
            updateEntry(if (direct || ascii) english else chinese)
        }
    }

    private suspend fun refreshMenu(): Array<Action> {
        if (canInput()) {
            restoreAsciiMode()
            refresh()
            val title = inputMethodEntryCached.schemaName.ifBlank { inputMethodEntryCached.displayName }
            statusAreaActionsCached = menu.build(schema, title, ascii)
        } else clearMenu()
        return statusAreaActionsCached
    }

    override suspend fun toolbarSwitches() = onEngine {
        if (workspaceBusy || !RimeNative.isEngineLoaded() || RimeNative.isMaintenanceMode()) emptyList()
        else schemaSwitches(schema.ifBlank {
            RimeNative.getPreviousSchema() ?: RimeNative.getSelectedSchemas()?.firstOrNull().orEmpty()
        }, ascii)
    }

    override suspend fun statusArea() = onEngine { refreshMenu() }
    override suspend fun activateAction(id: Int) = onEngine {
        if (canInput()) {
            menu.activate(id)
            events.emit(RimeEvent.StatusAreaEvent(
                RimeEvent.StatusAreaEvent.Data(refreshMenu(), inputMethodEntryCached)
            ))
        }
    }

    override suspend fun getCandidates(offset: Int, limit: Int) = onEngine {
        if (canInput()) RimeNative.candidates(offset, limit) ?: emptyArray() else emptyArray()
    }

    override suspend fun getCandidateActions(idx: Int) = onEngine {
        if (idx >= 0 && hasCandidates && canInput()) arrayOf(CandidateAction(
            0, context.getString(R.string.rime_forget_candidate), false, "", false, false
        )) else emptyArray()
    }

    override suspend fun triggerCandidateAction(idx: Int, actionIdx: Int) = onEngine {
        if (canInput() && actionIdx == 0) {
            RimeNative.deleteCandidate(idx, paged)
            refresh()
        }
    }

    override suspend fun setCandidatePagingMode(mode: Int) = onEngine {
        val next = mode != 0
        if (paged != next) {
            clearPanel()
            paged = next
            if (canInput()) refresh()
        }
    }

    override suspend fun offsetCandidatePage(delta: Int) = onEngine {
        if (canInput() && delta != 0) {
            RimeNative.changePage(delta < 0)
            refresh()
        }
    }

    override suspend fun rimeIsEngineLoaded(): Boolean =
        onEngine { RimeNative.isEngineLoaded() }

    override suspend fun rimePrepareWorkspace() = onEngine {
        if (!RimeNative.isEngineLoaded()) prepareWorkspace()
    }

    override suspend fun rimeHasUsableSchema(): Boolean = onEngine {
        RimeNative.isEngineLoaded() && RimeRepository.files.hasDeployedSchema(
            RimeNative.getEnabledSchemas().orEmpty().mapNotNull { it.firstOrNull() }
        )
    }

    override suspend fun rimeEnsureEngine(): Boolean =
        onEngine { initialize() }

    override suspend fun rimeGetVersion(): String? =
        onEngine { RimeNative.getVersion() }

    override suspend fun rimeIsMaintenanceMode(): Boolean =
        onEngine { RimeNative.isMaintenanceMode() }

    override suspend fun rimeGetDirectories(): RimeDirectories? = onEngine {
        RimeNative.getDirectories()?.takeIf { it.size >= 2 }
            ?.let { RimeDirectories(userDir = it[0], sharedDir = it[1]) }
    }

    override suspend fun rimeSyncDirectory() = onEngine { RimeNative.getSyncDirectory() }

    override suspend fun rimeRestoreDictionaries(snapshots: List<File>) = onEngine {
        check(!RimeNative.isMaintenanceMode())
        prepareMaintenance()
        check(RimeNative.closeDictionaries())
        // The entire merge runs as one engine job so input cannot reopen the databases in between.
        UserDictionaryTransaction.merge(RimeRepository.rimeDir, RimeBackups.workspace, snapshots) {
            RimeNative.restoreUserDictionary(it.absolutePath)
        }
    }

    override suspend fun rimeGetAvailableSchemas(): List<RimeSchemaInfo> = onEngine {
        val rows = checkNotNull(RimeNative.getAvailableSchemas()) { "Failed to read available Rime schemas" }
        rows.mapNotNull { RimeSchemaInfo.fromRow(it) }
    }

    override suspend fun rimeGetSelectedSchemas(): List<String> =
        onEngine {
            val schemas = checkNotNull(RimeNative.getSelectedSchemas()) { "Failed to read enabled Rime schemas" }
            schemas.toList()
        }

    override suspend fun rimeSetSelectedSchemas(ids: List<String>): Boolean =
        onEngine { RimeNative.setSelectedSchemas(ids.toTypedArray()) }

    override suspend fun rimeGetPreviousSchema(): String? =
        onEngine { RimeNative.getPreviousSchema() }

    override suspend fun rimeSelectSchema(schemaId: String): Boolean =
        onEngine { RimeNative.selectSchema(schemaId) }

    override suspend fun rimeGetConfigLeaves(configId: String): List<RimeConfigLeaf>? =
        onEngine {
            RimeNative.getConfigLeaves(configId)?.map { RimeConfigLeaf.fromRow(it) }
        }

    override suspend fun rimeReadNativeLog(): String =
        onEngine { RimeNative.readNativeLog() }

    override suspend fun rimeClearNativeLog() =
        onEngine { RimeNative.clearNativeLog() }

    override suspend fun rimeDeploymentOutcome(): Int =
        onEngine { RimeNative.getDeploymentOutcome() }

    override suspend fun rimeSetWorkspaceBusy(busy: Boolean) = onEngine {
        if (busy && !workspaceBusy) clearComposition()
        workspaceBusy = busy
    }

    override suspend fun rimeReload() = onEngine {
        prepareMaintenance()
        RimeNative.deploy(false)
    }

    override suspend fun rimeDeployFull() = onEngine<Unit> {
        prepareMaintenance()
        if (!RimeRepository.files.hasSchemaSource()) {
            RimeNative.stop()
        } else if (RimeNative.isEngineLoaded()) {
            RimeNative.deploy(true)
        } else {
            startEngine(full = true)
        }
    }

    override suspend fun rimeSync() = onEngine {
        prepareMaintenance()
        RimeNative.sync()
    }
}
