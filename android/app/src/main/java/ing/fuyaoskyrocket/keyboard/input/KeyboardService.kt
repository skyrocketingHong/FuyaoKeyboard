/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

import ing.fuyaoskyrocket.keyboard.input.dialog.InputMethodPickerDialog
import ing.fuyaoskyrocket.keyboard.input.dialog.languagePicker
import ing.fuyaoskyrocket.keyboard.input.dialog.nextKeyboard
import ing.fuyaoskyrocket.keyboard.core.LiteralDelivery
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.utils.toast

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.util.LruCache
import android.util.Size
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodSubtype
import android.view.inputmethod.TextAttribute
import android.widget.FrameLayout
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.profiles.Profiles
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlag
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlags
import ing.fuyaoskyrocket.keyboard.core.RimeApi
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.core.KeySymMapping
import ing.fuyaoskyrocket.keyboard.core.FormattedText
import ing.fuyaoskyrocket.keyboard.core.KeyStates
import ing.fuyaoskyrocket.keyboard.core.KeySym
import ing.fuyaoskyrocket.keyboard.core.ScancodeMapping
import ing.fuyaoskyrocket.keyboard.core.SubtypeManager
import ing.fuyaoskyrocket.keyboard.daemon.RimeConnection
import ing.fuyaoskyrocket.keyboard.daemon.RimeDaemon
import ing.fuyaoskyrocket.keyboard.data.InputFeedbacks
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceProvider
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge
import ing.fuyaoskyrocket.keyboard.input.bar.toolbarResources
import ing.fuyaoskyrocket.keyboard.input.cursor.CursorRange
import ing.fuyaoskyrocket.keyboard.input.cursor.CursorTracker
import ing.fuyaoskyrocket.keyboard.input.keyboard.protectedEditor
import ing.fuyaoskyrocket.keyboard.core.LiteralTarget
import ing.fuyaoskyrocket.keyboard.input.voice.Release
import ing.fuyaoskyrocket.keyboard.input.voice.VoiceRuntime
import ing.fuyaoskyrocket.keyboard.input.voice.KeyboardDictation
import ing.fuyaoskyrocket.keyboard.input.voice.voicePrefs
import ing.fuyaoskyrocket.keyboard.input.voice.canRecord
import ing.fuyaoskyrocket.keyboard.input.voice.requestVoicePermission
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyActionListener
import ing.fuyaoskyrocket.keyboard.utils.InputMethodUtil
import ing.fuyaoskyrocket.keyboard.utils.alpha
import ing.fuyaoskyrocket.keyboard.utils.forceShowSelf
import ing.fuyaoskyrocket.keyboard.utils.isTypeNull
import ing.fuyaoskyrocket.keyboard.utils.monitorCursorAnchor
import ing.fuyaoskyrocket.keyboard.utils.styledColorOrDefault
import ing.fuyaoskyrocket.keyboard.utils.styledFloat
import ing.fuyaoskyrocket.keyboard.utils.withBatchEdit
import splitties.bitflags.hasFlag
import splitties.dimensions.dp
import timber.log.Timber

open class KeyboardService : LifecycleInputMethodService() {

    private lateinit var rimeConnection: RimeConnection

    private var jobs = Channel<Job>(capacity = Channel.UNLIMITED)

    private val cachedKeyEvents = LruCache<Int, KeyEvent>(78)
    private var cachedKeyEventIndex = 0

    /**
     * Saves MetaState produced by hardware keyboard with "sticky" modifier keys, to clear them in order.
     * See also [InputConnection#clearMetaKeyStates(int)](https://developer.android.com/reference/android/view/inputmethod/InputConnection#clearMetaKeyStates(int))
     */
    private var lastMetaState: Int = 0

    private lateinit var pkgNameCache: PackageNameCache

    private lateinit var decorView: View
    private lateinit var contentView: FrameLayout
    private var inputView: InputView? = null
    private var bottomShortcuts: AutoCloseable? = null
    private var candidatesView: CandidatesView? = null

    private val inputDeviceMgr = InputDeviceManager { isVirtualKeyboard ->
        closeEditorMenus()
        postRimeJob {
            setCandidatePagingMode(if (isVirtualKeyboard) 0 else 1)
        }
        currentInputConnection?.monitorCursorAnchor(!isVirtualKeyboard)
        if (isVirtualKeyboard) {
            hideStatusIcon()
        } else {
            showStatusIcon(StatusIconMapping.fromEntry(rimeConnection.runImmediately { inputMethodEntryCached }))
        }
        updateKeyboardBars(isVirtualKeyboard)
    }

    private var capabilityFlags = CapabilityFlags.DefaultFlags
    private var remoteInput = false
    private var modelEditor: ModelEditor? = null
    private var access = ModelAccess.Blocked
    private val learning = CommitLearning { prior, word, feedback -> LocalLearning.record(prior, word, feedback.takeIf { access == ModelAccess.Context }) }

    private val trainingInputOwner = Any()
    private var learningTicket = ModelPolicy.current

    private val trail = EditTrail()
    private var verification: Job? = null

    private fun discardTrail() {
        verification?.cancel()
        trail.clear()
    }

    private fun verifyTrail(ticket: Long) {
        verification?.cancel()
        val owner = modelEditor ?: return
        val connection = currentInputConnection ?: return
        val end = trail.end ?: return
        verification = lifecycleScope.launch {
            delay(60)
            fun current() = currentInputStarted && owner === modelEditor && owner.valid && owner.bound &&
                access == ModelAccess.Context && !editorBusy() && end == selection.latest.start &&
                connection === currentInputConnection && ModelPolicy.learning(ticket) && ModelPolicy.sentences
            if (!current()) return@launch
            val left = owner.read(false)?.left
            if (!current() || !trail.verify(end,left)) return@launch
            // An app may send without an editor action. Only confirmed text can form words.
            delay(2600)
            if (current() && trail.verify(end,owner.read(false)?.left) && current())
                LocalLearning.finish(ticket,trail.snapshot(end),false)
        }
    }

    private fun finishTrail(cursor: Int, sent: Boolean) {
        val snapshot = trail.snapshot(cursor)
        discardTrail()
        if (access == ModelAccess.Context && ModelPolicy.learning(learningTicket) && ModelPolicy.sentences)
            LocalLearning.finish(learningTicket,snapshot,sent)
        learning.reset()
    }

    private var cursorJob: Job? = null
    private var initialCursorInfo: EditorInfo? = null
    private var firstView = false
    private var pendingCursorMove = false
    private val predictionBackspace = PredictionBackspace()

    internal fun dismissVisiblePrediction(): Boolean {
        val view = if (inputDeviceMgr.isVirtualKeyboard) inputView else candidatesView
        val id = view?.visiblePrediction ?: return false
        if (!currentInputStarted || modelEditor?.valid != true || !predictionBackspace.claim(id, editorBusy())) return false
        freezeModelOrder()
        pendingCursorMove = false
        postRimeJob { dismissPrediction(id) }
        return true
    }

    private var swipeDelete: KeyAction.SwipeDelete? = null
    // The editor can outlive a model binding, e.g. after replacing a nonempty selection.
    private var swipeEditor: Any? = null

    internal fun freezeModelOrder() {
        cancelSwipeDelete()
        cursorJob?.cancel()
        modelEditor?.touches?.incrementAndGet()
    }

    private fun predictAtRest() {
        cursorJob?.cancel()
        val owner = modelEditor ?: return
        if (access != ModelAccess.Context || !currentInputStarted || editorBusy() ||
            !prefs.keyboard.lmCursor.getValue() || !prefs.keyboard.lmContext.getValue() ||
            Profiles.current()?.predict != true || !ModelPolicy.enabled()) return
        val taps = owner.touches.get()
        cursorJob = lifecycleScope.launch {
            delay(85)
            if (owner !== modelEditor || !owner.valid || editorBusy() || owner.touches.get() != taps ||
                !isInputViewShown || !currentInputStarted) return@launch
            postRimeJob { if (owner.touches.get() == taps) predictAtCursor(owner) }
        }
    }

    private fun cursorEdit(deleting: Boolean = false, deletionStart: Int = selection.latest.start - 1) {
        verification?.cancel()
        if (deleting) trail.edited(deletionStart) else trail.clear()
        // A repeat already queued before the drag can finish while we are waiting for its cursor.
        // beginSwipeDelete already froze the order. Don't cancel a drag that has no selection yet.
        if (!deleting || swipeDelete?.preparing != true) freezeModelOrder()
        initialCursorInfo = null
        // A deletion moves the cursor too, but must not start another prediction.
        pendingCursorMove = !deleting
        predictionBackspace.deletionPending = deleting && selection.latest.end > 0
        learning.reset()
    }

    /** Read only a confirmed tap in an eligible editor. Queue the observation with its key
     * so rapid taps cannot race an earlier candidate selection on the Rime dispatcher. */
    internal fun postReturn(send: suspend RimeApi.() -> Unit): Job {
        val owner = modelEditor
        val current = currentInputConnection
        return postRimeJob {
            val active = withContext(Dispatchers.Main.immediate) {
                currentInputStarted && modelEditor === owner && current === currentInputConnection
            }
            if (active) send()
        }
    }

    internal fun postKeyStroke(source: KeyActionListener.Source, letter: Char?, send: suspend RimeApi.() -> Unit): Job {
        val owner = modelEditor
        val ticket = ModelPolicy.current
        if (owner == null || !owner.valid || !owner.bound || access != ModelAccess.Context ||
            !currentInputStarted || !ModelPolicy.keyLearning(ticket)) return postRimeJob(send)
        val tap = (source as? KeyActionListener.Source.Tap)?.let { it.view.calibrationTap(it.expanded) }
        return postRimeJob {
            if (owner.valid && owner.bound && ModelPolicy.keyLearning(ticket)) owner.keyTrace.press(letter, tap)
            send()
        }
    }

    private fun bindModelEditor(info: EditorInfo?) {
        cancelSwipeDelete()
        discardTrail()
        cursorJob?.cancel()
        initialCursorInfo = null
        pendingCursorMove = false
        predictionBackspace.deletionPending = false
        modelEditor?.invalidate()
        learning.reset()
        val connection = currentInputConnection
        if (info != null) access = minOf(access, modelAccess(info, remoteInput))
        val directBoot = KeyboardApplication.getInstance().isDirectBootMode
        swipeEditor = if (info != null && connection != null && !directBoot &&
            canSwipeDelete(info.inputType, access, remoteInput)) Any() else null
        val next = when {
            info == null || connection == null || selection.latest.isNotEmpty() || directBoot -> null
            else -> access.editor { null }?.also { owner ->
                if (access == ModelAccess.Context) owner.surrounding = read@{ right ->
                    val state = withContext(Dispatchers.Main.immediate) {
                        if (owner !== modelEditor || currentInputConnection !== connection || !owner.valid ||
                            access != ModelAccess.Context || selection.latest.isNotEmpty()) return@withContext null
                        val initial = initialCursorInfo
                        initialCursorInfo = null
                        Triple(selection.latest.start,initial,composingText.toString())
                    } ?: return@read null
                    val snapshot = readCursor(connection,state.second,state.first,right) ?: return@read null
                    if (state.third.isEmpty()) snapshot
                    else if (snapshot.left.endsWith(state.third))
                        CursorText(snapshot.left.dropLast(state.third.length),snapshot.right)
                    else null
                }
            }
        }
        modelEditor = next
        val remembered = info?.packageName?.takeIf { access == ModelAccess.Context && next != null }
        postRimeJob {
            Profiles.forEditor(remembered)
            setModelEditor(next)
        }
    }

    private fun releaseModel() {
        KeyboardApplication.getInstance().coroutineScope.launch(Dispatchers.IO) {
            TextModels.release()
            LocalCandidates.release()
        }
    }

    private val selection = CursorTracker()

    val currentInputSelection: CursorRange
        get() = selection.latest

    private val composing = CursorRange()
    private var composingText = FormattedText.Empty

    private fun resetComposingState() {
        composing.clear()
        composingText = FormattedText.Empty
    }

    private var cursorUpdateIndex: Int = 0

    private var highlightColor: Int = DefaultHighlightColor

    private val prefs = AppPrefs.getInstance()
    private val inlineSuggestions by prefs.keyboard.inlineSuggestions
    private val ignoreSystemCursor by prefs.advanced.ignoreSystemCursor

    private val recreateInputViewPrefs: Array<ManagedPreference<*>> = arrayOf(
        prefs.keyboard.landscapeLayout,
        prefs.keyboard.expandKeypressArea,
        prefs.keyboard.swipeSymbolDirection,
        prefs.keyboard.keyLabelPercent,
        prefs.keyboard.keyHintPercent,
        prefs.keyboard.softCandidateFontSize,
        prefs.keyboard.showCandidateIndex,
        prefs.keyboard.candidateIndexFontSize,
        prefs.keyboard.candidateIndexStyle, prefs.keyboard.candidateIndexGap, prefs.keyboard.candidateIndexOffset,
        prefs.keyboard.candidateIndexOpacity, prefs.keyboard.candidateSidePadding, prefs.keyboard.candidateCorner,
        prefs.keyboard.candidateRowHeight, prefs.keyboard.horizontalCandidateStyle, prefs.keyboard.expandedCandidateStyle,
        prefs.keyboard.expandedCandidateGridSpanCount, prefs.keyboard.expandedCandidateGridSpanCountLandscape,
        prefs.keyboard.pickerItemScale, prefs.keyboard.gridWidth, prefs.keyboard.gridRows.first, prefs.keyboard.gridRows.second,
        prefs.keyboard.dockIconSize, prefs.keyboard.dockSide, prefs.keyboard.dockHeight.first, prefs.keyboard.dockHeight.second,
        prefs.keyboard.richThreshold, prefs.keyboard.symbolThreshold, prefs.keyboard.cursorThreshold,
        prefs.keyboard.showLangSwitchKey,
        prefs.keyboard.schemaProfiles,
        prefs.keyboard.customDock,
        prefs.keyboard.langSwitchKeyBehavior,
        prefs.keyboard.useSystemFont,
        prefs.keyboard.toolbarActions,
        prefs.keyboard.toolbarAlternateIcons,
        prefs.keyboard.toolbarIconSize, prefs.keyboard.toolbarSlotWidth,
        prefs.keyboard.toolbarInset, prefs.keyboard.candidateInset, prefs.keyboard.barHeight,
        prefs.keyboard.expandToolbarByDefault,
        prefs.keyboard.toolbarNumRowOnPassword,
        prefs.keyboard.preeditMode,
        prefs.keyboard.preeditBlurRadius,
        prefs.keyboard.preeditBackground,
        prefs.keyboard.preeditTransparency,
        prefs.keyboard.preeditRadius,
        prefs.keyboard.preeditFontSize,
        prefs.keyboard.preeditInset,
        prefs.keyboard.preeditHorizontalPadding,
        prefs.keyboard.preeditVerticalPadding,
        prefs.advanced.disableAnimation,
    )

    private fun replaceInputView(theme: Theme): InputView {
        val newInputView = InputView(this, rimeConnection, theme)
        setInputView(newInputView)
        inputDeviceMgr.setInputView(newInputView)
        inputView = newInputView
        return newInputView
    }

    private fun replaceCandidateView(theme: Theme): CandidatesView {
        val newCandidatesView = CandidatesView(this, rimeConnection, theme)
        // replace CandidatesView manually
        candidatesView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        // put CandidatesView directly under content view
        contentView.addView(newCandidatesView)
        inputDeviceMgr.setCandidatesView(newCandidatesView)
        candidatesView = newCandidatesView
        return newCandidatesView
    }

    private fun replaceInputViews(theme: Theme) {
        closeEditorMenus()
        if (window.window == null) return
        refreshPending = false
        renderedFont = keyboardSystemFont(this, refresh = true)
        renderedLocales = toolbarResources().configuration.locales
        replaceInputView(theme)
        replaceCandidateView(theme)
        updateKeyboardBars()
    }

    private fun updateKeyboardBars(virtual: Boolean = inputDeviceMgr.isVirtualKeyboard) {
        val input = inputView ?: return
        val mode = when {
            !virtual -> ImeBarMode.Hardware
            input.floating -> ImeBarMode.Floating
            else -> ImeBarMode.Docked
        }
        window.window?.applyKeyboardBars(input.theme, mode)
    }

    private var refreshPending = false
    private var renderedFont: KeyboardSystemFont? = null
    private var renderedLocales: android.os.LocaleList? = null

    private fun refreshKeyboardResources() {
        if (inputView != null && (keyboardSystemFont(this, refresh = true) != renderedFont ||
                toolbarResources().configuration.locales != renderedLocales)) {
            requestViewRefresh()
        }
    }

    // Preference callbacks can arrive while the framework is replacing the IME decor
    // or before the selected keyboard has ever been shown. Rebuild once after dispatch.
    private val refreshVisibleViews = Runnable {
        if (!refreshPending || !isInputViewShown || inputView?.isAttachedToWindow != true) return@Runnable
        val keys = inputView?.mainKeyState()
        val settingsScroll = inputView?.settingsScroll()
        replaceInputViews(ThemeManager.keyboardTheme)
        if (inputDeviceMgr.isVirtualKeyboard && currentInputStarted) {
            currentInputEditorInfo?.let { inputView?.refreshKeys(it, capabilityFlags, keys, settingsScroll) }
        }
    }

    private fun requestViewRefresh() {
        // onCreateInputView always reads live settings. Never create a hidden IME for a preview.
        if (inputView == null || refreshPending) return
        refreshPending = true
        if (isInputViewShown && decorView.isAttachedToWindow) decorView.post(refreshVisibleViews)
    }

    private val recreateInputViewListener = ManagedPreference.OnChangeListener<Any> { _, _ ->
        requestViewRefresh()
    }

    @Keep
    private val recreateCandidatesViewListener = ManagedPreferenceProvider.OnChangeListener {
        requestViewRefresh()
    }

    @Keep
    private val onThemeChangeListener = ThemeManager.OnThemeChangeListener {
        requestViewRefresh()
    }

    /**
     * Post a Rime operation to [jobs] to be executed
     *
     * Unlike `rimeConnection.runOnReady` or `rimeConnection.launchOnReady` where
     * subsequent operations can start if the prior operation is not finished (suspended),
     * [postRimeJob] ensures that operations are executed sequentially.
     */
    fun postRimeJob(block: suspend RimeApi.() -> Unit): Job {
        val job = rimeConnection.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            rimeConnection.runOnReady(block)
        }
        jobs.trySend(job)
        return job
    }

    override fun onCreate() {
        rimeConnection = RimeDaemon.connect(javaClass.name)
        super.onCreate()
        InputFeedbacks.acquireHaptics()
        decorView = window.window!!.decorView
        contentView = decorView.findViewById(android.R.id.content)
        lastKnownConfig = Configuration(resources.configuration)
        lifecycleScope.launch {
            jobs.consumeEach { it.join() }
        }
        lifecycleScope.launch {
            rimeConnection.runImmediately { eventFlow }.collect {
                handleRimeEvent(it)
            }
        }
        pkgNameCache = PackageNameCache(this)
        recreateInputViewPrefs.forEach {
            it.registerOnChangeListener(recreateInputViewListener)
        }
        prefs.candidates.registerOnChangeListener(recreateCandidatesViewListener)
        ThemeManager.addOnChangedListener(onThemeChangeListener)
        lifecycleScope.launch { KeyboardFallback.face.collect { refreshKeyboardResources() } }
        bottomShortcuts = HyperOsImeBridge.listenForShortcuts(this) { shortcut ->
            when (shortcut) {
                HyperOsImeBridge.Shortcut.Voice -> openVoiceInput()
                HyperOsImeBridge.Shortcut.Language -> openLanguagePicker()
                HyperOsImeBridge.Shortcut.Keyboard -> if (keyboardShortcutAllowed()) {
                    closeLanguagePicker()
                    postRimeJob { toggleIme() }
                    inputView?.returnToKeys()
                }
            }
        }
    }

    private var languageMenu: android.widget.PopupWindow? = null
    private var languageRequest: Job? = null

    private fun keyboardShortcutAllowed() = editorAllowsShortcut() && voiceTarget == null

    internal fun canConvert(): Boolean = keyboardShortcutAllowed() && !remoteInput &&
        (access == ModelAccess.Context || access == ModelAccess.CommitOnly && selection.latest.isEmpty())

    private fun closeLanguagePicker() {
        languageRequest?.cancel()
        languageRequest = null
        languageMenu?.dismiss()
        languageMenu = null
    }

    internal fun openLanguagePicker(anchor: View? = null, cycle: Boolean = false) {
        if (!keyboardShortcutAllowed()) return
        val host = inputView ?: return
        val editor = currentInputEditorInfo ?: return
        val connection = currentInputConnection ?: return
        closeLanguagePicker()
        val search = host.emojiSearchInput
        fun valid() = inputView === host && currentInputEditorInfo === editor &&
            currentInputConnection === connection && host.emojiSearchInput === search && keyboardShortcutAllowed()
        suspend fun RimeApi.select(entry: InputMethodEntry) {
            if (search != null) {
                withContext(Dispatchers.Main.immediate) { if (valid()) search.select(entry) }
                return
            }
            if (!withContext(Dispatchers.Main.immediate) { valid() }) return
            if (inputPanelCached.preedit.isNotEmpty()) {
                withContext(Dispatchers.Main.immediate) { if (valid()) toast(R.string.finish_profile_composition) }
                return
            }
            val success = if (entry.ascii) {
                activateIme(entry.uniqueName)
                currentIme().ascii
            } else selectInputSchema(entry.profileId.ifEmpty { entry.schemaId })
            withContext(Dispatchers.Main.immediate) {
                if (valid()) {
                    if (success) host.returnToKeys() else toast(R.string.rime_operation_failed)
                }
            }
        }
        val request = postRimeJob {
            val entries = inputSchemas() + if (!cycle || Profiles.cycleEnglish) enabledIme().filter { it.ascii } else emptyList()
            val current = if (search == null) currentIme() else withContext(Dispatchers.Main.immediate) { search.entry }
            if (cycle) {
                nextKeyboard(entries, current)?.let { select(it) }
            } else withContext(Dispatchers.Main.immediate) {
                if (!valid() || anchor?.isShown == false) return@withContext
                languageMenu = host.languagePicker(entries, current, anchor, onDismiss = {
                    if (languageMenu === it) languageMenu = null
                }) { selected ->
                    if (valid()) postRimeJob { select(selected) }
                }
            }
        }
        // A second tap must advance again, not cancel the previous queued switch.
        if (!cycle) languageRequest = request
    }

    private var voiceTarget: LiteralTarget? = null
    private var voiceConnection: android.view.inputmethod.InputConnection? = null
    private var voiceEditor: Pair<String?, Int>? = null

    internal fun editorAllowsShortcut(): Boolean {
        val editor = currentInputEditorInfo ?: return false
        return currentInputStarted && currentInputConnection != null && isInputViewShown &&
            inputDeviceMgr.isVirtualKeyboard && inputView?.isShown == true &&
            !KeyboardApplication.getInstance().isDirectBootMode &&
            !protectedEditor(editor.inputType, editor.imeOptions) &&
            !capabilityFlags.has(CapabilityFlag.Password) && !capabilityFlags.has(CapabilityFlag.Sensitive)
    }

    private var dictation: KeyboardDictation? = null

    internal fun toggleDockVoice() {
        if (inputView?.stopPanelRecording() != true) openVoiceInput()
    }

    internal fun openVoiceInput() {
        val active = dictation
        if (active != null) {
            if (!active.hold) active.stop()
            return
        }
        startVoice(hold = false, inline = voicePrefs.live.getValue())
    }

    internal fun startSpaceHold() = startVoice(hold = true, inline = true)

    internal fun endSpaceHold(cancelled: Boolean) {
        val active = dictation?.takeIf { it.hold } ?: return
        if (cancelled) active.cancel() else active.stop()
    }

    private fun startVoice(hold: Boolean, inline: Boolean) {
        val host = inputView ?: return
        if (!editorAllowsShortcut() || voiceTarget != null) return
        closeLanguagePicker()
        if (inline && !canRecord()) {
            requestVoicePermission()
            return
        }
        if (inline) host.ensureKeysForVoice()
        voiceConnection = currentInputConnection
        voiceEditor = currentInputEditorInfo?.let { it.packageName to it.fieldId }
        voiceTarget = LiteralTarget(live = inline && !hold)
        if (!inline) return host.openVoiceInput()
        val session = KeyboardDictation(host, hold) { finished, prepare ->
            if (dictation === finished) {
                dictation = null
                host.showDictation(null)
                endVoice()
                if (prepare && host === inputView) startVoice(hold = false, inline = false)
            }
        }
        dictation = session
        host.showDictation(session)
        session.start()
    }

    internal fun hasVoiceTarget() = voiceTarget != null

    internal fun voiceActive() = voiceTarget != null && editorAllowsShortcut() &&
        voiceConnection === currentInputConnection

    internal fun endVoice() {
        voiceTarget?.complete(false)
        voiceTarget = null
        voiceConnection = null
        voiceEditor = null
    }

    private fun keepLiveDictation(info: EditorInfo, restarting: Boolean): Boolean {
        if (!restarting || voiceTarget?.live != true || voiceConnection !== currentInputConnection ||
            voiceEditor != (info.packageName to info.fieldId)) return false
        val flags = CapabilityFlags.fromEditorInfo(info)
        return !protectedEditor(info.inputType, info.imeOptions) &&
            !flags.has(CapabilityFlag.Password) && !flags.has(CapabilityFlag.Sensitive)
    }

    private fun editorBusy() = selection.latest.isNotEmpty() || composing.isNotEmpty()

    internal suspend fun submitVoice(text: String) = submitDictation(text) == LiteralDelivery.Sent

    internal suspend fun submitDictation(text: String): LiteralDelivery {
        val target = voiceTarget ?: return LiteralDelivery.Failed
        if (!target.valid || !voiceActive() || text.isEmpty()) return LiteralDelivery.Failed
        if (target.live && editorBusy()) return LiteralDelivery.Deferred
        postRimeJob { commitLiteral(text, target) }.invokeOnCompletion {
            if (it != null) target.complete(false)
        }
        val result = target.await()
        if (target !== voiceTarget || voiceConnection !== currentInputConnection) return LiteralDelivery.Failed
        if (target.live && result != LiteralDelivery.Failed) voiceTarget = LiteralTarget(live = true)
        return result
    }

    private fun closeVoice() {
        dictation?.cancel()
        endVoice()
        inputView?.closeVoiceInput()
    }

    override fun onWindowHidden() {
        decorView.cancelPendingInputEvents()
        closeEditorMenus()
        closeVoice()
        super.onWindowHidden()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            VoiceRuntime.release(Release.Trim)
            releaseModel()
        }
    }

    private fun handleRimeEvent(event: RimeEvent<*>) {
        // The engine can finish a queued key after the previous editor has unbound.
        if (!currentInputStarted || currentInputConnection == null) return
        when (event) {
            is RimeEvent.CommitStringEvent -> {
                val data = event.data
                val owner = data.modelEditor
                if (owner != null && (owner !== modelEditor || !owner.valid)) return
                val target = data.target
                if (target != null && (!target.valid || target !== voiceTarget || !voiceActive())) {
                    target.complete(false)
                    return
                }
                // Selection may have changed while this literal waited for main-thread delivery.
                if (target?.deferIfBusy(editorBusy()) == true) return
                val verified = data.learningTicket
                val sent = deliverText(data.text, data.cursor, data.selectedSuggestion, data.feedback, verified)
                if (!sent || data.last) target?.complete(sent)
                if (!sent) return
                val bound = data.boundEditor ?: return
                if (verified != null && ModelPolicy.learning(verified) && acceptableCommit(data.text, data.feedback?.technical == true)) {
                    bound.remember(data.text)
                }
                postRimeJob {
                    if (data.bindingTicket == ModelPolicy.current) modelDelivered(bound, data.text)
                }
            }
            is RimeEvent.EditorKeyEvent -> sendDownUpKeyEvents(event.data)
            is RimeEvent.KeyEvent -> event.data.let event@{
                if (it.states.virtual) {
                    // KeyEvent from virtual keyboard
                    when (it.sym.sym) {
                        KeySymMapping.KeySym_BackSpace -> handleBackspaceKey()
                        KeySymMapping.KeySym_Return -> if (it.owner === modelEditor)
                            handleReturnKey(it.ticket)
                        KeySymMapping.KeySym_Left -> handleArrowKey(KeyEvent.KEYCODE_DPAD_LEFT)
                        KeySymMapping.KeySym_Right -> handleArrowKey(KeyEvent.KEYCODE_DPAD_RIGHT)
                        else -> if (it.unicode > 0) {
                            commitText(Character.toString(it.unicode))
                        } else {
                            Timber.w("Unhandled virtual key event")
                        }
                    }
                } else {
                    // KeyEvent from physical keyboard (or input method engine forwardKey)
                    // use cached event if available
                    cachedKeyEvents.remove(it.timestamp)?.let { keyEvent ->
                        /**
                         * intercept the KeyEvent which would cause the default [android.text.method.QwertyKeyListener]
                         * to show a Gingerbread-style CharacterPickerDialog
                         */
                        if (keyEvent.unicodeChar == KeyCharacterMap.PICKER_DIALOG_INPUT.code) {
                            currentInputConnection?.sendKeyEvent(
                                KeyEvent(
                                    keyEvent.downTime, keyEvent.eventTime,
                                    keyEvent.action, keyEvent.keyCode,
                                    keyEvent.repeatCount, keyEvent.metaState, -1,
                                    keyEvent.scanCode, keyEvent.flags, keyEvent.source
                                )
                            )
                            return@event
                        }
                        if (keyEvent.keyCode == KeyEvent.KEYCODE_DEL && keyEvent.action == KeyEvent.ACTION_DOWN) {
                            predictionBackspace.deletionPending = true
                        }
                        currentInputConnection?.sendKeyEvent(keyEvent)
                        if (KeyEvent.isModifierKey(keyEvent.keyCode)) {
                            when (keyEvent.action) {
                                KeyEvent.ACTION_DOWN -> {
                                    // save current metaState when modifier key down
                                    lastMetaState = keyEvent.metaState
                                }
                                KeyEvent.ACTION_UP -> {
                                    // only clear metaState that would be missing when this modifier key up
                                    currentInputConnection?.clearMetaKeyStates(lastMetaState xor keyEvent.metaState)
                                    lastMetaState = keyEvent.metaState
                                }
                            }
                        }
                        return@event
                    }
                    // simulate key event
                    val keyCode = it.sym.keyCode
                    if (keyCode != KeyEvent.KEYCODE_UNKNOWN) {
                        // recognized keyCode
                        val eventTime = SystemClock.uptimeMillis()
                        if (it.up) {
                            sendUpKeyEvent(eventTime, keyCode, it.states.metaState)
                        } else {
                            sendDownKeyEvent(eventTime, keyCode, it.states.metaState)
                        }
                    } else {
                        // no matching keyCode, commit character once on key down
                        if (!it.up && it.unicode > 0) {
                            commitText(Character.toString(it.unicode))
                        } else {
                            Timber.w("Unhandled Rime key event")
                        }
                    }
                }
            }
            is RimeEvent.InputPanelEvent -> {
                if (event.data.preedit.isEmpty()) dictation?.editorReady()
            }
            is RimeEvent.ClientPreeditEvent -> {
                if (!remoteInput) updateComposingText(event.data)
                if (event.data.isEmpty()) dictation?.editorReady()
            }
            is RimeEvent.DeleteSurroundingEvent -> {
                val (before, after) = event.data
                handleDeleteSurrounding(before, after)
            }
            is RimeEvent.IMChangeEvent -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val im = event.data.uniqueName
                    // A schema label update changes the space bar, not the Android subtype.
                    val subtype = SubtypeManager.subtypeOf(im)
                    if (subtype != null && InputMethodUtil.currentSubtypeOrNull()?.extraValue != im) {
                        skipNextSubtypeChange = im
                        try {
                            switchInputMethod(InputMethodUtil.componentName, subtype)
                        } catch (error: RuntimeException) {
                            skipNextSubtypeChange = null
                            Timber.w(error, "Could not publish the current input mode")
                        }
                    }
                }
                if (inputDeviceMgr.evaluateOnInputMethodActivate()) {
                    showStatusIcon(StatusIconMapping.fromEntry(event.data))
                }
            }
            is RimeEvent.SwitchInputMethodEvent -> {
                val (reason) = event.data
                if (reason != RimeEvent.SwitchInputMethodEvent.Reason.CapabilityChanged &&
                    reason != RimeEvent.SwitchInputMethodEvent.Reason.Other
                ) {
                    if (inputDeviceMgr.evaluateOnInputMethodSwitch()) {
                        // show inputView for [CandidatesView] when input method switched by user
                        forceShowSelf()
                    }
                }
            }
            else -> {}
        }
    }

    private fun handleDeleteSurrounding(before: Int, after: Int) {
        cursorEdit()
        val ic = currentInputConnection ?: return
        if (before > 0) {
            selection.predictOffset(-before)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            ic.deleteSurroundingTextInCodePoints(before, after)
        } else {
            ic.deleteSurroundingText(before, after)
        }
    }

    private fun handleBackspaceKey() {
        val prior = learning.lastId
        cursorEdit(deleting = true)
        val info = currentInputEditorInfo ?: return
        val ic = currentInputConnection ?: return
        val lastSelection = selection.latest
        if (lastSelection.isNotEmpty()) {
            selection.predict(lastSelection.start)
        } else if (lastSelection.start > 0) {
            selection.predictOffset(-1)
        }
        // In practice nobody (apart from ourselves) would set `privateImeOptions` to our
        // `DeleteSurroundingFlag`, leading to a behavior of simulating backspace key pressing
        // in almost every EditText.
        if (info.privateImeOptions != DeleteSurroundingFlag ||
            info.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL
        ) {
            if (prior != null && lastSelection.isEmpty() && currentInputStarted && access == ModelAccess.Context)
                learning.waitForDeletion(lastSelection.start, prior)
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            return
        }
        if (lastSelection.isEmpty()) {
            if (lastSelection.start <= 0) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                if (ic.deleteSurroundingTextInCodePoints(1, 0) && prior != null)
                    undoLearning(prior)
            } else {
                if (ic.deleteSurroundingText(1, 0) && prior != null) undoLearning(prior)
            }
        } else {
            ic.commitText("", 0)
        }
    }

    private fun handleReturnKey(actionTicket: Long) {
        val info = currentInputEditorInfo ?: return
        val ic = currentInputConnection ?: return
        info.run {
            val at = selection.latest.start
            val eligible = actionTicket == learningTicket && ModelPolicy.learning(actionTicket) &&
                ModelPolicy.sentences && access == ModelAccess.Context && !editorBusy() && modelEditor?.bound == true
            if (inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL ||
                imeOptions.hasFlag(EditorInfo.IME_FLAG_NO_ENTER_ACTION)
            ) {
                if (eligible) finishTrail(at,false) else { discardTrail(); learning.reset() }
                sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                return
            }
            if (actionLabel?.isNotEmpty() == true && actionId != EditorInfo.IME_ACTION_UNSPECIFIED) {
                discardTrail()
                learning.reset()
                ic.performEditorAction(actionId)
                return
            }
            when (val action = imeOptions and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_UNSPECIFIED,
                EditorInfo.IME_ACTION_NONE -> {
                    if (eligible) finishTrail(at,false) else { discardTrail(); learning.reset() }
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                }
                EditorInfo.IME_ACTION_SEND -> {
                    val selected = if (eligible) trail.snapshot(at) else emptyList()
                    discardTrail()
                    learning.reset()
                    submitOnce(eligible, { ic.performEditorAction(action) }) {
                        if (ic === currentInputConnection && ModelPolicy.learning(actionTicket))
                            LocalLearning.finish(actionTicket,selected,true)
                    }
                }
                else -> {
                    if (ic.performEditorAction(action) && eligible && action == EditorInfo.IME_ACTION_DONE)
                        finishTrail(at,false)
                    else discardTrail()
                    learning.reset()
                }
            }
        }
    }

    private fun handleArrowKey(keyCode: Int) {
        cursorEdit()
        val info = currentInputEditorInfo ?: return
        val ic = currentInputConnection ?: return
        val type = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        if (type == InputType.TYPE_NULL ||
            // confirm URL suggestion in browser location bar, see also https://bugzilla.mozilla.org/show_bug.cgi?id=1999915
            type == InputType.TYPE_CLASS_TEXT && variation == InputType.TYPE_TEXT_VARIATION_URI
        ) {
            sendDownUpKeyEvents(keyCode)
            return
        }
        val (start, end) = currentInputSelection
        val offset = if (start == end) 1 else 0
        val target = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> start - offset
            KeyEvent.KEYCODE_DPAD_RIGHT -> end + offset
            else -> return
        }
        ic.setSelection(target, target)
    }

    private val selectedSuggestionAttribute by lazy {
        TextAttribute.Builder().setTextSuggestionSelected(true).build()
    }

    private fun undoLearning(id: String) {
        LocalLearning.undo(learningTicket,id)
        if (ModelPolicy.keyLearning(learningTicket)) KeyLearning.undo(learningTicket,id)
    }

    fun commitText(text: String, cursor: Int = -1, selectedSuggestion: Boolean = false) {
        deliverText(text, cursor, selectedSuggestion)
    }

    private fun deliverText(text: String, cursor: Int, selectedSuggestion: Boolean,
                            feedback: LearnFeedback? = null, bindingTicket: Long? = null): Boolean {
        val connection = currentInputConnection ?: return false
        val ticket = ModelPolicy.current
        if (learningTicket != ticket) {
            learning.reset()
            discardTrail()
            learningTicket = ticket
        }
        cursorJob?.cancel()
        initialCursorInfo = null
        firstView = false
        pendingCursorMove = false
        predictionBackspace.deletionPending = false
        val start = if (composing.isEmpty()) selection.latest.start else composing.start
        val sent = sendText(text, cursor, selectedSuggestion)
        val enabled = bindingTicket == ticket && modelEditor?.bound == true && currentInputStarted && connection === currentInputConnection &&
            !KeyboardApplication.getInstance().isDirectBootMode && ModelPolicy.learning(ticket)
        feedback?.technical = enabled && access == ModelAccess.Context && feedback.position > 0 &&
            prefs.keyboard.lmMemory.getValue() && prefs.keyboard.lmSpecial.getValue()
        learning.delivered(text, sent, enabled, access, feedback)
        if (enabled && sent && access == ModelAccess.Context && feedback != null && text.isNotEmpty()) {
            learning.lastId?.let { id -> KeyLearning.delivered(ticket, id, feedback.keyUpdate) }
        }
        val boundary = text.length == 1 && text[0] in "。！？；.!?\n"
        when {
            !sent || cursor != -1 && cursor != text.length -> { discardTrail(); learning.reset() }
            boundary && connection === currentInputConnection -> finishTrail(start,false)
            enabled && access == ModelAccess.Context && feedback != null && ModelPolicy.sentences -> {
                trail.append(start,text,feedback)
                verifyTrail(ticket)
            }
            else -> discardTrail()
        }
        return sent
    }

    private fun sendText(text: String, cursor: Int, selectedSuggestion: Boolean): Boolean {
        if (remoteInput) {
            val sensitive = capabilityFlags.has(CapabilityFlag.Password) ||
                    capabilityFlags.has(CapabilityFlag.Sensitive)
            val connection = currentInputConnection
            if (connection == null) {
                if (!sensitive) Timber.i("RemoteInput: no input connection")
                return false
            }
            val inputType = currentInputEditorInfo?.inputType ?: InputType.TYPE_NULL
            val sent = connection.commitRemoteText(inputType, text, sensitive)
            val start = selection.latest.start
            if (sent && start >= 0) selection.resetTo(start + text.length)
            return sent
        }
        val ic = currentInputConnection ?: return false
        val attribute = if (selectedSuggestion) selectedSuggestionAttribute else null
        // when composing text equals commit content, finish composing text as-is
        if (attribute == null && composing.isNotEmpty() && composingText.toString() == text) {
            val c = if (cursor == -1) text.length else cursor
            val target = composing.start + c
            resetComposingState()
            var sent = false
            ic.withBatchEdit {
                if (selection.current.start != target) {
                    selection.predict(target)
                    ic.setSelection(target, target)
                }
                sent = ic.finishComposingText()
            }
            return sent
        }
        // committed text should replace composing (if any), replace selected range (if any),
        // or simply prepend before cursor
        val start = if (composing.isEmpty()) selection.latest.start else composing.start
        resetComposingState()
        if (cursor == -1) {
            selection.predict(start + text.length)
            return if (attribute == null) ic.commitText(text, 1) else ic.commitText(text, 1, attribute)
        } else {
            val target = start + cursor
            selection.predict(target)
            var sent = false
            ic.withBatchEdit {
                sent = if (attribute == null) commitText(text, 1) else commitText(text, 1, attribute)
                setSelection(target, target)
            }
            return sent
        }
    }

    private fun sendDownKeyEvent(eventTime: Long, keyEventCode: Int, metaState: Int = 0) {
        currentInputConnection?.sendKeyEvent(
            KeyEvent(
                eventTime,
                eventTime,
                KeyEvent.ACTION_DOWN,
                keyEventCode,
                0,
                metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                ScancodeMapping.keyCodeToScancode(keyEventCode),
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
            )
        )
    }

    private fun sendUpKeyEvent(eventTime: Long, keyEventCode: Int, metaState: Int = 0) {
        currentInputConnection?.sendKeyEvent(
            KeyEvent(
                eventTime,
                SystemClock.uptimeMillis(),
                KeyEvent.ACTION_UP,
                keyEventCode,
                0,
                metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                ScancodeMapping.keyCodeToScancode(keyEventCode),
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
            )
        )
    }

    internal fun cancelSwipeDelete() {
        swipeDelete?.end(cancelled = true)
    }

    // A stalled editor can take seconds to answer. Bound the queue wait separately from Binder.
    private suspend fun <T> swipeRead(read: () -> T): T? {
        val request = lifecycleScope.async(Dispatchers.IO) { read() }
        return try {
            withTimeoutOrNull(180) { request.await() }
        } finally {
            request.cancel()
        }
    }

    internal fun beginSwipeDelete(action: KeyAction.SwipeDelete, hasCandidates: Boolean) {
        val editor = currentInputEditorInfo ?: return
        val connection = currentInputConnection ?: return
        if (!currentInputStarted) return
        val prediction = inputView?.visiblePrediction
        if (hasCandidates && prediction == null) {
            // Preserve swipe-to-clear for actual Rime input, but never clear a new composition.
            val panel = rimeConnection.runImmediately { inputPanelCached }
            swipeDelete = action
            action.finish = { cancelled ->
                swipeDelete = null
                if (!cancelled && currentInputEditorInfo === editor && connection === currentInputConnection) {
                    postRimeJob { if (inputPanelCached === panel) reset() }
                }
            }
            return
        }

        val owner = swipeEditor ?: return
        if (editorBusy() || selection.latest.start <= 0) return
        freezeModelOrder()
        pendingCursorMove = false
        initialCursorInfo = null
        swipeDelete = action
        fun sameEditor() = owner === swipeEditor && currentInputStarted &&
            connection === currentInputConnection && editor === currentInputEditorInfo

        // Wait for any last repeat in the input queue before fixing the right edge of the range.
        action.prepare { swipeDelete = null }
        postRimeJob {
            val anchor = withContext(Dispatchers.Main.immediate) {
                if (swipeDelete !== action) return@withContext null
                if (!sameEditor() || editorBusy()) {
                    cancelSwipeDelete()
                    return@withContext null
                }
                selection.latest.start
            } ?: return@postRimeJob
            if (prediction != null) dismissPrediction(prediction)
            val range = if (anchor > 0 && isEmpty()) {
                swipeRead { SwipeDeleteRange.read(connection, anchor, action.byWord) }
            } else null
            withContext(Dispatchers.Main.immediate) {
                if (swipeDelete !== action) return@withContext
                if (range == null || !sameEditor() || editorBusy() || !selection.latest.rangeEquals(anchor)) {
                    cancelSwipeDelete()
                } else trackSwipeDelete(action, range, connection, ::sameEditor)
            }
        }
    }

    private fun trackSwipeDelete(
        action: KeyAction.SwipeDelete, range: SwipeDeleteRange,
        connection: InputConnection, sameEditor: () -> Boolean
    ) {
        val anchor = range.anchor
        var start = anchor
        fun current() = sameEditor() && composing.isEmpty() && selection.latest.rangeEquals(start, anchor)

        fun select(next: Int) {
            if (start == next || !current()) return
            if (runCatching { connection.setSelection(next, anchor) }.getOrDefault(false)) {
                start = next
                selection.predict(next, anchor)
            } else if (swipeDelete === action) cancelSwipeDelete()
        }

        fun confirm() {
            if (start >= anchor || !current()) return
            postRimeJob {
                if (!withContext(Dispatchers.Main.immediate) { current() }) return@postRimeJob
                val matches = isEmpty() && swipeRead { range.confirmed(connection, start) } == true
                withContext(Dispatchers.Main.immediate) {
                    if (!current()) return@withContext
                    if (matches && runCatching { connection.commitText("", 1) }.getOrDefault(false)) {
                        cursorEdit(deleting = true, deletionStart = start)
                        selection.predict(start)
                    } else select(anchor)
                }
            }
        }

        action.finish = { cancelled ->
            swipeDelete = null
            if (cancelled) select(anchor) else confirm()
        }
        action.ready(range.limit) { step -> select(range.start(step)) }
    }

    fun sendCombinationKeyEvents(
        keyEventCode: Int,
        alt: Boolean = false,
        ctrl: Boolean = false,
        shift: Boolean = false
    ) {
        var metaState = 0
        if (alt) metaState = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        if (ctrl) metaState = metaState or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        if (shift) metaState = metaState or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        val eventTime = SystemClock.uptimeMillis()
        if (alt) sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_ALT_LEFT)
        if (ctrl) sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_CTRL_LEFT)
        if (shift) sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_SHIFT_LEFT)
        sendDownKeyEvent(eventTime, keyEventCode, metaState)
        sendUpKeyEvent(eventTime, keyEventCode, metaState)
        if (shift) sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_SHIFT_LEFT)
        if (ctrl) sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_CTRL_LEFT)
        if (alt) sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_ALT_LEFT)
    }

    fun cancelSelection() {
        val lastSelection = selection.latest
        if (lastSelection.isEmpty()) return
        val end = lastSelection.end
        selection.predict(end)
        currentInputConnection?.setSelection(end, end)
    }

    private lateinit var lastKnownConfig: Configuration

    override fun onConfigurationChanged(newConfig: Configuration) {
        postRimeJob { reset() }
        /**
         * skip keyboard|keyboardHidden changes, because we have [inputDeviceMgr]
         * skip uiMode (system light/dark mode) changes, because we have [onThemeChangeListener]
         * to replace InputView(s) when needed
         * [android.inputmethodservice.InputMethodService.onConfigurationChanged] would call
         * resetStateForNewConfiguration() which calls initViews() causes InputView(s) to be replaced again
         * https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-15.0.0_r36/core/java/android/inputmethodservice/InputMethodService.java#1984
         */
        val f = ActivityInfo.CONFIG_KEYBOARD or
                ActivityInfo.CONFIG_KEYBOARD_HIDDEN or
                ActivityInfo.CONFIG_UI_MODE
        val diff = lastKnownConfig.diff(newConfig)
        Timber.d("onConfigurationChanged diff=$diff")
        /**
         * perform `super.onConfigurationChanged` only when `newConfig` diff fall outside "skipped" flags
         * we have to calculate the mask ourselves because nobody knows how `handledConfigChanges` works
         * https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-15.0.0_r36/core/java/android/inputmethodservice/InputMethodService.java#1876
         */
        if (diff and f != diff) {
            super.onConfigurationChanged(newConfig)
        }
        lastKnownConfig = Configuration(newConfig)
        refreshKeyboardResources()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        refreshKeyboardResources()
        highlightColor =
            styledColorOrDefault(android.R.attr.colorAccent, DefaultHighlightColor).alpha(0.4f)
        InputFeedbacks.syncSystemPrefs()
        HyperOsImeBridge.onKeyboardWindowShown(decorView)
        inputView?.requestApplyInsets()
        updateKeyboardBars()
    }

    override fun onCreateInputView(): View? {
        replaceInputViews(ThemeManager.keyboardTheme)
        // We will call `setInputView` by ourselves. This is fine.
        return null
    }

    override fun setInputView(view: View) {
        super.setInputView(view)
        // input method layout has not changed in 11 years:
        // https://android.googlesource.com/platform/frameworks/base/+/ae3349e1c34f7aceddc526cd11d9ac44951e97b6/core/res/res/layout/input_method.xml
        // expand inputArea to fullscreen
        (view.parent as? View)
            ?.updateLayoutParams<ViewGroup.LayoutParams> {
                height = ViewGroup.LayoutParams.MATCH_PARENT
            }
        /**
         * expand InputView to fullscreen, since [android.inputmethodservice.InputMethodService.setInputView]
         * would set InputView's height to [ViewGroup.LayoutParams.WRAP_CONTENT]
         */
        view.updateLayoutParams<ViewGroup.LayoutParams> {
            height = ViewGroup.LayoutParams.MATCH_PARENT
        }
    }

    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    private var inputViewLocation = intArrayOf(0, 0)

    override fun onComputeInsets(outInsets: Insets) {
        if (inputDeviceMgr.isVirtualKeyboard) {
            val input = inputView
            val panel = input?.keyboardView
            panel?.getLocationInWindow(inputViewLocation)
            outInsets.apply {
                val floating = input?.floating == true
                val top = inputViewLocation[1] + (input?.compositionInset ?: 0)
                contentTopInsets = if (floating || panel == null) decorView.height else top
                visibleTopInsets = contentTopInsets
                val bubble = input?.preeditTouchBounds()
                touchableRegion.setEmpty()
                val regions = input?.splitRegions.orEmpty()
                if (!floating && bubble == null && regions.isEmpty()) {
                    touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
                } else {
                    touchableInsets = Insets.TOUCHABLE_INSETS_REGION
                    if (floating && panel != null) {
                        // Leave the editor usable around the panel, including below it.
                        val x = inputViewLocation[0]
                        touchableRegion.set(x, top, x + panel.width, inputViewLocation[1] + panel.height)
                    } else if (regions.isNotEmpty() && panel != null) {
                        // The empty space between the two hands remains part of the host app.
                        val x = inputViewLocation[0]
                        val y = inputViewLocation[1]
                        for (region in regions) {
                            touchableRegion.op(x + region.left, maxOf(top, y + region.top),
                                x + region.right, y + region.bottom, android.graphics.Region.Op.UNION)
                        }
                        if (y + panel.height < decorView.height) {
                            touchableRegion.op(0, y + panel.height, decorView.width, decorView.height,
                                android.graphics.Region.Op.UNION)
                        }
                    } else {
                        touchableRegion.set(0, top, decorView.width, decorView.height)
                    }
                    if (bubble != null) touchableRegion.union(bubble)
                }
            }
        } else {
            val n = decorView.findViewById<View>(android.R.id.navigationBarBackground)?.height ?: 0
            val h = decorView.height - n
            outInsets.apply {
                contentTopInsets = h
                visibleTopInsets = h
                touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
            }
        }
    }

    // always show InputView since we delegate CandidatesView's visibility to it
    @SuppressLint("MissingSuperCall")
    override fun onEvaluateInputViewShown() = true

    fun superEvaluateInputViewShown() = super.onEvaluateInputViewShown()

    override fun onEvaluateFullscreenMode() = false

    private fun forwardKeyEvent(event: KeyEvent): Boolean {
        // reason to use a self increment index rather than timestamp:
        // KeyUp and KeyDown events actually can happen on the same time
        val timestamp = cachedKeyEventIndex++
        cachedKeyEvents.put(timestamp, event)
        val sym = KeySym.fromKeyEvent(event)
        if (sym != null) {
            val states = KeyStates.fromKeyEvent(event)
            val up = event.action == KeyEvent.ACTION_UP
            postRimeJob {
                sendKey(sym, states, event.scanCode, up, timestamp)
            }
            return true
        }
        Timber.d("Skipped key event")
        return false
    }

    private var panelBack = false

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        cancelSwipeDelete()
        if (keyCode == KeyEvent.KEYCODE_DEL) {
            val consumed = predictionBackspace.hardwareDown(
                event.downTime, event.repeatCount, event.hasNoModifiers(), ::dismissVisiblePrediction
            )
            if (consumed) return true
            freezeModelOrder()
        }
        if (keyCode == KeyEvent.KEYCODE_SPACE || keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) freezeModelOrder()
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.repeatCount == 0) panelBack = inputView?.closeOverlay() == true
            if (panelBack) return true
        }
        // request to show floating CandidatesView when pressing physical keyboard
        if (inputDeviceMgr.evaluateOnKeyDown(event, this)) {
            postRimeJob {
                focus(true)
            }
            forceShowSelf()
        }
        return forwardKeyEvent(event) || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DEL && predictionBackspace.hardwareUp(event.downTime)) return true
        if (keyCode == KeyEvent.KEYCODE_BACK && panelBack) {
            panelBack = false
            return true
        }
        return forwardKeyEvent(event) || super.onKeyUp(keyCode, event)
    }

    // Added in API level 14, deprecated in 29
    // it's needed because editors still use it even on API 36
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onViewClicked(focusChanged: Boolean) {
        super.onViewClicked(focusChanged)
        inputDeviceMgr.evaluateOnViewClicked(this)
    }

    @RequiresApi(34)
    override fun onUpdateEditorToolType(toolType: Int) {
        super.onUpdateEditorToolType(toolType)
        inputDeviceMgr.evaluateOnUpdateEditorToolType(toolType, this)
    }

    private var firstBindInput = true

    override fun onBindInput() {
        val uid = currentInputBinding?.uid ?: return
        val pkgName = pkgNameCache.forUid(uid)
        Timber.d("onBindInput")
        postRimeJob {
            // ensure InputContext has been created before focusing it
            activate(uid, pkgName)
        }
        if (firstBindInput) {
            firstBindInput = false
            // only use input method from subtype for the first `onBindInput`, because
            // 1. Rime has `ShareInputState` option, thus reading input method from subtype
            //    everytime would ruin `ShareInputState=Program`
            // 2. im from subtype should be read once, when user changes input method from other
            //    app to a subtype of ours via system input method picker (on 34+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val im = InputMethodUtil.currentSubtypeOrNull()
                    ?.let(SubtypeManager::inputMethodOf) ?: "rime"
                postRimeJob {
                    // The Android service owns subtype registration. Opening Rime settings
                    // independently must never change the system keyboard configuration.
                    SubtypeManager.syncWith(enabledIme())
                    activateIme(im)
                }
            }
        }
    }

    /**
     * When input method changes internally (eg. via language switch key or keyboard shortcut),
     * we want to notify system that subtype has changed (see [^1]), then ignore the incoming
     * [onCurrentInputMethodSubtypeChanged] callback.
     * Input method should only be changed when user changes subtype in system input method picker
     * manually.
     */
    private var skipNextSubtypeChange: String? = null

    override fun onCurrentInputMethodSubtypeChanged(newSubtype: InputMethodSubtype?) {
        if (newSubtype == null) return
        super.onCurrentInputMethodSubtypeChanged(newSubtype)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val im = SubtypeManager.inputMethodOf(newSubtype)
            Timber.d("Input method subtype changed")
            // don't change input method if this "subtype change" was our notify to system
            // see [^1]
            if (skipNextSubtypeChange == im) {
                skipNextSubtypeChange = null
                return
            }
            postRimeJob {
                activateIme(im)
            }
        }
    }

    override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
        // The system may reuse the same connection for a new field.
        swipeDelete?.finish = null
        cancelSwipeDelete()
        swipeDelete = null
        inputView?.findViewById<CustomGestureView>(R.id.button_backspace)?.cancelGestures()
        closeEditorMenus()
        if (!keepLiveDictation(attribute, restarting)) closeVoice()
        // update selection as soon as possible
        // sometimes when restarting input, onUpdateSelection happens before onStartInput, and
        // initialSel{Start,End} is outdated. but it's the client app's responsibility to send
        // right cursor position, try to workaround this would simply introduce more bugs.
        selection.resetTo(attribute.initialSelStart, attribute.initialSelEnd)
        resetComposingState()
        // Keep one transport for the whole editing session, including an active Rime composition.
        remoteInput = prefs.advanced.remoteInputCompatibility.getValue().appliesTo(attribute.packageName)
        val editorFlags = CapabilityFlags.fromEditorInfo(attribute)
        val flags = if (remoteInput) editorFlags.forRemoteInput() else editorFlags
        capabilityFlags = flags
        access = modelAccess(attribute, remoteInput)
        bindModelEditor(attribute)
        firstView = !restarting
        // EditorInfo may change between onStartInput and onStartInputView
        inputDeviceMgr.notifyOnStartInput(attribute)
        Timber.d("onStartInput: restarting=$restarting")
        val isNullType = attribute.isTypeNull()
        // wait until InputContext created/activated
        postRimeJob {
            if (restarting) {
                // when input restarts in the same editor, focus out to clear previous state
                focus(false)
                // try focus out before changing CapabilityFlags,
                // to avoid confusing state of different text fields
            }
            // EditorInfo can be different in onStartInput and onStartInputView,
            // especially in browsers
            setCapFlags(flags)
            // for hardware keyboard, focus to allow switching input methods before onStartInputView
            if (!isNullType) {
                focus(true)
            }
        }
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        PersonalTraining.beginInput(trainingInputOwner)
        if (!keepLiveDictation(info, restarting)) closeVoice()
        // Keep the stricter flags if the browser changed EditorInfo between callbacks.
        val stricter = modelAccess(info, remoteInput) < access
        if (stricter) {
            val flags = CapabilityFlags.fromEditorInfo(info)
            capabilityFlags = CapabilityFlags(capabilityFlags.flags or flags.flags)
            val updated = capabilityFlags
            postRimeJob { setCapFlags(updated) }
        }
        if (modelEditor == null || stricter) bindModelEditor(info)
        if (firstView && !restarting && access == ModelAccess.Context && !editorBusy()) initialCursorInfo = info
        firstView = false
        if (info.packageName != packageName && !KeyboardApplication.getInstance().isDirectBootMode) {
            lastModelAccess.value = access
        }
        if (refreshPending) replaceInputViews(ThemeManager.keyboardTheme)
        Timber.d("onStartInputView: restarting=$restarting")
        postRimeJob {
            focus(true)
        }
        predictAtRest()
        if (inputDeviceMgr.evaluateOnStartInputView(info, this)) {
            // because onStartInputView will always be called after onStartInput,
            // editorInfo and capFlags should be up-to-date
            inputView?.startInput(info, capabilityFlags, restarting)
            dictation?.editorReady()
            updateKeyboardBars()
        } else {
            if (currentInputConnection?.monitorCursorAnchor() != true) {
                if (!decorLocationUpdated) {
                    updateDecorLocation()
                }
                // anchor CandidatesView to bottom-left corner in case InputConnection does not
                // support monitoring CursorAnchorInfo
                candidatesView?.updateCursorAnchor(contentSize)
            }
            showStatusIcon(StatusIconMapping.fromEntry(rimeConnection.runImmediately { inputMethodEntryCached }))
        }
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        // onUpdateSelection can left behind when user types quickly enough, eg. long press backspace
        cursorUpdateIndex += 1
        learning.confirmedDeletion(oldSelStart, oldSelEnd, newSelStart, newSelEnd)?.let {
            if (currentInputStarted && access == ModelAccess.Context) undoLearning(it)
        }
        Timber.d("Selection changed")
        val deletion = predictionBackspace.cursorUpdate(oldSelStart, oldSelEnd, newSelStart, newSelEnd)
        val previousEditor = modelEditor
        firstView = false
        initialCursorInfo = null
        handleCursorUpdate(
            newSelStart,
            newSelEnd,
            candidatesStart,
            candidatesEnd,
            cursorUpdateIndex
        )
        if (newSelStart == newSelEnd && newSelStart >= 0 && candidatesStart < 0 &&
            (previousEditor !== modelEditor || pendingCursorMove)) {
            pendingCursorMove = false
            if (!deletion) predictAtRest()
        }
        inputView?.updateSelection(newSelStart, newSelEnd)
        if (newSelStart == newSelEnd) dictation?.editorReady()
    }

    private val contentSize = floatArrayOf(0f, 0f)
    private val decorLocation = floatArrayOf(0f, 0f)
    private val decorLocationInt = intArrayOf(0, 0)
    private var decorLocationUpdated = false

    private fun updateDecorLocation() {
        contentSize[0] = contentView.width.toFloat()
        contentSize[1] = contentView.height.toFloat()
        decorView.getLocationOnScreen(decorLocationInt)
        decorLocation[0] = decorLocationInt[0].toFloat()
        decorLocation[1] = decorLocationInt[1].toFloat()
        // contentSize and decorLocation can be completely wrong,
        // when measuring right after the very first onStartInputView() of an IMS' lifecycle
        if (contentSize[0] > 0 && contentSize[1] > 0) {
            decorLocationUpdated = true
        }
    }

    private val anchorPosition = floatArrayOf(0f, 0f, 0f, 0f)

    override fun onUpdateCursorAnchorInfo(info: CursorAnchorInfo) {
        val bounds = info.getCharacterBounds(0)
        if (bounds != null) {
            // anchor to start of composing span instead of insertion mark if available
            val horizontal =
                if (candidatesView?.layoutDirection == View.LAYOUT_DIRECTION_RTL) bounds.right else bounds.left
            anchorPosition[0] = horizontal
            anchorPosition[1] = bounds.bottom
            anchorPosition[2] = horizontal
            anchorPosition[3] = bounds.top
        } else {
            anchorPosition[0] = info.insertionMarkerHorizontal
            anchorPosition[1] = info.insertionMarkerBottom
            anchorPosition[2] = info.insertionMarkerHorizontal
            anchorPosition[3] = info.insertionMarkerTop
        }
        // avoid calling `decorView.getLocationOnScreen` repeatedly
        if (!decorLocationUpdated) {
            updateDecorLocation()
        }
        if (anchorPosition.any(Float::isNaN)) {
            // anchor candidates view to bottom-left corner in case CursorAnchorInfo is invalid
            candidatesView?.updateCursorAnchor(contentSize)
            return
        }
        // params of `Matrix.mapPoints` must be [x0, y0, x1, y1]
        info.matrix.mapPoints(anchorPosition)
        val (xOffset, yOffset) = decorLocation
        anchorPosition[0] -= xOffset
        anchorPosition[1] -= yOffset
        anchorPosition[2] -= xOffset
        anchorPosition[3] -= yOffset
        candidatesView?.updateCursorAnchor(anchorPosition, contentSize)
    }

    private fun handleCursorUpdate(
        newSelStart: Int,
        newSelEnd: Int,
        newComposingStart: Int,
        newComposingEnd: Int,
        updateIndex: Int
    ) {
        if (remoteInput) {
            // A remote client can echo a stale cursor while Rime is composing the next word.
            if (!selection.latest.rangeEquals(newSelStart, newSelEnd)) learning.reset()
            val selected = selection.latest.isNotEmpty()
            selection.resetTo(newSelStart, newSelEnd)
            if (selected != selection.latest.isNotEmpty()) bindModelEditor(currentInputEditorInfo)
            return
        }
        if (selection.consume(newSelStart, newSelEnd)) {
            // try restore composing range in case it was dropped by InputFilter
            // but only when prediction matches, since InputFilter can also change editor content
            // ref:
            // https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-15.0.0_r36/core/java/android/widget/Editor.java#2083
            // https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-15.0.0_r36/core/java/android/widget/TextView.java#7351
            if (newComposingStart == -1 && newComposingEnd == -1 && composing.isNotEmpty()) {
                currentInputConnection?.setComposingRegion(composing.start, composing.end)
            }
            return // do nothing if prediction matches
        } else {
            // cursor update can't match any prediction: it's treated as a user input
            selection.resetTo(newSelStart, newSelEnd)
            bindModelEditor(currentInputEditorInfo)
        }
        // skip selection range update, we only care about selection cursor (zero width) here
        if (newSelStart != newSelEnd) return
        // do reset if composing is empty && input panel is not empty
        if (composing.isEmpty()) {
            postRimeJob {
                if (!isEmpty()) {
                    Timber.d("handleCursorUpdate: reset")
                    reset()
                }
            }
            return
        }
        // check if cursor inside composing text
        if (composing.contains(newSelStart)) {
            if (ignoreSystemCursor) return
            // Rime cursor position is relative to client preedit (composing text)
            val position = newSelStart - composing.start
            // move Rime cursor when cursor position changed
            if (position != composingText.cursor) {
                // cursor in InvokeActionEvent counts by "UTF-8 characters"
                val codePointPosition = composingText.codePointCountUntil(position)
                postRimeJob {
                    if (updateIndex != cursorUpdateIndex) return@postRimeJob
                    Timber.d("Move Rime cursor")
                    moveCursor(codePointPosition)
                }
            }
        } else {
            Timber.d("handleCursorUpdate: focus out/in")
            resetComposingState()
            // cursor outside composing range, finish composing as-is
            currentInputConnection?.finishComposingText()
            // `rimeConnection.reset()` here would commit preedit after new cursor position
            // since we have `ClientUnfocusCommit`, focus out and in would do the trick
            postRimeJob {
                focusOutIn()
            }
        }
    }

    // because setComposingText(text, cursor) can only put cursor at end of composing,
    // sometimes onUpdateSelection would receive event with wrong cursor position.
    // those events need to be filtered.
    // because of https://android.googlesource.com/platform/frameworks/base.git/+/refs/tags/android-11.0.0_r45/core/java/android/view/inputmethod/BaseInputConnection.java#851
    // it's not possible to set cursor inside composing text
    private fun updateComposingText(text: FormattedText) {
        val ic = currentInputConnection ?: return
        val lastSelection = selection.latest
        ic.beginBatchEdit()
        if (composingText.spanEquals(text)) {
            // composing text content is up-to-date
            // update cursor only when it's not empty AND cursor position is valid
            if (text.length > 0 && text.cursor >= 0) {
                val p = text.cursor + composing.start
                if (p != lastSelection.start) {
                    Timber.d("Update Android selection")
                    ic.setSelection(p, p)
                    selection.predict(p)
                }
            }
        } else {
            // composing text content changed
            Timber.d("Update composing text")
            if (text.isEmpty()) {
                if (composing.isEmpty()) {
                    // do not reset saved selection range when incoming composing
                    // and saved composing range are both empty:
                    // composing.start is invalid when it's empty.
                    selection.predict(lastSelection.start)
                } else {
                    // clear composing text, put cursor at start of original composing
                    selection.predict(composing.start)
                    composing.clear()
                }
                ic.setComposingText("", 1)
            } else {
                val start = if (composing.isEmpty()) lastSelection.start else composing.start
                composing.update(start, start + text.length)
                // skip cursor reposition when:
                // - preedit cursor is at the end
                // - cursor position is invalid
                if (text.cursor == text.length || text.cursor < 0) {
                    selection.predict(composing.end)
                    ic.setComposingText(text.toSpannedString(highlightColor), 1)
                } else {
                    val p = text.cursor + composing.start
                    selection.predict(p)
                    ic.setComposingText(text.toSpannedString(highlightColor), 1)
                    ic.setSelection(p, p)
                }
            }
            Timber.d("Composing range updated")
        }
        composingText = text
        ic.endBatchEdit()
    }

    /**
     * Finish composing text and leave cursor position as-is.
     * Also updates internal composing state of [KeyboardService].
     */
    fun finishComposing() {
        val ic = currentInputConnection ?: return
        if (composing.isEmpty()) return
        composing.clear()
        composingText = FormattedText.Empty
        ic.finishComposingText()
    }

    @SuppressLint("RestrictedApi")
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        // ignore inline suggestion when disabled by user || using physical keyboard with floating candidates view
        if (!inlineSuggestions || !inputDeviceMgr.isVirtualKeyboard) return null
        val theme = ThemeManager.keyboardTheme
        val chipDrawable =
            if (theme.isDark) R.drawable.bkg_inline_suggestion_dark else R.drawable.bkg_inline_suggestion_light
        val chipBg = Icon.createWithResource(this, chipDrawable).setTint(theme.keyTextColor)
        val style = InlineSuggestionUi.newStyleBuilder()
            .setSingleIconChipStyle(
                ViewStyle.Builder()
                    .setBackgroundColor(Color.TRANSPARENT)
                    .setPadding(0, 0, 0, 0)
                    .build()
            )
            .setChipStyle(
                ViewStyle.Builder()
                    .setBackground(chipBg)
                    .setPadding(dp(10), 0, dp(10), 0)
                    .build()
            )
            .setTitleStyle(
                TextViewStyle.Builder()
                    .setLayoutMargin(dp(4), 0, dp(4), 0)
                    .setTextColor(theme.keyTextColor)
                    .setTextSize(14f)
                    .build()
            )
            .setSubtitleStyle(
                TextViewStyle.Builder()
                    .setTextColor(theme.altKeyTextColor)
                    .setTextSize(12f)
                    .build()
            )
            .setStartIconStyle(
                ImageViewStyle.Builder()
                    .setTintList(ColorStateList.valueOf(theme.altKeyTextColor))
                    .build()
            )
            .setEndIconStyle(
                ImageViewStyle.Builder()
                    .setTintList(ColorStateList.valueOf(theme.altKeyTextColor))
                    .build()
            )
            .build()
        val styleBundle = UiVersions.newStylesBuilder()
            .addStyle(style)
            .build()
        val spec = InlinePresentationSpec
            .Builder(Size(0, 0), Size(Int.MAX_VALUE, Int.MAX_VALUE))
            .setStyle(styleBundle)
            .build()
        return InlineSuggestionsRequest.Builder(listOf(spec))
            .setMaxSuggestionCount(InlineSuggestionsRequest.SUGGESTION_COUNT_UNLIMITED)
            .build()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        if (!inlineSuggestions || !inputDeviceMgr.isVirtualKeyboard) return false
        return inputView?.handleInlineSuggestions(response) == true
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        PersonalTraining.finishInput(trainingInputOwner)
        bindModelEditor(null)
        decorView.cancelPendingInputEvents()
        closeVoice()
        Timber.d("onFinishInputView: finishingInput=$finishingInput")
        decorLocationUpdated = false
        inputDeviceMgr.onFinishInputView()
        currentInputConnection?.apply {
            if (!remoteInput) finishComposingText()
            monitorCursorAnchor(false)
        }
        resetComposingState()
        postRimeJob {
            focusOutIn()
        }
        hideStatusIcon()
        closeEditorMenus()
    }

    override fun onFinishInput() {
        PersonalTraining.finishInput(trainingInputOwner)
        access = ModelAccess.Blocked
        bindModelEditor(null)
        decorView.cancelPendingInputEvents()
        closeVoice()
        Timber.d("onFinishInput")
        postRimeJob {
            focus(false)
        }
        capabilityFlags = CapabilityFlags.DefaultFlags
        remoteInput = false
    }

    override fun onUnbindInput() {
        PersonalTraining.finishInput(trainingInputOwner)
        access = ModelAccess.Blocked
        bindModelEditor(null)
        decorView.cancelPendingInputEvents()
        closeVoice()
        cachedKeyEvents.evictAll()
        cachedKeyEventIndex = 0
        cursorUpdateIndex = 0
        // currentInputBinding can be null on some devices under some special Multi-screen mode
        val uid = currentInputBinding?.uid ?: return
        Timber.d("onUnbindInput")
        postRimeJob {
            deactivate(uid)
        }
    }

    override fun onDestroy() {
        PersonalTraining.finishInput(trainingInputOwner)
        swipeEditor = null
        decorView.cancelPendingInputEvents()
        closeVoice()
        modelEditor?.invalidate()
        releaseModel()
        VoiceRuntime.release(Release.Destroy)
        closeEditorMenus()
        bottomShortcuts?.close()
        bottomShortcuts = null
        refreshPending = false
        decorView.removeCallbacks(refreshVisibleViews)
        recreateInputViewPrefs.forEach {
            it.unregisterOnChangeListener(recreateInputViewListener)
        }
        prefs.candidates.unregisterOnChangeListener(recreateCandidatesViewListener)
        ThemeManager.removeOnChangedListener(onThemeChangeListener)
        super.onDestroy()
        InputFeedbacks.releaseHaptics()
        // RimeEngine might be used in super.onDestroy()
        RimeDaemon.disconnect(javaClass.name)
    }

    private var showingDialog: Dialog? = null
    private var pickerRequest: Job? = null

    private fun closeEditorMenus() {
        closeLanguagePicker()
        pickerRequest?.cancel()
        pickerRequest = null
        showingDialog?.dismiss()
        inputView?.dismissCandidateActions()
        candidatesView?.dismissCandidateActions()
    }

    internal fun showKeyboardPicker() {
        val host = inputView ?: return
        val editor = currentInputEditorInfo ?: return
        pickerRequest?.cancel()
        pickerRequest = lifecycleScope.launch {
            val dialog = rimeConnection.runOnReady {
                InputMethodPickerDialog.build(this, this@KeyboardService, host.themedContext)
            }
            if (inputView === host && currentInputEditorInfo === editor && isInputViewShown && host.isShown) {
                showDialog(dialog)
            }
        }
    }

    fun showDialog(dialog: Dialog) {
        val imeToken = decorView.windowToken ?: return
        showingDialog?.dismiss()
        dialog.window?.also {
            it.attributes.apply {
                token = imeToken
                type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG
            }
            it.addFlags(
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_DIM_BEHIND
            )
            it.setDimAmount(styledFloat(android.R.attr.backgroundDimAmount))
        }
        dialog.setOnDismissListener {
            if (showingDialog === dialog) showingDialog = null
        }
        try {
            dialog.show()
            showingDialog = dialog
        } catch (_: WindowManager.BadTokenException) {
            // The editor can disappear between resolving its token and adding the window.
            Timber.w("Input window no longer accepts dialogs")
        }
    }

    @Suppress("ConstPropertyName")
    companion object {
        const val DefaultHighlightColor = 0x008577  // material_deep_teal_500
        const val DeleteSurroundingFlag = "ing.fuyaoskyrocket.keyboard.DELETE_SURROUNDING"
    }
}
