/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.core

import ing.fuyaoskyrocket.keyboard.profiles.decoderMethod
import ing.fuyaoskyrocket.keyboard.profiles.learningDictionary
import ing.fuyaoskyrocket.keyboard.profiles.supportsMandarinModel
import ing.fuyaoskyrocket.keyboard.profiles.traditionalOutput
import ing.fuyaoskyrocket.keyboard.rime.schemaSwitches
import ing.fuyaoskyrocket.keyboard.nativeime.NativeLexicons
import ing.fuyaoskyrocket.keyboard.nativeime.NativeWord
import ing.fuyaoskyrocket.keyboard.profiles.KeyboardProfile
import ing.fuyaoskyrocket.keyboard.profiles.Profiles

import android.content.Context
import android.widget.Toast
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import ing.fuyaoskyrocket.keyboard.lm.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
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

/** Android may bind a TYPE_NULL editor for our settings window without ever showing the IME.
 * Only a training snapshot may use that otherwise idle session. Other apps and writes stay strict. */
internal fun canReserveIdleSession(
    training: Boolean, sameApp: Boolean, validEditor: Boolean,
    typing: Boolean, composing: Boolean, busy: Boolean
) = !busy && !typing && !composing && (!validEditor || training && sameApp)

/** Accept a switch only from the requested idle session, with no stale or implicit output. */
internal fun RimeFrame?.confirmsActivation(id: String): Boolean =
    this != null && schemaId == id && id.isNotBlank() && !ascii && commit.isEmpty() && preedit.isEmpty()

/** One serial input queue. Native compositions never call the schema interpreter. */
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
    private val composition = NativeComposition()
    private var profile: KeyboardProfile? = null
    private val native get() = profile?.native == true
    private var clientName = ""
    private val swallowed = mutableSetOf<Int>()

    private fun KeyboardProfile.entry() = InputMethodEntry(
        "rime", if (native) context.getString(R.string.profiles_native) else "Rime", name,
        if (native) "native:$method" else schemaId, id, language, method, layout
    )

    private fun syncSchemas() {
        if (RimeNative.isEngineLoaded() && !RimeNative.isMaintenanceMode()) {
            Profiles.sync(installedInputs(), RimeNative.getPreviousSchema())
        }
    }

    /** A rejected target cannot alter the profile, the per-app preference or an in-flight composition. */
    private suspend fun activateProfile(next: KeyboardProfile, remember: Boolean): Boolean {
        if (workspaceBusy || !next.enabled || !Profiles.available(next) || remember && bypass) return false
        if (!composition.empty || inputPanelCached.preedit.isNotEmpty()) return false
        if (canInput() && !RimeNative.rawInput().isNullOrEmpty()) return false
        val different = next.id != profile?.id
        var receipt: RimeFrame? = null
        if (next.native) {
            if (next.traditionalOutput) DataManager.sync()
            if (remember && !rememberProfile(next)) return false
        } else {
            if (!initialize() || RimeNative.isMaintenanceMode()) return false
            if (installedInputs().none { it.schemaId == next.schemaId }) return false
            val switch = next.schemaId != schema
            val previous = if (!native && schema.isNotBlank()) schema else RimeNative.getPreviousSchema()
            val wasAscii = RimeNative.getOption("ascii_mode")
            if (switch && !RimeNative.switchSchema(next.schemaId)) return false
            RimeNative.setClient(clientName)
            if (remember) {
                var accepted = false
                try {
                    RimeNative.setOption("ascii_mode", false)
                    // snapshot() consumes commits. Render this same frame after verification.
                    receipt = RimeNative.snapshot(paged)
                    accepted = receipt.confirmsActivation(next.schemaId) && rememberProfile(next)
                    if (!accepted) return false
                } finally {
                    if (!accepted) restoreSession(previous, wasAscii, switch)
                }
            }
        }

        // The native engine has accepted the selection. Finish publishing it even if the
        // initiating settings page closes while a slow UI collector suspends an event.
        withContext(NonCancellable) {
            profile = next
            if (different || remember) ascii = false
            clearMenu()
            clearPanel()
            ModelPolicy.invalidate()
            modelTicket = ModelPolicy.current
            if (next.native) {
                activeSchemaCached = next.entry()
                dictionaryId = next.learningDictionary
                LocalLearning.prepare()
                activeSpelling = FuzzyPinyin.fromDirections(next.fuzzy)
                if (next.method == "pinyin" && next.supportsMandarinModel) lifecycle.lifecycleScope.launch { TextModels.loadKnowledge() }
                updateEntry(if (ascii || bypass) english else next.entry())
                if (!bypass) refreshNative()
            } else {
                restoreMode = false
                if (receipt != null) refresh(frame = receipt)
                else if (canInput()) refresh()
            }
        }
        return true
    }

    /** Reject stale copies after concurrent configuration edits, including another copy of the same schema. */
    private fun rememberProfile(next: KeyboardProfile) = synchronized(Profiles) {
        next in Profiles.enabled() && Profiles.activate(next.id)
    }

    private fun restoreSession(previous: String?, wasAscii: Boolean, switched: Boolean) {
        val restored = !switched || !previous.isNullOrBlank() && RimeNative.switchSchema(previous)
        if (restored) {
            RimeNative.setOption("ascii_mode", wasAscii)
            if (RimeNative.getOption("ascii_mode") == wasAscii) return
        }
        // Do not deliver keys to a rejected schema. The next synchronization reopens the old profile.
        RimeNative.stop()
        openedRime = false
        if (!native) clearMenu()
    }

    private suspend fun syncProfile() {
        if (workspaceBusy || inputPanelCached.preedit.isNotEmpty()) return
        val next = Profiles.current() ?: return
        if (next != profile || activeSchemaCached == null && !bypass)
            activateProfile(next, false)
    }

    private suspend fun refreshNative(redecode: Boolean = true) {
        val active = profile?.takeIf { it.native } ?: return
        invalidateOrder()
        val owner = editor?.takeIf { it.valid && !bypass && !ascii && active == Profiles.current() }
        changeBinding(schema.takeIf { owner != null && (localRequested || ModelPolicy.learning()) })
        if (composition.empty || ascii || bypass) {
            clearPanel()
            return
        }
        val raw = composition.raw
        val decoder = active.decoderMethod(raw)
        if (redecode) {
            if (decoder == "pinyin" && composition.whole && owner?.keyTrace?.hasTaps() == true) {
                keyEvidence = owner.keyTrace.evidence(raw, activeSpelling, KeyLearning.current(modelTicket))
            }
            composition.replace(NativeCandidates.lookup(active, raw, composition.whole && owner?.canRecall == true, keyEvidence),
                pinyin = decoder == "pinyin")
        }
        compositionCode = composition.code
        val start = if (paged) composition.page * NativeComposition.PAGE else 0
        val window = if (paged) composition.words.drop(start).take(NativeComposition.PAGE) else composition.words
        val base = window.mapIndexed { i, item ->
            CandidateWord(if (paged) "${i + 1} " else "", item.text, when {
                item.correction -> "↺"
                item.consumed < raw.length -> item.reading.ifBlank { raw.take(item.consumed) }
                else -> ""
            })
        }.toTypedArray()
        val text = composition.preedit
        val cursor = composition.displayCaret
        val whole = composition.whole && window.firstOrNull()?.let { it.consumed == raw.length && !it.correction } == true
        val frame = RimeFrame("", text, text.take(cursor).encodeToByteArray().size, schema, active.name,
            false, 0, start > 0, start + window.size < composition.words.size, base, true, whole)
        lastFrame = frame
        localComposition = owner?.bound == true
        updatePanel(FormattedText(arrayOf(text), intArrayOf(0), cursor))
        conversions = if (!paged && active.conversions && owner != null && active.supportsMandarinModel)
            frame.conversionResults(true, { raw }, { decoder == "pinyin" }, decoder == "t9") { value, phonetic ->
                SmartConversion.results(value, pinyin = phonetic)
            } else emptyList()
        order = frame.withConversions(null, conversions)
        hasCandidates = base.isNotEmpty()
        publish(order?.words ?: base, frame, if (hasCandidates) 0 else -1)
        if (paged || !whole || !localRequested || owner?.bound != true || !active.rank || raw.length < 2) return
        // An explicit preference wins even when the model strongly prefers another reading.
        if (active.fuzzyPriority != "smart" && window.any { it.fuzzy }) return
        val head = base.take(16).toTypedArray()
        val dictionary = dictionaryId
        requestOrder(owner, frame) { preserve ->
            rankProfile(active, owner, raw, head, true, dictionary, preserve)
        }
    }

    private suspend fun chooseNative(index: Int, implicit: Boolean): Boolean {
        if (!hasCandidates || index < 0) return false
        val shown = order?.items?.getOrNull(index)
        if (implicit && order?.canConfirmImplicitly(index) == false) return false
        val original = order?.engineIndex(index) ?: index
        val auxiliary = shown != null && shown.engineIndex == null
        val item = if (auxiliary) {
            if (!composition.whole) return false
            NativeWord(shown.word.text, composition.raw.length, shown.correction)
        } else composition.words.getOrNull(original + if (paged) composition.page * NativeComposition.PAGE else 0)
            ?: return false
        if (implicit && item.correction) return false
        val converted = shown?.conversion == true
        val chosen = composition.choose(item)
        if (chosen == null) {
            refreshNative()
        } else {
            val receipt = if (converted) null else feedback(index)?.let { event ->
                if (!item.correction) event else {
                    val edit = NativeCandidates.correctionEdit(composition.raw, item)
                    event.copy(correction = edit?.pattern ?: "spelling", offeredCorrection = true)
                        .also { it.keyUpdate = edit?.let { hit -> keyEvidence?.update(hit) } }
                }
            }
            receipt?.reading = composition.reading(item)
            receipt?.assembled = composition.prefix.isNotEmpty()
            receipt?.inDictionary = composition.prefix.isEmpty() && item.inDictionary
            commit(chosen, selected = true, owner = editor, receipt = receipt, conversion = converted)
            composition.clear()
            clearPanel()
        }
        return true
    }

    private suspend fun finishNative(target: LiteralTarget? = null, literal: Boolean = false) {
        if (composition.empty) return
        if (!literal && target == null && composition.words.firstOrNull()?.let {
                it.consumed == composition.raw.length && !it.correction
            } == true && chooseNative(0, true)) return
        val text = composition.literal
        // Enter can confirm a literal word in the English profile. Do not store unfinished
        // phonetic codes, a programmatic commit or a temporary direct-English keystroke.
        val receipt = if (literal && target == null && profile?.method == "english" && composition.whole) {
            feedback(0)?.also { event ->
                event.inDictionary = composition.words.any { it.inDictionary && it.text == text }
            }
        } else null
        composition.clear()
        clearPanel()
        commit(text, target = target, owner = editor, receipt = receipt)
    }

    private suspend fun nativeKey(sym: KeySym, states: KeyStates): Boolean {
        val active = profile ?: return false
        if (states.ctrl || states.alt || states.meta || states.has(KeyState.Super)) return false
        if (order?.predictions == true) {
            clearPanel()
            if (sym.sym == KeySymMapping.KeySym_BackSpace) return true
        }
        val unicode = RimeKeys.unicode(sym)
        val letter = unicode.takeIf { it in 1..127 }?.toChar()
        val decoder = active.decoderMethod(composition.raw.ifEmpty { letter?.toString().orEmpty() })
        val mixed = decoder == "pinyin" && active.mixed && letter != null &&
            (letter in 'A'..'Z' || !paged && letter.isDigit() && composition.raw.any(Char::isLetter) ||
                letter in ".+#-_" && composition.raw.any { it.isDigit() || it.isUpperCase() })
        if (letter != null && (mixed || NativeComposition.accepts(decoder, letter, !composition.empty))) {
            if (!composition.insert(letter)) return true
        } else if (sym.sym == KeySymMapping.KeySym_BackSpace) {
            if (!composition.backspace()) return false
        } else if (!composition.empty) {
            when (sym.sym) {
                KeySymMapping.KeySym_Return -> { finishNative(literal = true); return true }
                KeySymMapping.KeySym_Escape -> { clearComposition(); return true }
                KeySymMapping.KeySym_Delete -> composition.delete()
                KeySymMapping.KeySym_Left -> composition.step(-1)
                KeySymMapping.KeySym_Right -> composition.step(1)
                KeySymMapping.KeySym_Home -> composition.move(0)
                KeySymMapping.KeySym_End -> composition.move(composition.preedit.length)
                KeySymMapping.KeySym_Page_Up, KeySymMapping.KeySym_Page_Down -> {
                    if (paged) {
                        composition.turn(if (sym.sym == KeySymMapping.KeySym_Page_Up) -1 else 1)
                        refreshNative(false)
                    }
                    return true
                }
                ' '.code -> {
                    if (!chooseNative(0, true)) finishNative(literal = true)
                    if (active.method == "english") commit(" ", owner = editor)
                    return true
                }
                else -> {
                    if (paged && letter != null && letter in '1'..'9' && chooseNative(letter - '1', false)) return true
                    finishNative()
                    return nativePunctuation(active, letter)
                }
            }
        } else return nativePunctuation(active, letter)
        refreshNative()
        return true
    }

    private suspend fun nativePunctuation(active: KeyboardProfile, key: Char?): Boolean {
        if (!active.localizedPunctuation || active.method == "english" || key == null) return false
        val symbol = when (key) {
            ',' -> if (active.method == "romaji") "、" else "，"
            '.' -> "。"
            '?' -> "？"
            '!' -> "！"
            ';' -> "；"
            ':' -> "："
            '(' -> "（"
            ')' -> "）"
            else -> return false
        }
        commit(symbol, owner = editor)
        return true
    }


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
    private val localRequested get() = profile == Profiles.current() && ModelPolicy.enabled(modelTicket)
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
        if (profile?.supportsMandarinModel != true || profile?.schemaId != id ||
            !LanguageBinding.eligible(id, frame.schemaName, mapOf(id to "Simplified")) ||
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
    private var customSelection = false
    private var spellingRules = FuzzyPinyin.None
    private var activeSpelling = FuzzyPinyin.None
    private var keyEvidence: KeyEvidence? = null
    private fun ownerTraceReset() { editor?.keyTrace?.clear() }
    private var dictionaryId = ""
    private var compositionCode = ""

    private fun feedback(index: Int): LearnFeedback? {
        if (profile != Profiles.current() || binding == null || !ModelPolicy.learning(modelTicket) || editor?.valid != true || editor?.personalized != true || index < 0) return null
        val offered = order?.items?.take(4)?.firstOrNull { it.correction }
        val chosen = order?.items?.getOrNull(index)
        val codeSchema = profile?.takeIf { it.native }?.let { "native:${it.decoderMethod(compositionCode)}" } ?: schema
        return LearnFeedback(codeSchema, dictionaryId, compositionCode, index + 1,
            displayedHead.firstOrNull()?.takeIf {
                index > 0 && !isConversion(0) && (!native || order?.predictions == true ||
                    composition.whole && it.comment.isEmpty())
            }?.text.orEmpty(), chosen?.pattern,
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
                customSelection = leaves.orEmpty().any { leaf ->
                    leaf.path.trimStart('/').startsWith("key_binder/") && leaf.path.endsWith("/accept") &&
                        (leaf.value == " " || leaf.value.equals("space", ignoreCase = true))
                }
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
        if (native && !composition.empty) {
            refreshNative()
            return
        }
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
            else if (native && !bypass) refreshNative()
        }
    }

    private fun requestOrder(owner: ModelEditor, frame: RimeFrame?, calculate: suspend ((LocalOrder?) -> Unit) -> LocalOrder?) {
        val ticket = generation
        val touches = owner.touches.get()
        val revision = modelRevision
        val mode = modelTicket
        val selectedProfile = profile
        inference = lifecycle.lifecycleScope.launch {
            try {
                delay(12)
                // GPU pipeline creation and hardware verification run once on
                // cold open. Time only the editor read and actual inference.
                fun current() = owner.valid && owner.bound && touches == owner.touches.get() &&
                    revision == TextModels.revision && ModelPolicy.enabled(mode) && Profiles.current() == selectedProfile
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
                    if (!current() || ticket != generation || editor !== owner || (!native && !canInput()) || bypass || ascii) return@onEngine
                    val snapshot = TextModels.status.value
                    val event = if (frame == null) ModelEvent.Next else ModelEvent.Rank
                    val result = if (attempt == null || expired) baseline else attempt.getOrNull()
                    ModelLog.add(if (attempt == null) ModelEvent.Timeout else event,
                        snapshot.execution?.backend, snapshot.details,
                        if (attempt == null) event.name.uppercase() else if (result == null) "EMPTY" else "OK", elapsed)
                    if (result == null) return@onEngine
                    if (result.predictions && inputPanelCached.preedit.isNotEmpty()) return@onEngine
                    val expanded = if (native && frame != null && result.originals < frame.candidates.size) {
                        LocalOrder(result.items + (result.originals until frame.candidates.size).map { index ->
                            LocalWord(frame.candidates[index], index)
                        }, frame.candidates.size)
                    } else result
                    val merged = frame?.withConversions(expanded, conversions) ?: expanded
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
            !native || profile?.predict != true || !prefs.lmContext.getValue() || !prefs.lmCursor.getValue() ||
            ascii || bypass || paged || inputPanelCached.preedit.isNotEmpty()) return@onEngine
        if (order?.predictions == true) clearPanel()
        if (hasCandidates || localComposition) return@onEngine
        if (!editor.bound) refreshNative()
        if (!editor.bound || binding != schema || hasCandidates || inputPanelCached.preedit.isNotEmpty()) return@onEngine
        invalidateOrder()
        val dictionary = dictionaryId
        requestOrder(editor,null) { preserve -> KeyboardModel.predict(editor,null,dictionary,preserve) }
    }

    override suspend fun modelDelivered(editor: ModelEditor, text: String) = onEngine {
        if (binding != schema || !editor.bound || editor !== this.editor || !editor.valid || (!native && !canInput()) || ascii || bypass || !localRequested ||
            (!native && supportFor(schema) == SchemaSupport.Native) || profile?.predict != true ||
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
    private var openedRime = false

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
        openedRime = true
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
        openedRime = true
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
            val initial = Profiles.current()
            if (initial?.native != true && initialize()) syncSchemas()
            Profiles.current()?.let { activateProfile(it, false) }
            // A failed startup still allows direct input and retry from settings.
            lifecycleRegistry.postEvent(RimeLifecycle.Event.ON_READY)
            // The switch could have changed while the native startup was in flight.
            if (!native && RimeNative.isEngineLoaded()) RimeNative.setLogRule(verbose)
            lifecycle.lifecycleScope.launch {
                Profiles.revision.collect { onEngine { syncProfile() } }
            }
            lifecycle.lifecycleScope.launch {
                // Recompute an open native composition after a cold load, replacement or clear.
                combine(TextModels.knowledgeStatus, NativeLexicons.revision,
                    ModelPolicy.restoration) { _, _, _ -> Unit }.collect {
                    onEngine {
                        if (native && !composition.empty) refreshNative()
                    }
                }
            }
            lifecycle.lifecycleScope.launch {
                LocalLearning.vocabularyRevision.collect {
                    onEngine {
                        if (native) {
                            editor?.forgetRecent()
                            if (!composition.empty) refreshNative()
                            else if (order?.predictions == true) clearPanel()
                        }
                    }
                }
            }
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
            if (openedRime) RimeNative.stop()
            openedRime = false
            composition.clear()
            profile = null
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
                    !openedRime || !RimeNative.isEngineLoaded() || this.verbose != verbose -> true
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
        if (!native && openedRime && !workspaceBusy && !RimeRepository.busy.value && RimeNative.isEngineLoaded() &&
            !RimeNative.isMaintenanceMode()) {
            prepareMaintenance()
            RimeNative.sync()
        }
    }

    override suspend fun reloadConfig() {
        RimeRepository.deploy(full = false)
    }

    private fun canInput(): Boolean = !native && openedRime && !workspaceBusy && !bypass &&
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
            if (up && swallowed.remove(sym.sym)) return@onEngine
            syncProfile()
            if (native && !bypass && !workspaceBusy && !ascii && !up) {
                if (nativeKey(sym, states)) {
                    if (!states.virtual) swallowed.add(sym.sym)
                    return@onEngine
                }
            } else if (!bypass && !workspaceBusy && !native && canInput()) {
                if (restoreMode && canInput()) restoreAsciiMode()
                val visible = order?.takeIf { localRequested && profile == Profiles.current() }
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
        if (native && !composition.empty) return finishNative(target)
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
            HistoryRefresh.changed()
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
            lastFrame = frame
            publish(order?.words ?: frame.candidates, frame, frame.highlighted)
        }
        if (!localComposition || owner == null || frame.preedit.isEmpty() || frame.hasPrevious ||
            frame.highlighted > 0 || paged) return
        val raw = RimeNative.rawInput()?.takeIf { it.length in 2..128 } ?: return
        lastFrame = frame
        compositionCode = raw
        val active = profile?.takeIf { it.rank && !it.native && !customSelection } ?: return
        val dictionary = dictionaryId
        requestOrder(owner, frame) { preserve ->
            rankProfile(active, owner, raw, frame.candidates, frame.wholeCandidate, dictionary, preserve)
        }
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
        composition.clear()
        if (canInput()) RimeNative.clearComposition()
        clearPanel()
    }

    private fun clearMenu() {
        changeBinding(null)
        activeSchemaCached = null
        support = null
        customSelection = false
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
        if (frame.schemaId.isNotBlank() && activeSchemaCached?.schemaId != frame.schemaId) {
            if (profile?.schemaId != frame.schemaId) {
                Profiles.enabled().firstOrNull { it.schemaId == frame.schemaId }?.let {
                    Profiles.activate(it.id)
                    profile = it
                }
            }
            activeSchemaCached = profile?.takeIf { it.schemaId == frame.schemaId }?.entry()
                ?: chinese.copy(schemaName = frame.schemaName, schemaId = frame.schemaId)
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
        if (native || paged || index < 0 || order?.predictions == true) return null
        return RimeNative.candidates(order?.engineIndex(index) ?: index, 1)?.firstOrNull()?.text
    }

    private suspend fun selectCandidate(index: Int, currentPage: Boolean, expected: String? = null): Boolean {
        if (index < 0 || bypass || workspaceBusy || (!native && !canInput()) || !hasCandidates) return false
        if (expected != null && displayed(index) != expected) return false
        if (native && order?.predictions != true) {
            if (editor?.valid == false) return false
            return chooseNative(index, expected == null)
        }
        val shown = order
        if (shown != null && (editor?.valid != true || shown.usesModel && (binding != schema || !localRequested))) return false
        if (shown != null && expected == null && !shown.canConfirmImplicitly(index)) return false
        val actual = if (shown == null) index else shown.engineIndex(index)
        if (actual == null) {
            val item = shown?.items?.getOrNull(index) ?: return false
            val owner = editor ?: return false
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
        if (native && !composition.empty) {
            composition.move(position)
            refreshNative()
            return@onEngine
        }
        if (canInput()) {
            val raw = RimeNative.rawInput() ?: return@onEngine
            if (raw.isEmpty()) return@onEngine
            RimeNative.setCaret(rawCaretBytes(inputPanelCached.preedit.toString(), raw, position))
            refresh()
        }
    }

    override suspend fun searchWords(input: String, schemaId: String) = onEngine {
        if (schemaId.startsWith("native:") && !bypass && input.length in 1..48) {
            val method = if (schemaId == "native:pinyin" && input.all { it in '2'..'9' }) "t9"
                else schemaId.removePrefix("native:")
            return@onEngine NativeLexicons.decode(method, input, emptySet(),
                abbreviate = true, correct = false, limit = 8).map { it.text }
        }
        if (!canInput() || schemaId.isBlank() || input.isBlank() || input.length > 48) return@onEngine emptyList()
        if (schemaId != schema && installedInputs().none { it.schemaId == schemaId }) return@onEngine emptyList()
        // This lookup uses a separate incognito session, never the editor's composition.
        RimeNative.searchWords(schemaId, input).orEmpty().map { it.text }.filter(String::isNotBlank)
    }

    override suspend fun conversionInput() = onEngine {
        if (bypass || workspaceBusy || !native && !canInput()) return@onEngine null
        val text = if (inputPanelCached.preedit.isEmpty()) ""
            else lastFrame?.conversionSource() ?: return@onEngine null
        ConversionInput(generation, text)
    }

    override suspend fun consumeConversion(input: ConversionInput) = onEngine {
        if (bypass || workspaceBusy || !native && !canInput() || input.revision != generation) return@onEngine false
        if (input.text.isNotEmpty() && lastFrame?.conversionSource() != input.text) return@onEngine false
        clearComposition()
        true
    }

    override suspend fun chineseVariants(input: String) = onEngine {
        if (bypass || workspaceBusy || input.length !in 1..192 ||
            input.codePoints().noneMatch { Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN })
            return@onEngine emptyList()
        DataManager.sync()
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
        if (canInput()) syncSchemas()
        Profiles.enabled().map { it.entry() }
    }

    override suspend fun selectInputSchema(id: String) = onEngine {
        val next = Profiles.enabled().firstOrNull { it.id == id } ?: return@onEngine false
        if (!inputPanelCached.preedit.isEmpty()) return@onEngine false
        activateProfile(next, true)
    }

    override suspend fun enabledIme() = arrayOf(chinese, english)
    override suspend fun currentIme() = inputMethodEntryCached
    override suspend fun toggleIme() = onEngine { setAscii(!ascii) }
    override suspend fun activateIme(ime: String) = onEngine { setAscii(ime == english.uniqueName) }

    private suspend fun setAscii(enabled: Boolean) {
        if (ascii != enabled) clearComposition()
        ascii = enabled
        if (native) {
            updateEntry(if (enabled || bypass) english else profile!!.entry())
            refreshNative()
            return
        }
        restoreMode = true
        if (canInput()) {
            restoreAsciiMode()
            refresh()
        } else {
            updateEntry(if (ascii || bypass) english else chinese)
        }
    }

    override suspend fun focus(focus: Boolean) = onEngine {
        if (!focus) {
            swallowed.clear()
            clearComposition()
            // Direct-input flags belong to the departed editor. A settings activation can
            // arrive before the next onStartInput supplies fresh capability flags.
            bypass = false
            return@onEngine
        }
        syncProfile()
        if (native) refreshNative()
        else if (canInput()) {
            restoreAsciiMode()
            refresh()
        }
    }

    override suspend fun focusOutIn() = reset()
    override suspend fun activate(uid: Int, pkgName: String) = onEngine {
        if (uid != clientUid) clearComposition()
        clientUid = uid
        clientName = pkgName
        if (canInput()) RimeNative.setClient(pkgName)
    }

    override suspend fun deactivate(uid: Int) = onEngine {
        if (uid == clientUid) {
            clearComposition()
            clientUid = null
            clientName = ""
            if (canInput()) RimeNative.setClient("")
        }
    }

    override suspend fun setCapFlags(flags: CapabilityFlags) = onEngine {
        val direct = RimeKeys.requiresDirectInput(flags)
        if (direct != bypass) {
            clearComposition()
            if (direct) changeBinding(null)
            bypass = direct
            updateEntry(if (direct || ascii) english else activeSchemaCached ?: chinese)
        }
    }

    private suspend fun refreshMenu(): Array<Action> {
        if (native) return emptyArray()
        if (canInput()) {
            restoreAsciiMode()
            refresh()
            val title = inputMethodEntryCached.schemaName.ifBlank { inputMethodEntryCached.displayName }
            statusAreaActionsCached = menu.build(schema, title, ascii)
        } else clearMenu()
        return statusAreaActionsCached
    }

    override suspend fun toolbarSwitches() = onEngine {
        if (native || !openedRime || workspaceBusy || !RimeNative.isEngineLoaded() || RimeNative.isMaintenanceMode()) emptyList()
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
        if (native && !bypass && offset >= 0 && limit > 0)
            return@onEngine displayedHead.drop(offset).take(limit).toTypedArray()
        if (!canInput()) return@onEngine emptyArray<CandidateWord>()
        fun fetch(start: Int, count: Int) = RimeNative.candidates(start, count) ?: emptyArray()
        order?.page(offset, limit, ::fetch) ?: fetch(offset, limit)
    }

    private fun isConversion(idx: Int) = order?.items?.getOrNull(idx)?.conversion == true ||
        displayedHead.getOrNull(idx)?.isLuaConversion == true

    private fun nativeTarget(idx: Int): Pair<String,String>? {
        val current = profile?.takeIf { it.native && it == Profiles.current() } ?: return null
        if (workspaceBusy || bypass || ascii || !hasCandidates || idx < 0 || isConversion(idx) ||
            editor?.valid != true || editor?.canRecall != true || ModelPolicy.restoring) return null
        val text = displayed(idx) ?: return null
        val language = wordLanguage(current.method)
        return (language to text).takeIf { wordAllowed(language,text) }
    }

    private fun nativeReading(idx: Int, word: String): String? {
        val original = if (order == null) idx else order?.engineIndex(idx) ?: return null
        val offset = if (paged) composition.page * NativeComposition.PAGE else 0
        return composition.words.getOrNull(original + offset)?.takeIf { it.text == word }
            ?.reading?.takeIf { it.isNotBlank() }
    }

    override suspend fun getCandidateActions(idx: Int) = onEngine {
        fun action(id: Int) = CandidateAction(id,context.getString(id),false,"",false,false)
        if (native) {
            val (language,word) = nativeTarget(idx) ?: return@onEngine emptyArray<CandidateAction>()
            val (choice, manual) = try {
                val choice = LocalLearning.candidateChoice(language,word)
                choice to (choice != null && LocalLearning.candidateIsManual(language, word))
            }
            catch (_: Exception) { currentCoroutineContext().ensureActive(); return@onEngine emptyArray<CandidateAction>() }
            if (nativeTarget(idx) != (language to word)) return@onEngine emptyArray<CandidateAction>()
            return@onEngine buildList {
                add(action(if (manual) R.string.edit else R.string.candidate_save_word))
                if (choice != null || language == "english" || nativeReading(idx, word) != null) {
                    add(action(if (choice == Choice.Pin) R.string.unpin else R.string.lm_pin))
                }
                if (choice != null) add(action(R.string.delete))
                add(action(if (choice == Choice.Ignore) R.string.automatic else R.string.lm_ignore))
            }.toTypedArray()
        }
        if (isConversion(idx) || order?.let { it.engineIndex(idx) == null } == true) return@onEngine emptyArray()
        if (idx >= 0 && hasCandidates && canInput()) arrayOf(CandidateAction(
            0, context.getString(R.string.rime_forget_candidate), false, "", false, false
        )) else emptyArray()
    }

    override suspend fun triggerCandidateAction(idx: Int, actionIdx: Int, expected: String?) = onEngine {
        if (native) {
            val (language,word) = nativeTarget(idx) ?: return@onEngine
            if (word != expected) return@onEngine
            val id = wordId(language, word)
            val ticket = modelTicket
            val reading = nativeReading(idx, word)
            try {
                when (actionIdx) {
                    R.string.edit -> {
                        PersonalWords.pendingEdit.value = language to id
                        withContext(Dispatchers.Main.immediate) { AppUtil.editNativeWord(context,language) }
                    }
                    R.string.candidate_save_word -> if (language != "english" && reading == null) {
                        PersonalWords.pendingNew.value = language to word
                        withContext(Dispatchers.Main.immediate) { AppUtil.editNativeWord(context,language) }
                    } else LocalLearning.saveWord(language,word,listOfNotNull(reading),null,ticket=ticket)
                    R.string.lm_ignore -> if (LocalLearning.candidateChoice(language,word) == null)
                        LocalLearning.saveWord(language,word,listOfNotNull(reading),null,Choice.Ignore,ticket)
                    else LocalLearning.changeWords(setOf(id),Choice.Ignore,ticket)
                    R.string.lm_pin -> if (LocalLearning.candidateChoice(language,word) == null)
                        LocalLearning.saveWord(language,word,listOfNotNull(reading),null,Choice.Pin,ticket)
                    else LocalLearning.changeWords(setOf(id),Choice.Pin,ticket)
                    R.string.delete -> LocalLearning.changeWords(setOf(id),Choice.Delete,ticket)
                    R.string.unpin, R.string.automatic -> LocalLearning.changeWords(setOf(id),Choice.Normal,ticket)
                }
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                PersonalWords.pendingEdit.compareAndSet(language to id,null)
                PersonalWords.pendingNew.compareAndSet(language to word,null)
                withContext(Dispatchers.Main.immediate) {
                    Toast.makeText(context, R.string.lm_personal_failed, Toast.LENGTH_SHORT).show()
                }
            }
            return@onEngine
        }
        if (canInput() && hasCandidates && idx >= 0 && actionIdx == 0 && !isConversion(idx)) {
            val word = displayed(idx) ?: return@onEngine
            if (expected != null && word != expected) return@onEngine
            val index = if (order == null) idx else order?.engineIndex(idx) ?: return@onEngine
            RimeNative.deleteCandidate(index, paged)
            try {
                HistoryRefresh.invalidateSnapshot()
            } catch (_: java.io.IOException) {
                ModelLog.add(ModelEvent.Learning, code = "HISTORY_MARK_FAILED")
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
            if (native) refreshNative() else if (canInput()) refresh()
        }
    }

    override suspend fun offsetCandidatePage(delta: Int) = onEngine {
        if (native && paged && delta != 0) {
            composition.turn(delta)
            refreshNative(false)
        } else if (canInput() && delta != 0) {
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
        if (!openedRime && !initialize()) return@onEngine false
        syncSchemas()
        RimeNative.isEngineLoaded() && RimeRepository.files.hasDeployedSchema(
            RimeNative.getEnabledSchemas().orEmpty().mapNotNull { it.firstOrNull() }
        )
    }

    override suspend fun rimeEnsureEngine(): Boolean =
        onEngine { initialize().also { if (it) syncSchemas() } }

    override suspend fun rimeGetVersion(): String? =
        onEngine { RimeNative.getVersion() }

    override suspend fun rimeIsMaintenanceMode(): Boolean =
        onEngine { RimeNative.isMaintenanceMode() }

    override suspend fun rimeGetDirectories(): RimeDirectories? = onEngine {
        RimeNative.getDirectories()?.takeIf { it.size >= 2 }
            ?.let { RimeDirectories(userDir = it[0], sharedDir = it[1]) }
    }

    override suspend fun rimeSyncDirectory() = onEngine { RimeNative.getSyncDirectory() }

    override suspend fun rimeBackupDictionaries(names: List<String>) = onEngine {
        check(!RimeNative.isMaintenanceMode())
        prepareMaintenance()
        check(RimeNative.closeDictionaries())
        for (name in names) check(RimeNative.backupUserDictionary(name))
    }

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

    override suspend fun <T> rimeWithIdleSession(training: Boolean, action: suspend () -> T): T = withContext(dispatcher) {
        sessionLock.whenIdle({
            canReserveIdleSession(training, sameApp = clientUid == context.applicationInfo.uid,
                validEditor = editor?.valid == true, typing = PersonalTraining.typing,
                composing = hasCandidates || !composition.empty || inputPanelCached.preedit.isNotEmpty(),
                busy = workspaceBusy || ModelPolicy.restoring || RimeNative.isMaintenanceMode())
        }, action)
    }

    override suspend fun rimeSetWorkspaceBusy(busy: Boolean) = onEngine {
        if (busy && !workspaceBusy) clearComposition()
        workspaceBusy = busy
        if (!busy && openedRime) {
            syncSchemas()
            syncProfile()
        }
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
