/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.core

import ing.fuyaoskyrocket.keyboard.rime.schemaSwitches

import android.content.Context
import ing.fuyaoskyrocket.keyboard.lm.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
import ing.fuyaoskyrocket.keyboard.rime.RimeSessionLock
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
    private val sessionLock = RimeSessionLock()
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
    @Volatile override var activeSchemaCached: InputMethodEntry? = null
        private set
    private val schema get() = activeSchemaCached?.schemaId.orEmpty()
    private var ascii = false
    private var restoreMode = false
    private var hasCandidates = false
    private var editor: ModelEditor? = null
    private var localComposition = false
    private var order: LocalOrder? = null
    private var conversions = emptyList<String>()
    private var inference: Job? = null
    private var generation = 0L
    private var lastFrame: RimeFrame? = null
    private var displayedHead = emptyArray<CandidateWord>()
    private var modelTicket = ModelPolicy.current
    private var modelRevision = TextModels.revision
    private val localRequested get() = ModelPolicy.enabled(modelTicket)
    private var binding: String? = null
    private fun changeBinding(next: String?) {
        if (binding == next) return
        binding = next
        invalidateOrder()
        localComposition = false
        ModelPolicy.invalidate()
        modelTicket = ModelPolicy.current
        editor?.let { owner ->
            val old = owner.bind(next != null)
            val mode = modelTicket
            lifecycle.lifecycleScope.launch {
                TextModels.forget(old)
                // Warm the eligible binding without waiting for a cursor read or a second key.
                if (next != null && owner.valid && owner.bound && ModelPolicy.enabled(mode) && TextModels.ready())
                    ModelPolicy.ready(mode, owner)
            }
        }
    }

    private fun route(frame: RimeFrame): String? {
        if (!localRequested || editor?.valid != true || frame.ascii || bypass || !canInput()) return null
        val id = frame.schemaId
        val prefs = AppPrefs.getInstance().keyboard
        if (id in prefs.modelExclusions.getValue() ||
            !LanguageBinding.eligible(id, frame.schemaName, prefs.schemaProfiles.getValue()) ||
            supportFor(id) == SchemaSupport.Native || RimeNative.getOption("traditionalization")) return null
        val switches = runCatching { schemaSwitches(id, false) }.getOrNull() ?: return null
        val protection = spellingRules.effective(switches)
        if (protection !== activeSpelling) {
            activeSpelling = protection
            ownerTraceReset()
            invalidateOrder()
        }
        return id.takeIf { LanguageBinding.simplifiedOutput(switches) }
    }

    private var support: SchemaSupport? = null
    private var spellingRules = FuzzyPinyin.None
    private var activeSpelling = FuzzyPinyin.None
    private var keyEvidence: KeyEvidence? = null
    private fun ownerTraceReset() { editor?.keyTrace?.clear() }
    private var dictionaryId = ""
    private var compositionCode = ""

    private fun feedback(index: Int): LearnFeedback? {
        if (binding == null || !ModelPolicy.learning(modelTicket) || editor?.valid != true || editor?.personalized != true || index < 0) return null
        val offered = order?.items?.take(4)?.firstOrNull { it.correction }
        val chosen = order?.items?.getOrNull(index)
        return LearnFeedback(schema, dictionaryId, compositionCode, index + 1,
            displayedHead.firstOrNull()?.text.orEmpty(), chosen?.pattern,
            offered != null, offered?.pattern, prediction = order?.predictions == true).also {
            it.personalOffered = order?.items?.any { item -> item.personal } == true
            it.personalPicked = chosen?.personal == true
            if (!it.prediction && ModelPolicy.keyLearning(modelTicket) &&
                (chosen?.correction != true || chosen.keyEdit != null)) {
                it.keyUpdate = keyEvidence?.update(chosen?.keyEdit)
            }
        }
    }

    private fun supportFor(id: String): SchemaSupport {
        if (schema == id) support?.let { return it }
        val leaves = runCatching { RimeNative.getConfigLeaves(id)?.map(RimeConfigLeaf::fromRow) }.getOrNull()
        return SchemaSupport.detect(id, leaves).also {
            if (schema == id) {
                support = it
                spellingRules = FuzzyPinyin.from(leaves.orEmpty())
                fun setting(key: String) = leaves?.firstOrNull {
                    leaf -> leaf.path.trimStart('/') == "translator/$key"
                }?.value?.takeIf(String::isNotBlank)
                dictionaryId = setting("user_dict") ?: setting("dictionary").orEmpty()
            }
        }
    }

    override suspend fun refreshModel() = onEngine { Unit }

    private suspend fun syncModel() {
        val nextTicket = ModelPolicy.current
        val revision = TextModels.revision
        if (modelTicket == nextTicket && modelRevision == revision) return
        modelTicket = nextTicket
        modelRevision = revision
        val previous = order
        val frame = lastFrame
        val saved = conversions
        invalidateOrder()
        changeBinding(null)
        localComposition = false
        // Replay the captured menu only. Asking Rime for a new snapshot would consume a pending commit.
        lastFrame = frame
        if (previous != null) {
            conversions = saved
            order = frame?.withConversions(null, saved)
            val words = order?.words ?: frame?.candidates ?: emptyArray()
            hasCandidates = words.isNotEmpty()
            publish(words, frame, frame?.highlighted ?: -1)
        }
    }

    private fun invalidateOrder() {
        generation++
        inference?.cancel()
        inference = null
        order = null
        conversions = emptyList()
        lastFrame = null
        keyEvidence = null
        compositionCode = ""
    }

    override suspend fun setModelEditor(editor: ModelEditor?) = onEngine {
        if (this.editor !== editor) {
            this.editor?.cacheId?.let { id -> lifecycle.lifecycleScope.launch { TextModels.forget(id) } }
            val hadOrder = order != null
            changeBinding(null)
            this.editor = editor
            invalidateOrder()
            localComposition = false
            if (hadOrder && canInput()) refresh()
        }
    }

    private fun requestOrder(owner: ModelEditor, frame: RimeFrame?, calculate: suspend ((LocalOrder?) -> Unit) -> LocalOrder?) {
        val ticket = generation
        val touches = owner.touches.get()
        val revision = modelRevision
        val mode = modelTicket
        inference = lifecycle.lifecycleScope.launch {
            try {
                delay(12)
                // GPU pipeline creation and hardware verification run once on
                // cold open. Time only the editor read and actual inference.
                fun current() = owner.valid && owner.bound && touches == owner.touches.get() &&
                    revision == TextModels.revision && ModelPolicy.enabled(mode)
                if (!current() || !TextModels.ready() || !current()) return@launch
                ModelPolicy.ready(mode, owner)
                val started = System.nanoTime()
                // A completed request can legitimately have no prediction.
                var baseline: LocalOrder? = null
                var optionalStarted = 0L
                val attempt = try {
                    withTimeoutOrNull(450) {
                        Result.success(calculate {
                            baseline = it
                            optionalStarted = System.nanoTime()
                        })
                    }
                } catch (failure: Exception) {
                    ensureActive()
                    if (optionalStarted == 0L) throw failure
                    null
                }
                val expired = optionalStarted != 0L && System.nanoTime() - optionalStarted > 100_000_000L
                val elapsed = System.nanoTime() - started
                ensureActive()
                onEngine {
                    if (!current() || ticket != generation || editor !== owner || !canInput() || ascii) return@onEngine
                    val snapshot = TextModels.status.value
                    val event = if (frame == null) ModelEvent.Next else ModelEvent.Rank
                    val result = if (attempt == null || expired) baseline else attempt.getOrNull()
                    ModelLog.add(if (attempt == null) ModelEvent.Timeout else event,
                        snapshot.execution?.backend, snapshot.details,
                        if (attempt == null) event.name.uppercase() else if (result == null) "EMPTY" else "OK", elapsed)
                    if (result == null) return@onEngine
                    if (result.predictions && inputPanelCached.preedit.isNotEmpty()) return@onEngine
                    val merged = frame?.withConversions(result, conversions) ?: result
                    order = merged
                    hasCandidates = true
                    publish(merged.words, frame, if (result.predictions) -1 else 0)
                }
            } catch (_: Exception) {
                // Editor IPC, model failures and cancellation must never interrupt Rime.
            }
        }
    }

    // A dismissal queued behind another input must never reset that input or fall through to DEL.
    override suspend fun dismissPrediction(id: Long) = onEngine {
        if (generation == id && order?.predictions == true && inputPanelCached.preedit.isEmpty()) clearPanel()
    }

    override suspend fun predictAtCursor(editor: ModelEditor) = onEngine {
        val prefs = AppPrefs.getInstance().keyboard
        if (editor !== this.editor || !editor.valid || !editor.canRecall || !localRequested ||
            !prefs.lmContext.getValue() || !prefs.lmNext.getValue() || !prefs.lmCursor.getValue() ||
            !canInput() || ascii || bypass || paged || inputPanelCached.preedit.isNotEmpty()) return@onEngine
        if (order?.predictions == true) clearPanel()
        if (hasCandidates || localComposition) return@onEngine
        if (!editor.bound) refresh()
        if (!editor.bound || binding != schema || hasCandidates || inputPanelCached.preedit.isNotEmpty()) return@onEngine
        invalidateOrder()
        val dictionary = dictionaryId
        requestOrder(editor,null) { preserve -> KeyboardModel.predict(editor,null,dictionary,preserve) }
    }

    override suspend fun modelDelivered(editor: ModelEditor, text: String) = onEngine {
        if (binding != schema || !editor.bound || editor !== this.editor || !editor.valid || !canInput() || ascii || !localRequested ||
            supportFor(schema) == SchemaSupport.Native || !AppPrefs.getInstance().keyboard.lmNext.getValue() ||
            hasCandidates || inputPanelCached.preedit.isNotEmpty() ||
            !canPredictAfter(text)) return@onEngine
        invalidateOrder()
        val dictionary = dictionaryId
        requestOrder(editor, null) { preserve -> KeyboardModel.predict(editor, text, dictionary,preserve) }
    }
    private val verbose get() = AppPrefs.getInstance().internal.verboseLog.getValue()

    private suspend inline fun <T> onEngine(crossinline block: suspend () -> T): T =
        withContext(dispatcher) {
            sessionLock.withLock {
                syncModel()
                block()
            }
        }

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
            // The switch could have changed while the native startup was in flight.
            if (RimeNative.isEngineLoaded()) RimeNative.setLogRule(verbose)
            events.emit(RimeEvent.ReadyEvent())
        }
    }

    /** Called only with the regular engine stopped and a rollback copy of the user directory. */
    internal fun deployRestoredData(snapshots: List<File>) = runBlocking(dispatcher) {
        check(!RimeNative.isEngineLoaded())
        try {
            check(startEngine(true))
            check(RimeRepository.files.hasDeployedSchema(
                RimeNative.getEnabledSchemas().orEmpty().mapNotNull { it.firstOrNull() }))
            if (snapshots.isNotEmpty()) {
                check(RimeNative.closeDictionaries())
                snapshots.forEach { check(RimeNative.restoreUserDictionary(it.absolutePath)) }
                // The restored live databases supersede any pre-restore sync files.
                HistoryRefresh.invalidateSnapshot()
            }
        } finally {
            RimeNative.stop()
        }
    }

    fun stop() {
        if (!isReady) return
        lifecycleRegistry.postEvent(RimeLifecycle.Event.ON_STOP)
        runBlocking(dispatcher) {
            invalidateOrder()
            editor = null
            displayedHead = emptyArray()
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

    override suspend fun setLogRule(verbose: Boolean) {
        // Wait outside the engine lock if a deployment worker is logging.
        while (isReady && this.verbose == verbose) {
            if (onEngine {
                when {
                    !RimeNative.isEngineLoaded() || this.verbose != verbose -> true
                    RimeNative.isMaintenanceMode() -> false
                    else -> {
                        RimeNative.setLogRule(verbose)
                        true
                    }
                }
            }) return
            delay(100)
        }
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
                val visible = order?.takeIf { localRequested }
                val plain = !up && RimeKeys.modifiers(states, false) == 0
                val confirmFirst = plain && sym.sym == ' '.code && localComposition
                if (plain && states.virtual && visible != null && visible.items.firstOrNull()?.engineIndex != 0 && !paged) {
                    val index = visible.keyIndex(sym.sym, paged)
                    if (index >= 0) {
                        // A stale selection must not fall through to the unrelated native slot.
                        selectCandidate(index, paged)
                        return@onEngine
                    }
                }
                if (!up && visible?.predictions == true) {
                    val firstTap = if (plain && states.virtual && sym.sym in 'a'.code..'z'.code) sym.sym.toChar() else null
                    clearPanel(firstTap)
                }
                // In the normal typing path one JNI call processes the key and returns its output.
                val frame = RimeNative.processKey(sym.sym, RimeKeys.modifiers(states, up), paged)
                handled = frame?.handled == true
                // A hardware release can arrive after a commit has started next-word prediction.
                val releaseAfterCommit = up && !localComposition && inference != null &&
                    frame != null && frame.commit.isEmpty() && frame.preedit.isEmpty() && frame.candidates.isEmpty()
                if (!releaseAfterCommit) refresh(selected = confirmFirst && frame?.commit?.isNotEmpty() == true, frame = frame)
            }
            if (!handled && (!states.virtual || !up)) {
                val unicode = RimeKeys.unicode(sym)
                if (states.virtual && unicode > 0) finishBeforeLiteral()
                events.emit(RimeEvent.KeyEvent(
                    RimeEvent.KeyEvent.Data(sym, states, unicode, up, timestamp, editor, modelTicket)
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
        if (preedit.isEmpty()) {
            if (order?.predictions == true || inference != null) clearPanel()
            return
        }
        if (canInput()) {
            if (target == null && order?.canConfirmFirst == true && order?.items?.firstOrNull()?.engineIndex != 0 &&
                selectCandidate(0, paged) && inputPanelCached.preedit.isEmpty()) return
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
        text: String, selected: Boolean = false, target: LiteralTarget? = null, last: Boolean = false,
        owner: ModelEditor? = null, receipt: LearnFeedback? = null, conversion: Boolean = false
    ) {
        events.emit(RimeEvent.CommitStringEvent(RimeEvent.CommitStringEvent.Data(
            text, -1, selected, target, last, owner, receipt, conversion = conversion)))
    }

    private suspend fun refresh(
        selected: Boolean = false, frame: RimeFrame? = RimeNative.snapshot(paged), target: LiteralTarget? = null,
        selectionIndex: Int = 0, expected: String? = displayedHead.firstOrNull()?.text
    ) {
        if (frame == null) {
            clearPanel()
            return
        }
        if (schema != frame.schemaId) updateMode(frame)
        changeBinding(route(frame))
        val owner = editor?.takeIf { it.valid && it.bound && binding == frame.schemaId }
        val previous = lastFrame
        if (previous != null && frame.commit.isEmpty() && !selected && frame.schemaId == previous.schemaId &&
            frame.ascii == previous.ascii && frame.cursorBytes == previous.cursorBytes &&
            frame.preedit == previous.preedit && frame.highlighted == previous.highlighted &&
            frame.hasPrevious == previous.hasPrevious && frame.hasNext == previous.hasNext &&
            frame.wholeCandidate == previous.wholeCandidate &&
            frame.candidates.contentEquals(previous.candidates)) return
        val converted = frame.commit.isNotEmpty() && displayedHead.any {
            it.isLuaConversion && it.text == frame.commit
        }
        val receipt = if (selected && !converted && frame.commit.isNotEmpty() && target == null &&
            expected == frame.commit) feedback(selectionIndex) else null
        invalidateOrder()
        if (frame.preedit.isEmpty() || frame.commit.isNotEmpty() || selected || paged ||
            frame.hasPrevious || frame.highlighted > 0) ownerTraceReset()
        if (frame.commit.isNotEmpty()) {
            commit(frame.commit, selected, target, owner = owner?.takeIf { localComposition && target == null },
                receipt = receipt, conversion = converted)
        }
        if (frame.preedit.isEmpty()) localComposition = false
        else if (inputPanelCached.preedit.isEmpty()) localComposition = owner != null && localRequested
        updateMode(frame)
        val preedit = if (frame.preedit.isEmpty()) FormattedText.Empty else
            FormattedText.fromByteCursor(arrayOf(frame.preedit), intArrayOf(0), frame.cursorBytes)
        updatePanel(preedit)
        if (frame.candidates.isNotEmpty() || hasCandidates) {
            hasCandidates = frame.candidates.isNotEmpty()
            if (frame.conversionSource() != null && editor?.valid == true && !bypass) {
                lastFrame = frame
                conversions = convert(frame)
                order = frame.withConversions(null, conversions)
            }
            publish(order?.words ?: frame.candidates, frame, frame.highlighted)
        }
        if (!localComposition || owner == null || frame.preedit.isEmpty() || frame.hasPrevious ||
            frame.highlighted > 0 || paged) return
        val raw = RimeNative.rawInput()?.takeIf { it.length in 2..128 } ?: return
        lastFrame = frame
        compositionCode = raw
        val generate = supportFor(schema) == SchemaSupport.FullPinyin &&
            (raw.all { it in 'a'..'z' } || KnowledgeLexicon.mixed(raw)) &&
            frame.preedit.all { KnowledgeLexicon.literal(it) || it == ' ' || it == '\'' } &&
            !RimeNative.getOption("traditionalization") && frame.cursorBytes == frame.preedit.length
        val dictionary = dictionaryId
        val adapter = schema.takeIf { SpellingAdapter.supported(it) && frame.cursorBytes == frame.preedit.encodeToByteArray().size }
        val complete = schema.takeIf { frame.cursorBytes == frame.preedit.encodeToByteArray().size }.orEmpty()
        val evidence = if (generate && raw.all { it in 'a'..'z' }) {
            val calibration = if (owner.keyTrace.hasTaps()) KeyLearning.current(modelTicket) else null
            owner.keyTrace.evidence(raw, activeSpelling, calibration, frame.preedit)
        } else {
            ownerTraceReset()
            null
        }
        keyEvidence = evidence
        requestOrder(owner, frame) { preserve ->
            KeyboardModel.rank(owner, raw, frame.candidates, generate, dictionary, adapter,
                schema = complete, keyEvidence = evidence, wholeCandidate = frame.wholeCandidate, preserve = preserve)
        }
    }

    private fun convert(frame: RimeFrame) = frame.conversionResults(
        AppPrefs.getInstance().keyboard.automaticConversions.getValue(),
        raw = { RimeNative.rawInput() },
        fullPinyin = { supportFor(schema) == SchemaSupport.FullPinyin }
    ) { text, pinyin -> SmartConversion.results(text, pinyin = pinyin) }

    override suspend fun refreshConversions() = onEngine {
        val frame = lastFrame ?: return@onEngine
        if (editor?.valid != true || !canInput() || frame.conversionSource() == null) return@onEngine
        val ranked = order?.takeIf { it.usesModel }?.let { menu ->
            LocalOrder(menu.items.filterNot { it.conversion }, menu.originals)
        }
        conversions = convert(frame)
        order = frame.withConversions(ranked, conversions)
        publish(order?.words ?: frame.candidates, frame, frame.highlighted)
    }

    private suspend fun publish(words: Array<CandidateWord>, frame: RimeFrame?, highlighted: Int) {
        displayedHead = words
        val predictionId = generation.takeIf { order?.predictions == true && words.isNotEmpty() }
        if (paged) {
            events.emit(RimeEvent.PagedCandidateEvent(RimeEvent.PagedCandidateEvent.Data(
                words, highlighted, RimeEvent.PagedCandidateEvent.LayoutHint.NotSet,
                frame?.hasPrevious == true, frame?.hasNext == true
            ), predictionId))
        } else {
            events.emit(RimeEvent.CandidateListEvent(RimeEvent.CandidateListEvent.Data(
                if (frame?.hasNext == true) -1 else words.size, words
            ), predictionId))
        }
    }

    private suspend fun updatePanel(preedit: FormattedText) {
        if (inputPanelCached.preedit == preedit) return
        inputPanelCached = RimeEvent.InputPanelEvent.Data(preedit)
        events.emit(RimeEvent.InputPanelEvent(inputPanelCached))
    }

    private suspend fun clearPanel(firstTap: Char? = null) {
        editor?.keyTrace?.clear(firstTap)
        displayedHead = emptyArray()
        invalidateOrder()
        localComposition = false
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
        changeBinding(null)
        activeSchemaCached = null
        support = null
        spellingRules = FuzzyPinyin.None
        activeSpelling = FuzzyPinyin.None
        dictionaryId = ""
        menu.clear()
        statusAreaActionsCached = emptyArray()
    }

    private suspend fun prepareMaintenance() {
        restoreMode = true
        clearMenu()
        clearPanel()
    }

    private suspend fun updateMode(frame: RimeFrame) {
        if (schema != frame.schemaId) clearMenu()
        if (frame.schemaId.isNotBlank() && activeSchemaCached?.schemaName != frame.schemaName) {
            activeSchemaCached = chinese.copy(schemaName = frame.schemaName, schemaId = frame.schemaId)
        }
        ascii = frame.ascii
        updateEntry(if (ascii) english else activeSchemaCached ?: chinese)
    }

    private suspend fun updateEntry(entry: InputMethodEntry) {
        if (inputMethodEntryCached == entry) return
        inputMethodEntryCached = entry
        events.emit(RimeEvent.IMChangeEvent(entry))
    }

    override suspend fun select(idx: Int, expected: String?) = onEngine { selectCandidate(idx, paged, expected) }
    override suspend fun selectOnCurrentPage(idx: Int, expected: String?) = onEngine { selectCandidate(idx, true, expected) }

    private fun displayed(index: Int): String? {
        displayedHead.getOrNull(index)?.let { return it.text }
        if (paged || index < 0 || order?.predictions == true) return null
        return RimeNative.candidates(order?.engineIndex(index) ?: index, 1)?.firstOrNull()?.text
    }

    private suspend fun selectCandidate(index: Int, currentPage: Boolean, expected: String? = null): Boolean {
        if (index < 0 || !canInput() || !hasCandidates) return false
        if (expected != null && displayed(index) != expected) return false
        val shown = order
        if (shown != null && (editor?.valid != true || shown.usesModel && (binding != schema || !localRequested))) return false
        if (shown != null && expected == null && !shown.canConfirmImplicitly(index)) return false
        val actual = if (shown == null) index else shown.engineIndex(index)
        if (actual == null) {
            val item = shown?.items?.getOrNull(index) ?: return false
            val owner = editor ?: return false
            if (item.conversion && !AppPrefs.getInstance().keyboard.automaticConversions.getValue()) return false
            val receipt = if (item.conversion) null else feedback(index)
            clearComposition()
            commit(item.word.text, selected = true, owner = owner, receipt = receipt, conversion = item.conversion)
            return true
        }
        val chosen = expected ?: displayed(index)
        val selected = RimeNative.selectCandidate(actual, currentPage)
        refresh(selected, selectionIndex = index, expected = chosen)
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

    override suspend fun searchWords(input: String, schemaId: String) = onEngine {
        if (!canInput() || schemaId.isBlank() || input.isBlank() || input.length > 48) return@onEngine emptyList()
        if (schemaId != schema && installedInputs().none { it.schemaId == schemaId }) return@onEngine emptyList()
        // This lookup uses a separate incognito session, never the editor's composition.
        RimeNative.searchWords(schemaId, input).orEmpty().map { it.text }.filter(String::isNotBlank)
    }

    override suspend fun conversionInput() = onEngine {
        if (!canInput()) return@onEngine null
        val text = if (inputPanelCached.preedit.isEmpty()) ""
            else lastFrame?.conversionSource() ?: return@onEngine null
        ConversionInput(generation, text)
    }

    override suspend fun consumeConversion(input: ConversionInput) = onEngine {
        if (!canInput() || input.revision != generation) return@onEngine false
        if (input.text.isNotEmpty() && lastFrame?.conversionSource() != input.text) return@onEngine false
        clearComposition()
        true
    }

    override suspend fun chineseVariants(input: String) = onEngine {
        if (!canInput() || input.length !in 1..192 ||
            input.codePoints().noneMatch { Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN })
            return@onEngine emptyList()
        val data = DataManager.dataDir.resolve("usr/share/opencc").absolutePath
        listOfNotNull(SmartConversion.convertChinese(data, input, false),
            SmartConversion.convertChinese(data, input, true)).filter { it != input }.distinct()
    }

    override suspend fun radicalCandidates(input: String) = onEngine {
        if (!canInput() || input.length !in 2..48 || input.any { it !in 'a'..'z' }) return@onEngine emptyList()
        // The radical schema is an auxiliary dependency, never a user-selectable keyboard.
        if (!RimeRepository.rimeDir.resolve("build/radical_pinyin.schema.yaml").isFile) return@onEngine emptyList()
        RimeNative.searchWords("radical_pinyin", input).orEmpty().map { it.text }
            .filter { it.codePointCount(0, it.length) == 1 }.distinct()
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
            if (direct) changeBinding(null)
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
        if (!canInput()) return@onEngine emptyArray<CandidateWord>()
        fun fetch(start: Int, count: Int) = RimeNative.candidates(start, count) ?: emptyArray()
        order?.page(offset, limit, ::fetch) ?: fetch(offset, limit)
    }

    private fun isConversion(idx: Int) = order?.items?.getOrNull(idx)?.conversion == true ||
        displayedHead.getOrNull(idx)?.isLuaConversion == true

    override suspend fun getCandidateActions(idx: Int) = onEngine {
        if (isConversion(idx)) return@onEngine emptyArray<CandidateAction>()
        if (order != null && order?.engineIndex(idx) == null && !ModelPolicy.learning(modelTicket))
            return@onEngine emptyArray<CandidateAction>()
        if (idx >= 0 && hasCandidates && canInput()) arrayOf(CandidateAction(
            0, context.getString(R.string.rime_forget_candidate), false, "", false, false
        )) else emptyArray()
    }

    override suspend fun triggerCandidateAction(idx: Int, actionIdx: Int, expected: String?) = onEngine {
        if (canInput() && hasCandidates && idx >= 0 && actionIdx == 0 && !isConversion(idx)) {
            val word = displayed(idx) ?: return@onEngine
            if (expected != null && word != expected) return@onEngine
            val index = if (order == null) idx else order?.engineIndex(idx)
            if (index != null) RimeNative.deleteCandidate(index, paged)
            if (editor?.valid == true && ModelPolicy.learning(modelTicket) && (localComposition || order?.usesModel == true)) {
                val ticket = modelTicket
                lifecycle.lifecycleScope.launch(Dispatchers.IO) { runCatching { LocalLearning.forget(word, ticket) } }
            }
            invalidateOrder()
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

    override suspend fun rimeRestoreDictionaries(snapshots: List<File>, mergeLearning: ((String) -> Unit)?) = onEngine {
        check(!RimeNative.isMaintenanceMode())
        prepareMaintenance()
        check(RimeNative.closeDictionaries())
        // The entire merge runs as one engine job so input cannot reopen the databases in between.
        UserDictionaryTransaction.merge(RimeRepository.rimeDir, RimeBackups.workspace, snapshots, mergeLearning) {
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

    override suspend fun rimeClearNativeLog(resetOutcome: Boolean) = onEngine {
        if (!resetOutcome) check(!RimeNative.isMaintenanceMode())
        RimeNative.clearNativeLog(resetOutcome)
    }

    override suspend fun rimeDeploymentOutcome(): Int =
        onEngine { RimeNative.getDeploymentOutcome() }

    override suspend fun <T> rimeWithIdleSession(action: suspend () -> T): T = withContext(dispatcher) {
        sessionLock.whenIdle({
            !workspaceBusy && !PersonalTraining.typing && editor?.valid != true &&
                !hasCandidates && inputPanelCached.preedit.isEmpty() && !RimeNative.isMaintenanceMode()
        }, action)
    }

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
