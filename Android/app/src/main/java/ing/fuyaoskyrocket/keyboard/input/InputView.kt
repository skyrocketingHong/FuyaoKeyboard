/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import ing.fuyaoskyrocket.keyboard.input.keyboard.protectedEditor
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlag

import org.mechdancer.dependency.plusAssign

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.FrameLayout
import android.widget.LinearLayout
import ing.fuyaoskyrocket.keyboard.input.voice.KeyboardDictation
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.view.doOnLayout
import androidx.core.view.updateLayoutParams
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlags
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.daemon.RimeConnection
import ing.fuyaoskyrocket.keyboard.data.InputFeedbacks
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceProvider
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge
import ing.fuyaoskyrocket.keyboard.input.bar.KawaiiBarComponent
import ing.fuyaoskyrocket.keyboard.input.clipboard.TextCardMenu
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcaster
import ing.fuyaoskyrocket.keyboard.input.broadcast.PreeditEmptyStateComponent
import ing.fuyaoskyrocket.keyboard.input.broadcast.ReturnKeyDrawableComponent
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.HorizontalCandidateComponent
import ing.fuyaoskyrocket.keyboard.input.keyboard.CommonKeyActionListener
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyActionListener
import ing.fuyaoskyrocket.keyboard.input.keyboard.LangSwitchBehavior
import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow
import ing.fuyaoskyrocket.keyboard.input.keyboard.LandscapeLayout
import ing.fuyaoskyrocket.keyboard.input.keyboard.landscapeLayout
import ing.fuyaoskyrocket.keyboard.input.keyboard.splitKeyboardBands
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardSize
import ing.fuyaoskyrocket.keyboard.input.keyboard.keyboardSize
import ing.fuyaoskyrocket.keyboard.input.picker.emojiPicker
import ing.fuyaoskyrocket.keyboard.input.picker.emoticonPicker
import ing.fuyaoskyrocket.keyboard.input.picker.symbolPicker
import ing.fuyaoskyrocket.keyboard.input.popup.PopupComponent
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditComponent
import ing.fuyaoskyrocket.keyboard.input.status.StatusAreaWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import ing.fuyaoskyrocket.keyboard.input.voice.VoiceInputWindow
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.manager.wrapToUniqueComponent
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.endToStartOf
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.startToEndOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent

@SuppressLint("ViewConstructor")
class InputView(
    service: KeyboardService,
    rimeConnection: RimeConnection,
    theme: Theme
) : BaseInputView(service, rimeConnection, theme) {

    private val keyboardLayout = context.landscapeLayout()
    private val panelEffects = context.panelEffects()
    private var splitShape: SplitPanelShape? = null
    private var splitWidth = 0
    private var splitHeight = 0
    internal var splitRegions: List<PanelRegion> = emptyList()
        private set
    internal val floating get() = panelEffects.floating
    private val panelMaterial: HyperPanelMaterial?
    private var dispatchedBottomBarInset = 0
    private var bottomBarInset = 0
    private var safeSideInset = 0
    private var appliedSidePadding = -1
    private val windowLocation = IntArray(2)
    private val bottomBackdrop: KeyboardBottomBackdrop
    internal val panelBackdrop get() = bottomBackdrop.panel
    internal val panelDock get() = if (floating) null else dock?.panelSlot
    internal val navigationInset get() = navigationBarSpace.height

    private val placeholderOnClickListener = OnClickListener { }

    // use clickable view as padding, so MotionEvent can be split to padding view and keyboard view
    private val leftPaddingSpace = view(::View) {
        setOnClickListener(placeholderOnClickListener)
    }
    private val rightPaddingSpace = view(::View) {
        setOnClickListener(placeholderOnClickListener)
    }
    private val bottomPaddingSpace = view(::FrameLayout) {
        setOnClickListener(placeholderOnClickListener)
    }
    private val navigationBarSpace = view(::View) {
        visibility = GONE
    }

    private val scope = DynamicScope()
    private val broadcaster = InputBroadcaster()
    private val popup = PopupComponent()
    private val returnKeyDrawable = ReturnKeyDrawableComponent()
    private val preeditEmptyState = PreeditEmptyStateComponent()
    private val preedit = PreeditComponent()
    private val commonKeyActionListener = CommonKeyActionListener()
    private val windowManager = InputWindowManager(context.dp(KawaiiBarComponent.heightDp))
    internal val cardMenu = TextCardMenu(context, windowManager.barHeightPx)
    private val kawaiiBar = KawaiiBarComponent()
    private val horizontalCandidate = HorizontalCandidateComponent()
    private val keyboardWindow = KeyboardWindow()
    private val voiceWindow = VoiceInputWindow()
    private val symbolPicker = symbolPicker()
    private val emojiPicker = emojiPicker()
    private val emoticonPicker = emoticonPicker()

    private fun setupScope() {
        scope += this@InputView.wrapToUniqueComponent()
        scope += service.wrapToUniqueComponent()
        scope += rimeConnection.wrapToUniqueComponent()
        scope += theme.wrapToUniqueComponent()
        scope += themedContext.wrapToUniqueComponent()
        scope += broadcaster
        scope += popup
        scope += returnKeyDrawable
        scope += preeditEmptyState
        scope += preedit
        scope += commonKeyActionListener
        scope += windowManager
        scope += kawaiiBar
        scope += horizontalCandidate
        broadcaster.onScopeSetupFinished(scope)
    }

    private val keyboardPrefs = AppPrefs.getInstance().keyboard

    private val dock = if (floating || keyboardPrefs.customDock.getValue()) KeyboardDock(context, theme, service) else null
    private val placement = dock?.takeUnless { floating }?.let { DockPlacement(this, bottomPaddingSpace, it) }
    private val floatingKeyboard: FloatingKeyboard?
    private val focusChangeResetKeyboard by keyboardPrefs.focusChangeResetKeyboard

    private val advancedPrefs = AppPrefs.getInstance().advanced
    private lateinit var size: KeyboardSize
    private val keyboardSizePrefs = with(keyboardPrefs) {
        listOf(
            keyboardHeightPercent, keyboardHeightPercentLandscape, floatingWidth, advancedPrefs.keyboardHeightPercentBase,
            keyboardSidePadding, keyboardSidePaddingLandscape, keyboardBottomPadding, keyboardBottomPaddingLandscape,
            ignoreSystemWindowInsets, ignoreSystemWindowInsetsLandscape, bottomInsetOffset, bottomInsetOffsetLandscape
        )
    }

    @Keep
    private val onKeyboardSizeChangeListener = ManagedPreferenceProvider.OnChangeListener { key ->
        if (keyboardSizePrefs.any { it.key == key }) {
            updateKeyboardSize()
        }
    }

    val keyboardView: View
    private val topRow = view(::LinearLayout) {
        orientation = LinearLayout.HORIZONTAL
        // Baseline probes measure weighted children with unbounded width, including the toolbar.
        isBaselineAligned = false
    }
    private var dictation: KeyboardDictation? = null

    internal fun showDictation(next: KeyboardDictation?) {
        showPanelRecording(next != null && !next.hold)
        dictation?.let { topRow.removeView(it.bar) }
        dictation = next
        next?.let { topRow.addView(it.bar, LinearLayout.LayoutParams(0, matchParent, 1f)) }
        updateBar()
    }

    private fun updateBar() {
        val compact = !kawaiiBar.idle
        kawaiiBar.view.visibility = if (dictation == null || compact) VISIBLE else GONE
        dictation?.compact(compact)
    }

    internal fun ensureKeysForVoice() {
        if (!windowManager.isAttached(keyboardWindow)) windowManager.attachWindow(KeyboardWindow)
    }

    /** Integrated preedit grows above the fixed candidate bar without resizing the host editor. */
    internal fun preeditTouchBounds() = preedit.touchBounds()
    internal val compositionInset get() = if (preedit.style.integrated) topRow.top else 0

    init {
        // MUST call before any operation
        setupScope()

        // make sure KeyboardWindow's view has been created before it receives any broadcast
        windowManager.addEssentialWindow(keyboardWindow, createView = true)
        windowManager.addEssentialWindow(symbolPicker)
        windowManager.addEssentialWindow(emojiPicker)
        windowManager.addEssentialWindow(emoticonPicker)
        // show KeyboardWindow by default
        windowManager.attachWindow(KeyboardWindow)

        broadcaster.onImeUpdate(rimeConnection.runImmediately { inputMethodEntryCached })

        val panel = view(::FrameLayout) {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(context.keyboardPanelLayer(theme, effects = panelEffects))
            addView(windowManager.dockExtension)
        }
        bottomBackdrop = KeyboardBottomBackdrop(this, panel)
        if (preedit.style.integrated) {
            panel.clipKeyboardPanel(panelEffects)
            preedit.onReveal = ::revealPanel
            panel.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> revealPanel(preedit.reveal) }
        }
        panelMaterial = if (panelEffects.transparent || preedit.style.localBlurDp > 0) {
            HyperPanelMaterial(panel, panelEffects, preedit::enableBlur)
        } else null

        keyboardView = constraintLayout {
            // allow MotionEvent to be delivered to keyboard while pressing on padding views.
            // although it should be default for apps targeting Honeycomb (3.0, API 11) and higher,
            // but it's not the case on some devices ... just set it here
            isMotionEventSplittingEnabled = true
            clipKeyboardPanel(panelEffects)
            add(panel, lParams {
                centerVertically()
                centerHorizontally()
            })
            if (preedit.style.integrated) add(preedit.view, lParams(matchParent, wrapContent) {
                topOfParent()
                centerHorizontally()
            })
            topRow.addView(kawaiiBar.view, LinearLayout.LayoutParams(0, matchParent, 2f))
            kawaiiBar.onBarChanged = ::updateBar
            add(topRow, lParams(matchParent, windowManager.barHeightPx) {
                if (preedit.style.integrated) below(preedit.view) else topOfParent()
                centerHorizontally()
            })
            add(leftPaddingSpace, lParams {
                below(topRow)
                startOfParent()
                above(navigationBarSpace)
            })
            add(rightPaddingSpace, lParams {
                below(topRow)
                endOfParent()
                above(navigationBarSpace)
            })
            add(windowManager.view, lParams {
                topToTop = topRow.id
                bottomOfParent()
                startToEndOf(leftPaddingSpace)
                endToStartOf(rightPaddingSpace)
            })
            // Scrolling panels continue under the header. The header owns touches in its band.
            topRow.bringToFront()
            topRow.isClickable = true
            topRow.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            add(cardMenu, lParams {
                topToTop = topRow.id
                above(bottomPaddingSpace)
                startToEndOf(leftPaddingSpace)
                endToStartOf(rightPaddingSpace)
            })
            add(bottomPaddingSpace, lParams {
                startToEndOf(leftPaddingSpace)
                endToStartOf(rightPaddingSpace)
                above(navigationBarSpace)
            })
            add(navigationBarSpace, lParams(matchParent, 0) {
                bottomOfParent()
            })
        }
        updateKeyboardSize()

        floatingKeyboard = dock?.handle?.let { handle ->
            handle.setOnClickListener {
                InputFeedbacks.hapticFeedback(it)
                kawaiiBar.showLandscapeLayouts(it)
            }
            FloatingKeyboard(this, handle, preedit.view, preedit.style.integrated, windowManager) {
                popup.dismissAll()
                dismissCandidateActions()
            }
        }
        if (!preedit.style.integrated) add(preedit.view, lParams(0, wrapContent) {
            above(keyboardView)
            startToStart = keyboardView.id
            endToEnd = keyboardView.id
        })
        add(keyboardView, lParams(size.floatingWidthPx, wrapContent) {
            centerHorizontally()
            bottomOfParent()
        })
        add(popup.root, lParams(matchParent, matchParent) {
            centerVertically()
            centerHorizontally()
        })

        keyboardPrefs.registerOnChangeListener(onKeyboardSizeChangeListener)
        advancedPrefs.registerOnChangeListener(onKeyboardSizeChangeListener)
    }

    private fun updateKeyboardSize() {
        size = context.keyboardSize()
        if (dock != null && dock.parent == null && (floating || !HyperOsImeBridge.hasVendorBottomArea)) {
            bottomPaddingSpace.addView(dock, FrameLayout.LayoutParams(-1, dock.rowHeight, android.view.Gravity.BOTTOM))
        }
        bottomPaddingSpace.updateLayoutParams {
            height = size.bottomPaddingPx + (dock?.takeIf { it.parent === bottomPaddingSpace }?.rowHeight ?: 0)
        }
        windowManager.resize(size.heightPx, bottomPaddingSpace.layoutParams.height + bottomBarInset)
        updateSidePadding()
    }

    private fun updateSidePadding() {
        // Only the keys and controls need safe edges. The background always spans the panel.
        val sidePadding = maxOf(size.sidePaddingPx, safeSideInset)
        if (sidePadding == appliedSidePadding) return
        appliedSidePadding = sidePadding
        for (space in listOf(leftPaddingSpace, rightPaddingSpace)) {
            space.visibility = if (sidePadding > 0) VISIBLE else GONE
            space.updateLayoutParams { width = sidePadding }
        }
        updateHeaderInsets()
    }

    private fun updateHeaderInsets() {
        // Keep toolbar icons inside the continuous top corners at large radii.
        val split = splitShape
        val side = appliedSidePadding
        val barInset = if (split == null) maxOf(side, panelEffects.toolbarInsetPx) else side
        val preeditInset = if (preedit.style.integrated) barInset else side
        val hand = if (split == null) 0 else splitKeyboardBands(
            (keyboardView.width - 2 * side).coerceAtLeast(0), resources.displayMetrics.density, split.numbers
        ).hand
        val end = if (hand > 0) keyboardView.width - side - hand else preeditInset
        preedit.view.setPaddingRelative(preeditInset, 0, end, 0)
        topRow.setPadding(barInset, 0, barInset, 0)
        if (keyboardLayout.split) kawaiiBar.setSplitHand(hand)
    }

    /** Only key rows are split. Lists, pickers, dictation and staged reveals need the full viewport. */
    private fun syncSplitPanel() {
        if (!keyboardLayout.split) return
        val split = if (windowManager.isAttached(keyboardWindow) && !windowManager.revealing && dictation == null) {
            SplitPanelShape(appliedSidePadding, topRow.bottom, topRow.bottom + windowManager.bodyHeight,
                keyboardLayout == LandscapeLayout.SplitNumbers)
        } else null
        if (splitShape == split && splitWidth == keyboardView.width && splitHeight == keyboardView.height) return
        splitWidth = keyboardView.width
        splitHeight = keyboardView.height
        splitShape = split
        keyboardView.clipKeyboardPanel(panelEffects, split)
        panelBackdrop.clipKeyboardPanel(panelEffects, split)
        panelMaterial?.setSplitShape(split)
        splitRegions = if (split == null) emptyList() else panelRegions(
            splitWidth, splitHeight, resources.displayMetrics.density, panelEffects.cornerPx, false, split
        )
        updateHeaderInsets()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        dispatchedBottomBarInset = getNavBarBottomInset(insets)
        updatePanelInsets()
        return insets
    }

    private fun revealPanel(progress: Float) {
        // The number pad and shared dock have fixed lower edges. Move only the preedit text
        // on split keyboards and keep the projected list flush with the physical keyboard.
        bottomBackdrop.reveal(topRow.top, if (splitShape == null) progress else 1f)
        windowManager.dockExtension.translationY = -panelBackdrop.translationY
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        updatePanelInsets()
        syncSplitPanel()
        if (preedit.style.integrated) revealPanel(preedit.reveal)
        HyperOsImeBridge.recordInputView(keyboardView.height, navigationBarSpace.height, bottomBackdrop.height)
    }

    private fun updatePanelInsets() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val windowInset = rootWindowInsets?.let(::getNavBarBottomInset) ?: dispatchedBottomBarInset
        val navigation = maxOf(windowInset, dispatchedBottomBarInset)
        if (floatingKeyboard != null) {
            if (width > 0 && height > 0) floatingKeyboard.layout(size, bottomPaddingSpace.layoutParams.height, navigation)
            return
        }
        // Measure in the IME's own coordinates. Screen bounds can include areas the IME
        // cannot draw into (multi-window, vendor controls outside the window).
        val gap = if (height > 0 && width > 0) {
            getLocationInWindow(windowLocation)
            safeSideInset = rootWindowInsets?.keyboardSideInset(windowLocation[0], rootView.width - windowLocation[0] - width) ?: 0
            updateSidePadding()
            (rootView.height - windowLocation[1] - height).coerceAtLeast(0)
        } else 0
        val remaining = remainingBottomBarInset(
            dispatchedBottomBarInset, windowInset, gap, landscape,
            size.avoidBottomBar, size.bottomInsetOffsetPx
        )
        // MIUI may reserve a separate control row above the gesture inset. Only draw
        // where this IME window actually extends below our docked keyboard.
        val vendorLimit = if (gap > navigation && HyperOsImeBridge.hasVendorBottomArea) keyboardView.height else 0
        val outside = bottomBackdropHeight(navigation, gap, vendorLimit)
        bottomBackdrop.update(outside)
        placement?.update(gap, navigation, size.bottomPaddingPx)
        // HyperOS can move the dock between the local spacer and its own controls after layout.
        windowManager.resize(size.heightPx, bottomPaddingSpace.layoutParams.height + remaining, outside)
        if (remaining != bottomBarInset) {
            bottomBarInset = remaining
            navigationBarSpace.visibility = if (remaining > 0) INVISIBLE else GONE
            navigationBarSpace.updateLayoutParams { height = remaining }
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        val panel = panelMaterial
        if (isVisible) bottomBackdrop.show()
        if (!isVisible) {
            placement?.detach()
            kawaiiBar.releasePanels()
            closePickerOverlay()
            closeVoiceInput()
            popup.dismissAll()
            panel?.hide()
            bottomBackdrop.detach()
        } else {
            if (!panelEffects.transparent) HyperOsImeBridge.recordAppliedMaterial(HyperOsImeBridge.MaterialLevel.None)
            if (panel != null) service.window?.window?.let(panel::show)
        }
        if (isVisible) requestApplyInsets()
    }

    internal val emojiSearchInput get() = emojiPicker.searchInput

    internal fun floatingEmoji(hold: LangSwitchBehavior?) {
        if (hold != null) emojiSearchInput?.let { it.toggle(); return }
        if (hold == null && windowManager.isAttached(emojiPicker)) {
            returnToKeys()
            return
        }
        val action = when (hold) {
            null -> KeyAction.PickerSwitchAction(PickerWindow.Key.Emoji)
            LangSwitchBehavior.ToggleActivate -> KeyAction.ToggleAscii
            LangSwitchBehavior.NextInputMethodApp -> KeyAction.LangSwitchAction
        }
        commonKeyActionListener.listener.onKeyAction(action, KeyActionListener.Source.Keyboard)
    }

    internal fun closeOverlay() = closePickerOverlay() || kawaiiBar.closeSettings()

    private fun closePickerOverlay() = cardMenu.dismiss() || emojiPicker.closeOverlay() || symbolPicker.closeOverlay()

    internal fun returnToKeys() {
        closePickerOverlay()
        popup.dismissAll()
        kawaiiBar.releasePanels()
        if (!windowManager.isAttached(keyboardWindow)) windowManager.attachWindow(KeyboardWindow)
        keyboardWindow.useProfileLayout()
    }

    internal fun closeVoiceInput() {
        dictation?.cancel()
        if (windowManager.isAttached(voiceWindow)) windowManager.attachWindow(KeyboardWindow)
    }

    internal fun openVoiceInput() {
        if (!windowManager.isAttached(voiceWindow)) {
            popup.dismissAll()
            windowManager.attachWindow(voiceWindow)
        }
    }

    internal fun showPanelRecording(listening: Boolean) {
        dock?.recording(listening)
        keyboardWindow.recording(listening)
    }

    internal fun stopPanelRecording() =
        windowManager.isAttached(voiceWindow) && voiceWindow.stopFromDock()

    internal fun mainKeyState() = keyboardWindow.keyState()

    internal fun settingsScroll() = (windowManager.currentWindow as? StatusAreaWindow)?.settingsScroll()

    internal fun refreshKeys(
        info: EditorInfo, flags: CapabilityFlags, saved: KeyboardWindow.KeyState?, settingsScroll: android.os.Parcelable?
    ) {
        startInput(info, flags, restarting = true)
        if (saved != null) keyboardWindow.restoreKeys(saved)
        if (settingsScroll != null) doOnLayout {
            if (isShown && handleEvents && service.currentInputEditorInfo === info && windowManager.isAttached(keyboardWindow)) {
                kawaiiBar.restoreSettings(settingsScroll)
            }
        }
    }

    /** Called when [InputView] is about to show or restart. Do not carry voice UI into another editor. */
    fun startInput(info: EditorInfo, capFlags: CapabilityFlags, restarting: Boolean = false) {
        closePickerOverlay()
        val restricted = protectedEditor(info.inputType, info.imeOptions) ||
            capFlags.has(CapabilityFlag.Password) || capFlags.has(CapabilityFlag.Sensitive)
        dock?.setRestricted(restricted)
        keyboardWindow.setRestricted(restricted)
        broadcaster.onStartInput(info, capFlags)
        returnKeyDrawable.updateDrawableOnEditorInfo(info)
        if (focusChangeResetKeyboard || !restarting || windowManager.isAttached(voiceWindow)) {
            windowManager.attachWindow(KeyboardWindow)
        }
    }

    override fun onStartHandleRimeEvent() {
        val inputPanelData = rimeConnection.runImmediately { inputPanelCached }
        val inputMethodEntry = rimeConnection.runImmediately { inputMethodEntryCached }
        val statusAreaActions = rimeConnection.runImmediately { statusAreaActionsCached }
        arrayOf(
            RimeEvent.InputPanelEvent(inputPanelData),
            RimeEvent.IMChangeEvent(inputMethodEntry),
            RimeEvent.StatusAreaEvent(
                RimeEvent.StatusAreaEvent.Data(statusAreaActions, inputMethodEntry)
            )
        ).forEach { handleRimeEvent(it) }
    }

    override val showingCandidates get() = preeditEmptyState.isEmpty && kawaiiBar.showingCandidates

    override fun handleRimeEvent(it: RimeEvent<*>) {
        when (it) {
            is RimeEvent.CandidateListEvent -> {
                predictionId = it.predictionId
                dismissCandidateActions()
                broadcaster.onCandidateUpdate(it.data)
            }
            is RimeEvent.ClientPreeditEvent -> {
                preeditEmptyState.updatePreeditEmptyState(clientPreedit = it.data)
                broadcaster.onClientPreeditUpdate(it.data)
            }
            is RimeEvent.InputPanelEvent -> {
                preeditEmptyState.updatePreeditEmptyState(preedit = it.data.preedit)
                broadcaster.onInputPanelUpdate(it.data)
            }
            is RimeEvent.IMChangeEvent -> {
                broadcaster.onImeUpdate(it.data)
            }
            is RimeEvent.StatusAreaEvent -> {
                broadcaster.onStatusAreaUpdate(it.data.actions)
            }
            else -> {}
        }
    }

    fun updateSelection(start: Int, end: Int) {
        broadcaster.onSelectionUpdate(start, end)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun handleInlineSuggestions(response: InlineSuggestionsResponse): Boolean {
        return kawaiiBar.handleInlineSuggestions(response)
    }

    override fun onDetachedFromWindow() {
        placement?.detach()
        closePickerOverlay()
        kawaiiBar.releasePanels()
        closeVoiceInput()
        popup.dismissAll()
        panelMaterial?.hide()
        bottomBackdrop.detach()
        advancedPrefs.unregisterOnChangeListener(onKeyboardSizeChangeListener)
        keyboardPrefs.unregisterOnChangeListener(onKeyboardSizeChangeListener)
        // clear DynamicScope, implies that InputView should not be attached again after detached.
        scope.clear()
        super.onDetachedFromWindow()
    }

}

/** Reserve only the part of the window inset that still lies inside the input view. */
internal fun remainingBottomBarInset(
    viewInset: Int,
    windowInset: Int,
    spaceBelowView: Int,
    landscape: Boolean = false,
    avoidBottomBar: Boolean = true,
    offsetPx: Int = 0,
): Int {
    if (!avoidBottomBar) return 0
    val clearance = spaceBelowView.coerceAtLeast(0)
    // When the panel reaches the bottom edge, a consumed inset cannot have moved
    // the keys above the handle. Protect the root gesture strip in either orientation.
    val remaining = if (landscape || clearance == 0) (maxOf(viewInset, windowInset) - clearance).coerceAtLeast(0)
    else minOf(viewInset, (windowInset - clearance).coerceAtLeast(0))
    // The adjustment applies only to our own spacer, never to system-owned buttons or the backdrop.
    return (remaining + offsetPx).coerceAtLeast(0)
}
