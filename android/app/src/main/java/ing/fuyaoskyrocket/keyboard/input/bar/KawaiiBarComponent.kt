/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.bar

import ing.fuyaoskyrocket.ui.motion.InputMotion
import ing.fuyaoskyrocket.keyboard.core.Action
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.input.status.StatusActions
import ing.fuyaoskyrocket.keyboard.input.clipboard.ClipboardPartsWindow
import ing.fuyaoskyrocket.keyboard.input.clipboard.PhrasesWindow
import ing.fuyaoskyrocket.keyboard.input.editorinfo.EditorInfoWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import ing.fuyaoskyrocket.keyboard.input.bar.ui.PanelReveal
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.window.ExpandedCandidateWindow

import android.os.Build
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.FrameLayout
import android.widget.ViewAnimator
import android.widget.inline.InlineContentView
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.lifecycle.lifecycleScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlag
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlags
import ing.fuyaoskyrocket.keyboard.core.RimeEvent.CandidateListEvent
import ing.fuyaoskyrocket.keyboard.data.clipboard.ClipboardManager
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardEntry
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardBarColor
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.bar.ExpandButtonStateMachine.State.ClickToAttachWindow
import ing.fuyaoskyrocket.keyboard.input.bar.ExpandButtonStateMachine.State.ClickToDetachWindow
import ing.fuyaoskyrocket.keyboard.input.bar.ExpandButtonStateMachine.State.Hidden
import ing.fuyaoskyrocket.keyboard.input.bar.KawaiiBarStateMachine.BooleanKey.CandidateEmpty
import ing.fuyaoskyrocket.keyboard.input.bar.KawaiiBarStateMachine.BooleanKey.PreeditEmpty
import ing.fuyaoskyrocket.keyboard.input.bar.KawaiiBarStateMachine.TransitionEvent.CandidatesUpdated
import ing.fuyaoskyrocket.keyboard.input.bar.KawaiiBarStateMachine.TransitionEvent.ExtendedWindowAttached
import ing.fuyaoskyrocket.keyboard.input.bar.KawaiiBarStateMachine.TransitionEvent.PreeditUpdated
import ing.fuyaoskyrocket.keyboard.input.bar.KawaiiBarStateMachine.TransitionEvent.WindowDetached
import ing.fuyaoskyrocket.keyboard.input.bar.ui.CandidateUi
import ing.fuyaoskyrocket.keyboard.input.bar.ui.IdleUi
import ing.fuyaoskyrocket.keyboard.input.bar.ui.canPullSettings
import ing.fuyaoskyrocket.keyboard.input.bar.ui.TitleUi
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcastReceiver
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.HorizontalCandidateComponent
import ing.fuyaoskyrocket.keyboard.input.clipboard.ClipboardWindow
import ing.fuyaoskyrocket.keyboard.input.dependency.UniqueViewComponent
import ing.fuyaoskyrocket.keyboard.input.dependency.context
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.editing.ConversionWindow
import ing.fuyaoskyrocket.keyboard.input.editing.TextEditingWindow
import ing.fuyaoskyrocket.keyboard.input.keyboard.CommonKeyActionListener
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.keyboard.pasteClipboardText
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyActionListener
import ing.fuyaoskyrocket.keyboard.input.keyboard.protectedEditor
import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow
import ing.fuyaoskyrocket.keyboard.input.popup.PopupComponent
import ing.fuyaoskyrocket.keyboard.input.status.StatusAreaWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.manager.must
import splitties.bitflags.hasFlag
import splitties.dimensions.dp
import splitties.views.backgroundColor
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent

class KawaiiBarComponent : UniqueViewComponent<KawaiiBarComponent, FrameLayout>(),
    InputBroadcastReceiver {

    private val context by manager.context()
    private val theme by manager.theme()
    private val service by manager.inputMethodService()
    private val labels by lazy { context.toolbarResources() }
    private val windowManager: InputWindowManager by manager.must()
    private val horizontalCandidate: HorizontalCandidateComponent by manager.must()
    private val commonKeyActionListener: CommonKeyActionListener by manager.must()
    private val popup: PopupComponent by manager.must()

    private val prefs = AppPrefs.getInstance()

    private val clipboardPrefs = prefs.clipboard
    private val clipboardSuggestionsEnabled
        get() = clipboardPrefs.clipboardListening.getValue() && clipboardPrefs.clipboardSuggestion.getValue()
    private val expandToolbarByDefault by prefs.keyboard.expandToolbarByDefault
    private val toolbarNumRowOnPassword by prefs.keyboard.toolbarNumRowOnPassword

    private var clipboardTimeoutJob: Job? = null

    private var freshClipboard: ClipboardEntry? = null
    private var isInlineSuggestionPresent: Boolean = false
    private var passwordField = false
    private var isKeyboardLayoutNumber: Boolean = false
    private val numberRowAvailable get() = passwordField && toolbarNumRowOnPassword && !isKeyboardLayoutNumber
    private var isToolbarManuallyToggled: Boolean = false

    private enum class NumberRowState { Auto, ForceShow, ForceHide }

    private var numberRowState = NumberRowState.Auto

    @Keep
    private val onClipboardUpdateListener =
        ClipboardManager.OnClipboardUpdateListener { entry ->
            service.lifecycleScope.launch {
                if (!clipboardSuggestionsEnabled || entry !== ClipboardManager.lastEntry) return@launch
                if (entry.text.isEmpty()) return@launch clearClipboardSuggestion()
                freshClipboard = entry
                showClipboardSuggestion(entry)
                launchClipboardTimeoutJob()
                evalIdleUiState()
            }
        }

    private fun showClipboardSuggestion(entry: ClipboardEntry) {
        fun consume() {
            ClipboardManager.consumeSuggestion(entry)
            if (freshClipboard === entry) clearClipboardSuggestion()
        }
        idleUi.clipboardUi.show(
            entry,
            maskSensitive = clipboardPrefs.clipboardMaskSensitive.getValue(),
            split = clipboardPrefs.clipboardSegmentation.getValue(),
            onSplit = { windowManager.attachWindow(ClipboardPartsWindow(entry, ::consume)) },
            onPaste = { token ->
                if (freshClipboard === entry && service.pasteClipboardText(token)) consume()
            },
            onEdit = { AppUtil.launchClipboardEdit(context, entry.id, true) }
        )
    }

    private fun clearClipboardSuggestion() {
        clipboardTimeoutJob?.cancel()
        clipboardTimeoutJob = null
        freshClipboard = null
        idleUi.clipboardUi.clear()
        evalIdleUiState()
    }

    @Keep
    private val onClipboardSuggestionUpdateListener =
        ManagedPreference.OnChangeListener<Boolean> { _, _ ->
            val entry = freshClipboard ?: return@OnChangeListener
            if (clipboardSuggestionsEnabled) showClipboardSuggestion(entry)
            else clearClipboardSuggestion()
        }

    @Keep
    private val onClipboardTimeoutUpdateListener =
        ManagedPreference.OnChangeListener<Int> { _, _ ->
            // renew timeout when clipboard suggestion is present
            if (freshClipboard != null) launchClipboardTimeoutJob()
        }

    private fun launchClipboardTimeoutJob() {
        clipboardTimeoutJob?.cancel()
        clipboardTimeoutJob = null
        val timeout = clipboardPrefs.clipboardItemTimeout.getValue() * 1000L
        // never transition to ClipboardTimedOut state when timeout < 0
        if (timeout < 0L) return
        if (timeout == 0L) return clearClipboardSuggestion()
        clipboardTimeoutJob = service.lifecycleScope.launch {
            delay(timeout)
            clearClipboardSuggestion()
        }
    }

    private fun evalIdleUiState(fromUser: Boolean = false) {
        val newState = when {
            numberRowState == NumberRowState.ForceShow -> IdleUi.State.NumberRow
            freshClipboard != null -> IdleUi.State.Clipboard
            isInlineSuggestionPresent -> IdleUi.State.InlineSuggestion
            numberRowAvailable && numberRowState != NumberRowState.ForceHide -> IdleUi.State.NumberRow
            !idleUi.buttonsUi.hasVisibleActions -> IdleUi.State.Empty
            /**
             * state matrix:
             *                               expandToolbarByDefault
             *                          |   \   |    true |   false
             * isToolbarManuallyToggled |  true |   Empty | Toolbar
             *                          | false | Toolbar |   Empty
             */
            expandToolbarByDefault == isToolbarManuallyToggled -> IdleUi.State.Empty
            else -> IdleUi.State.Toolbar
        }
        if (newState == idleUi.currentState) return
        idleUi.updateState(newState, fromUser)
    }

    private val hideKeyboardCallback = View.OnClickListener {
        service.requestHideSelf(0)
    }

    // Combined gesture: determine primary direction by comparing totalX and totalY.
    // - If horizontal is dominant and left, show number row (when allowed).
    // - If vertical is dominant and down, hide keyboard.
    private val swipeHideKeyboardCallback = CustomGestureView.OnGestureListener { v, e ->
        require(v is ToolButton)
        if (numberRowAvailable) {
            val dir = if (context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_LTR) 1 else -1
            // `e.x` and `e.y` are relative to the view's top-left corner
            val centerX = e.x - v.width / 2f
            val centerY = e.y - v.height / 2f

            val distance = hypot(centerX, centerY)
            // the button is ↓, so apply -90 degrees offset
            var angle = atan2(-centerX, centerY) * (180f / PI.toFloat())

            when (e.type) {
                CustomGestureView.GestureType.Move -> {
                    angle = if (angle in -45f..45f) {
                        angle.coerceIn(-10f, 10f)
                    } else abs(angle).coerceIn(90f - 10f, 90f + 10f) * dir
                    v.iconRotation = angle
                }
                CustomGestureView.GestureType.Up -> {
                    val handled = when (angle) {
                        in -45f..45f if distance > v.swipeThresholdX -> {
                            service.requestHideSelf(0)
                            true
                        }
                        !in -45f..45f if distance > v.swipeThresholdY -> {
                            v.iconRotation = 90f * dir
                            numberRowState = NumberRowState.ForceShow
                            evalIdleUiState(fromUser = true)
                            true
                        }
                        else -> false
                    }
                    v.iconRotation = 0f
                    return@OnGestureListener handled
                }
                else -> {}
            }
        }

        if (e.type == CustomGestureView.GestureType.Up && abs(e.totalY) > abs(e.totalX) && e.totalY > 0) {
            service.requestHideSelf(0)
            true
        } else false
    }

    private val statusActions by lazy { StatusActions(service) }
    private var refreshOptions: Job? = null

    private fun refreshPinnedOptions() {
        if (!idleUi.buttonsUi.needsSwitches) return
        refreshOptions?.cancel()
        refreshOptions = service.postRimeJob {
            val available = toolbarSwitches()
            withContext(Dispatchers.Main.immediate) {
                idleUi.updateSwitches(available)
                evalIdleUiState()
            }
        }
    }

    override fun onImeUpdate(ime: InputMethodEntry) = refreshPinnedOptions()
    override fun onStatusAreaUpdate(actions: Array<Action>) = refreshPinnedOptions()

    internal fun showLandscapeLayouts(anchor: View) = statusActions.landscapeLayouts(anchor)

    private fun performToolbarAction(action: ToolbarAction, anchor: View) {
        statusActions.dismiss()
        when (action) {
            ToolbarAction.Clipboard -> windowManager.attachWindow(ClipboardWindow())
            ToolbarAction.Convert -> ConversionWindow.open(service, windowManager)
            ToolbarAction.Edit -> windowManager.attachWindow(TextEditingWindow())
            ToolbarAction.Palette -> AppUtil.launchMainToThemeList(context)
            ToolbarAction.Settings -> AppUtil.launchMain(context)
            ToolbarAction.Status -> settingsReveal.open()
            ToolbarAction.Voice -> service.openVoiceInput()
            ToolbarAction.Phrases -> windowManager.attachWindow(PhrasesWindow())
            ToolbarAction.Rime -> AppUtil.launchMainToInputMethodList(context)
            ToolbarAction.Model -> statusActions.inputModes(anchor)
            ToolbarAction.Landscape -> showLandscapeLayouts(anchor)
            ToolbarAction.Ascii -> service.postRimeJob { toggleIme() }
            ToolbarAction.Inspector -> if (prefs.internal.editorInfoInspector.getValue())
                windowManager.attachWindow(EditorInfoWindow())
            ToolbarAction.Reload, ToolbarAction.Deploy, ToolbarAction.Sync -> statusActions.maintain(action)
            ToolbarAction.Emoji, ToolbarAction.Symbols, ToolbarAction.Emoticons -> {
                val picker = when (action) {
                    ToolbarAction.Emoji -> PickerWindow.Key.Emoji
                    ToolbarAction.Emoticons -> PickerWindow.Key.Emoticon
                    else -> PickerWindow.Key.Symbol
                }
                commonKeyActionListener.listener.onKeyAction(
                    KeyAction.PickerSwitchAction(picker), KeyActionListener.Source.Keyboard
                )
            }
            ToolbarAction.InputMethod -> commonKeyActionListener.listener.onKeyAction(
                KeyAction.ShowInputMethodPickerAction, KeyActionListener.Source.Keyboard
            )
            else -> statusActions.open(anchor, action)
        }
    }

    private val idleUi: IdleUi by lazy {
        IdleUi(context, theme, popup, commonKeyActionListener).apply {
            menuButton.setOnClickListener {
                if (!buttonsUi.hasVisibleActions) {
                    settingsReveal.open()
                    return@setOnClickListener
                }
                when (idleUi.currentState) {
                    IdleUi.State.Empty -> {
                        isToolbarManuallyToggled = !expandToolbarByDefault
                        evalIdleUiState(fromUser = true)
                    }
                    IdleUi.State.Toolbar -> {
                        isToolbarManuallyToggled = expandToolbarByDefault
                        evalIdleUiState(fromUser = true)
                    }
                    else -> {
                        isToolbarManuallyToggled = !expandToolbarByDefault
                        idleUi.updateState(IdleUi.State.Toolbar, fromUser = true)
                    }
                }
                // reset timeout timer (if present) when user switch layout
                if (clipboardTimeoutJob != null) {
                    launchClipboardTimeoutJob()
                }
            }
            menuButton.setOnLongClickListener {
                settingsReveal.open()
                true
            }
            ViewCompat.replaceAccessibilityAction(menuButton,
                AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                labels.getString(R.string.status_area)) { button, _ -> button.performLongClick() }
            hideKeyboardButton.apply {
                setOnClickListener(hideKeyboardCallback)
                swipeEnabled = true
                swipeThresholdY = dp(heightDp.toFloat())
                swipeThresholdX = swipeThresholdY
                onGestureListener = swipeHideKeyboardCallback
            }
            buttonsUi.onAction = ::performToolbarAction
            numberRow.apply {
                onCollapseListener = {
                    numberRowState = NumberRowState.ForceHide
                    evalIdleUiState(fromUser = true)
                }
            }
        }
    }

    private val candidateUi by lazy {
        CandidateUi(context, theme, horizontalCandidate.view).apply {
            // While composing the strip replaces the normal toolbar.
            expandButton.setOnLongClickListener { ConversionWindow.open(service, windowManager) }
        }
    }
    private val reveal by lazy {
        PanelReveal(windowManager, candidateUi) {
            horizontalCandidate.view.stopScroll()
            horizontalCandidate.refreshExpanded()
            if (horizontalCandidate.adapter.itemCount == 0 || candidateUi.expandButton.visibility != View.VISIBLE) null
            else ExpandedCandidateWindow()
        }
    }

    private val settingsHeader by lazy {
        CandidateUi(context, theme, null, prefs.keyboard.toolbarInset.getValue()).apply {
            root.visibility = View.INVISIBLE
            expandButton.visibility = View.VISIBLE
            expandButton.contentDescription = labels.getString(R.string.back_to_keyboard)
        }
    }

    private val settingsReveal: PanelReveal by lazy {
        PanelReveal(windowManager, settingsHeader, onHeaderFade = { amount ->
            pages.alpha = 1f - amount
            pages.importantForAccessibility = if (amount > 0f) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            settingsHeader.root.alpha = amount
            settingsHeader.root.visibility = if (amount == 0f) View.INVISIBLE else View.VISIBLE
        }) {
            statusActions.dismiss()
            StatusAreaWindow(::performToolbarAction, ::closeSettings)
        }.apply { bind() }
    }

    internal fun closeSettings() = settingsReveal.close()

    internal fun restoreSettings(scroll: android.os.Parcelable) {
        settingsReveal.open(animate = false)
        (windowManager.currentWindow as? StatusAreaWindow)?.restoreScroll(scroll)
    }

    internal fun releasePanels() {
        statusActions.dismiss()
        reveal.cancel()
        settingsReveal.cancel()
        if (reveal.expanded || settingsReveal.expanded) windowManager.attachWindow(KeyboardWindow)
    }

    private val titleUi by lazy {
        TitleUi(context, theme)
    }

    private val barStateMachine = KawaiiBarStateMachine.new {
        switchUiByState(it)
    }

    val expandButtonStateMachine = ExpandButtonStateMachine.new {
        when (it) {
            ClickToAttachWindow -> {
                setExpandButtonToAttach()
                setExpandButtonEnabled(true)
            }
            ClickToDetachWindow -> {
                setExpandButtonToDetach()
                setExpandButtonEnabled(true)
            }
            Hidden -> {
                setExpandButtonEnabled(false)
            }
        }
    }

    private fun setExpandButtonToAttach() {
        candidateUi.expandButton.contentDescription = labels.getString(R.string.expand_candidates_list)
    }

    private fun setExpandButtonToDetach() {
        candidateUi.expandButton.contentDescription = labels.getString(R.string.hide_candidates_list)
    }

    // should be used with setExpandButtonToAttach or setExpandButtonToDetach
    private fun setExpandButtonEnabled(enabled: Boolean) {
        if (enabled) reveal.bind() else reveal.cancel()
        candidateUi.expandButton.visibility = if (enabled) View.VISIBLE else View.INVISIBLE
    }

    internal var onBarChanged: (() -> Unit)? = null

    internal fun setSplitHand(hand: Int) {
        idleUi.idleBody.splitHand = hand
        candidateUi.splitHand = hand
        updateBarBackground()
    }

    private fun updateBarBackground() {
        pages.backgroundColor = if (idleUi.idleBody.splitHand > 0 || windowManager.currentWindow?.scrollsUnderTitle == true)
            android.graphics.Color.TRANSPARENT else theme.keyboardBarColor()
    }
    internal val showingCandidates get() = !settingsReveal.expanded && pages.displayedChild == KawaiiBarStateMachine.State.Candidate.ordinal
    internal val idle get() = !settingsReveal.expanded && pages.displayedChild == KawaiiBarStateMachine.State.Idle.ordinal

    private fun switchUiByState(state: KawaiiBarStateMachine.State) {
        val index = state.ordinal
        if (pages.displayedChild == index) return
        if (!settingsReveal.expanded) settingsReveal.cancel()
        val new = pages.getChildAt(index)
        if (new != titleUi.root) {
            updateBarBackground()
            titleUi.setReturnButtonOnClickListener { }
            titleUi.setTitle("")
            titleUi.removeExtension()
        }
        InputMotion.showBar(pages.currentView, new, expanding = new === idleUi.root,
            animate = KeyboardMotion.shouldAnimate() && pages.isLaidOut)
        pages.displayedChild = index
        onBarChanged?.invoke()
    }

    private val pages by lazy {
        ViewAnimator(context).apply {
            backgroundColor = theme.keyboardBarColor()
            val barHeight = context.dp(heightDp - 2)
            add(idleUi.root, lParams(matchParent, barHeight, Gravity.CENTER_VERTICAL))
            add(candidateUi.root, lParams(matchParent, barHeight, Gravity.CENTER_VERTICAL))
            add(titleUi.root, lParams(matchParent, barHeight, Gravity.CENTER_VERTICAL))
        }
    }

    override val view by lazy {
        FrameLayout(context).apply {
            addView(pages)
            addView(settingsHeader.root, FrameLayout.LayoutParams(matchParent, context.dp(heightDp - 2), Gravity.CENTER_VERTICAL))
            idleUi.idleBody.drag = settingsReveal.drag { downX ->
                val hide = idleUi.hideKeyboardButton
                idle && canPullSettings(idleUi.currentState, downX, hide.left, hide.right)
            }
        }
    }

    override fun onScopeSetupFinished(scope: DynamicScope) {
        ClipboardManager.lastEntry?.let {
            val now = System.currentTimeMillis()
            val clipboardTimeout = clipboardPrefs.clipboardItemTimeout.getValue() * 1000L
            if (now - it.timestamp < clipboardTimeout) {
                onClipboardUpdateListener.onUpdate(it)
            }
        }
        ClipboardManager.addOnUpdateListener(onClipboardUpdateListener)
        clipboardPrefs.clipboardListening.registerOnChangeListener(onClipboardSuggestionUpdateListener)
        clipboardPrefs.clipboardSuggestion.registerOnChangeListener(onClipboardSuggestionUpdateListener)
        clipboardPrefs.clipboardSegmentation.registerOnChangeListener(onClipboardSuggestionUpdateListener)
        clipboardPrefs.clipboardMaskSensitive.registerOnChangeListener(onClipboardSuggestionUpdateListener)
        clipboardPrefs.clipboardItemTimeout.registerOnChangeListener(onClipboardTimeoutUpdateListener)
    }

    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            idleUi.privateMode(info.imeOptions.hasFlag(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
        }
        statusActions.dismiss()
        refreshPinnedOptions()
        passwordField = capFlags.has(CapabilityFlag.Password)
        idleUi.setPasswordField(passwordField || capFlags.has(CapabilityFlag.Sensitive) || protectedEditor(info.inputType, info.imeOptions))
        isInlineSuggestionPresent = false
        numberRowState = NumberRowState.Auto
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            idleUi.inlineSuggestionsBar.clear()
        }
        evalIdleUiState()
    }

    override fun onPreeditEmptyStateUpdate(empty: Boolean) {
        if (empty) reveal.cancel()
        barStateMachine.push(PreeditUpdated, PreeditEmpty to empty)
    }

    override fun onCandidateUpdate(data: CandidateListEvent.Data) {
        reveal.cancel()
        barStateMachine.push(CandidatesUpdated, CandidateEmpty to data.candidates.isEmpty())
    }

    internal fun updateTitle(window: InputWindow, text: String) {
        if (windowManager.isAttached(window)) titleUi.setTitle(text)
    }

    override fun onWindowAttached(window: InputWindow) {
        updateBarBackground()
        if (window is StatusAreaWindow) onBarChanged?.invoke()
        if (window is InputWindow.ExtendedInputWindow<*>) {
            titleUi.setTitle(window.title)
            window.onCreateBarExtension()?.let { titleUi.addExtension(it, window.showTitle) }
            titleUi.setReturnButtonOnClickListener {
                windowManager.attachWindow(KeyboardWindow)
            }
            barStateMachine.push(ExtendedWindowAttached)
        }
    }

    override fun onWindowDetached(window: InputWindow) {
        if (window is ExpandedCandidateWindow) reveal.detached()
        if (window is StatusAreaWindow) {
            settingsReveal.detached()
            statusActions.dismiss()
            onBarChanged?.invoke()
        }
        barStateMachine.push(WindowDetached)
    }

    private val suggestionSize by lazy {
        Size(ViewGroup.LayoutParams.WRAP_CONTENT, context.dp(heightDp))
    }

    private val directExecutor by lazy {
        Executor { it.run() }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun handleInlineSuggestions(response: InlineSuggestionsResponse): Boolean {
        val suggestions = response.inlineSuggestions
        if (suggestions.isEmpty()) {
            isInlineSuggestionPresent = false
            evalIdleUiState()
            idleUi.inlineSuggestionsBar.clear()
            return true
        }
        var pinned: InlineSuggestion? = null
        val scrollable = mutableListOf<InlineSuggestion>()
        var extraPinnedCount = 0
        suggestions.forEach {
            if (it.info.isPinned) {
                if (pinned == null) {
                    pinned = it
                } else {
                    scrollable.add(extraPinnedCount++, it)
                }
            } else {
                scrollable.add(it)
            }
        }
        service.lifecycleScope.launch {
            idleUi.inlineSuggestionsBar.setPinnedView(
                pinned?.let { inflateInlineContentView(it) }
            )
        }
        service.lifecycleScope.launch {
            val views = scrollable.map { s ->
                service.lifecycleScope.async {
                    inflateInlineContentView(s)
                }
            }.awaitAll()
            idleUi.inlineSuggestionsBar.setScrollableViews(views)
        }
        isInlineSuggestionPresent = true
        evalIdleUiState()
        return true
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun inflateInlineContentView(suggestion: InlineSuggestion): InlineContentView? {
        return suspendCancellableCoroutine { c ->
            // callback view might be null
            suggestion.inflate(context, suggestionSize, directExecutor) { v ->
                c.resume(v)
            }
        }
    }

    companion object {
        val heightDp get() = AppPrefs.getInstance().keyboard.barHeight.getValue().coerceIn(36, 64)
    }

    fun onKeyboardLayoutSwitched(isNumber: Boolean) {
        isKeyboardLayoutNumber = isNumber
        evalIdleUiState()
    }

}
