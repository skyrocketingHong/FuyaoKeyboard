/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import org.mechdancer.dependency.plusAssign

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.FrameLayout
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.view.updateLayoutParams
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlags
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.daemon.RimeConnection
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceProvider
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge
import ing.fuyaoskyrocket.keyboard.input.bar.KawaiiBarComponent
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcaster
import ing.fuyaoskyrocket.keyboard.input.broadcast.PreeditEmptyStateComponent
import ing.fuyaoskyrocket.keyboard.input.broadcast.ReturnKeyDrawableComponent
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.HorizontalCandidateComponent
import ing.fuyaoskyrocket.keyboard.input.keyboard.CommonKeyActionListener
import ing.fuyaoskyrocket.keyboard.input.keyboard.keyboardHeightPx
import ing.fuyaoskyrocket.keyboard.input.keyboard.maxKeyboardSidePaddingDp
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.picker.emojiPicker
import ing.fuyaoskyrocket.keyboard.input.picker.emoticonPicker
import ing.fuyaoskyrocket.keyboard.input.picker.symbolPicker
import ing.fuyaoskyrocket.keyboard.input.popup.PopupComponent
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditComponent
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import ing.fuyaoskyrocket.keyboard.input.voice.VoiceInputWindow
import ing.fuyaoskyrocket.keyboard.utils.unset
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

    private val panelEffects = context.panelEffects()
    private val panelMaterial: HyperPanelMaterial?
    private var dispatchedBottomBarInset = 0
    private var bottomBarInset = 0
    private val windowLocation = IntArray(2)
    private val bottomBackdrop = KeyboardBottomBackdrop(this, panelEffects)

    private val placeholderOnClickListener = OnClickListener { }

    // use clickable view as padding, so MotionEvent can be split to padding view and keyboard view
    private val leftPaddingSpace = view(::View) {
        setOnClickListener(placeholderOnClickListener)
    }
    private val rightPaddingSpace = view(::View) {
        setOnClickListener(placeholderOnClickListener)
    }
    private val bottomPaddingSpace = view(::View) {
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
    private val windowManager = InputWindowManager()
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

    private val focusChangeResetKeyboard by keyboardPrefs.focusChangeResetKeyboard

    private val keyboardHeightPercent = keyboardPrefs.keyboardHeightPercent
    private val keyboardHeightPercentLandscape = keyboardPrefs.keyboardHeightPercentLandscape
    private val keyboardSidePadding = keyboardPrefs.keyboardSidePadding
    private val keyboardSidePaddingLandscape = keyboardPrefs.keyboardSidePaddingLandscape
    private val keyboardBottomPadding = keyboardPrefs.keyboardBottomPadding
    private val keyboardBottomPaddingLandscape = keyboardPrefs.keyboardBottomPaddingLandscape

    private val advancedPrefs = AppPrefs.getInstance().advanced
    private val keyboardHeightPercentBase = advancedPrefs.keyboardHeightPercentBase

    private val keyboardSizePrefs = listOf(
        keyboardHeightPercent,
        keyboardHeightPercentLandscape,
        keyboardSidePadding,
        keyboardSidePaddingLandscape,
        keyboardBottomPadding,
        keyboardBottomPaddingLandscape,
        keyboardHeightPercentBase,
    )

    private val keyboardSidePaddingPx: Int
        get() {
            val value = when (resources.configuration.orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> keyboardSidePaddingLandscape
                else -> keyboardSidePadding
            }.getValue()
            return dp(value.coerceIn(0, maxKeyboardSidePaddingDp(resources.configuration.screenWidthDp)))
        }

    private val keyboardBottomPaddingPx: Int
        get() {
            val value = when (resources.configuration.orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> keyboardBottomPaddingLandscape
                else -> keyboardBottomPadding
            }.getValue()
            return dp(value)
        }

    @Keep
    private val onKeyboardSizeChangeListener = ManagedPreferenceProvider.OnChangeListener { key ->
        if (keyboardSizePrefs.any { it.key == key }) {
            updateKeyboardSize()
        }
    }

    val keyboardView: View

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

        val panelRadius = dp(theme.keyboardPanelRadiusDp).toFloat()
        val panel = view(::FrameLayout) {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            roundKeyboardTop(panelRadius)
            addView(context.keyboardPanelLayer(theme, effects = panelEffects))
        }
        panelMaterial = if (panelEffects.transparent) {
            HyperPanelMaterial(panel, panelEffects, panelRadius, bottomBackdrop::setBlur)
        } else null

        keyboardView = constraintLayout {
            // allow MotionEvent to be delivered to keyboard while pressing on padding views.
            // although it should be default for apps targeting Honeycomb (3.0, API 11) and higher,
            // but it's not the case on some devices ... just set it here
            isMotionEventSplittingEnabled = true
            roundKeyboardTop(panelRadius)
            add(panel, lParams {
                centerVertically()
                centerHorizontally()
            })
            add(kawaiiBar.view, lParams(matchParent, dp(KawaiiBarComponent.HEIGHT)) {
                topOfParent()
                centerHorizontally()
            })
            add(leftPaddingSpace, lParams {
                below(kawaiiBar.view)
                startOfParent()
                above(navigationBarSpace)
            })
            add(rightPaddingSpace, lParams {
                below(kawaiiBar.view)
                endOfParent()
                above(navigationBarSpace)
            })
            add(windowManager.view, lParams {
                below(kawaiiBar.view)
                above(bottomPaddingSpace)
                /**
                 * set start and end constrain in [updateKeyboardSize]
                 */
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

        add(preedit.view, lParams(matchParent, wrapContent) {
            above(keyboardView)
            centerHorizontally()
        })
        add(keyboardView, lParams(0, wrapContent) {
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
        windowManager.view.updateLayoutParams {
            height = context.keyboardHeightPx(theme)
        }
        bottomPaddingSpace.updateLayoutParams {
            height = keyboardBottomPaddingPx
        }
        val sidePadding = keyboardSidePaddingPx
        if (sidePadding == 0) {
            // hide side padding space views when unnecessary
            leftPaddingSpace.visibility = GONE
            rightPaddingSpace.visibility = GONE
            windowManager.view.updateLayoutParams<LayoutParams> {
                startToEnd = unset
                endToStart = unset
                startOfParent()
                endOfParent()
            }
        } else {
            leftPaddingSpace.visibility = VISIBLE
            rightPaddingSpace.visibility = VISIBLE
            leftPaddingSpace.updateLayoutParams {
                width = sidePadding
            }
            rightPaddingSpace.updateLayoutParams {
                width = sidePadding
            }
            windowManager.view.updateLayoutParams<LayoutParams> {
                startToStart = unset
                endToEnd = unset
                startToEndOf(leftPaddingSpace)
                endToStartOf(rightPaddingSpace)
            }
        }
        preedit.view.setPadding(sidePadding, 0, sidePadding, 0)
        // Keep toolbar icons inside the continuous top corners at large radii.
        val barInset = maxOf(sidePadding, dp(toolbarCornerInset(theme.keyboardPanelRadiusDp)))
        kawaiiBar.view.setPadding(barInset, 0, barInset, 0)
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        dispatchedBottomBarInset = getNavBarBottomInset(insets)
        updateBottomBarInset()
        return insets
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        updateBottomBarInset()
        HyperOsImeBridge.recordInputView(keyboardView.height, navigationBarSpace.height, bottomBackdrop.height)
    }

    private fun updateBottomBarInset() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val windowInset = rootWindowInsets?.let(::getNavBarBottomInset) ?: dispatchedBottomBarInset
        // Measure in the IME's own coordinates. Screen bounds can include areas the IME
        // cannot draw into (multi-window, vendor controls outside the window).
        val gap = if (height > 0) {
            getLocationInWindow(windowLocation)
            (rootView.height - windowLocation[1] - height).coerceAtLeast(0)
        } else 0
        val remaining = remainingBottomBarInset(dispatchedBottomBarInset, windowInset, gap, landscape)
        // MIUI may reserve a separate control row above the gesture inset. Only draw
        // where this IME window actually extends below our docked keyboard.
        val vendorLimit = if (gap > windowInset && HyperOsImeBridge.hasVendorBottomArea) keyboardView.height else 0
        bottomBackdrop.update(bottomBackdropHeight(windowInset, gap, vendorLimit))
        if (remaining != bottomBarInset) {
            bottomBarInset = remaining
            navigationBarSpace.visibility = if (remaining > 0) INVISIBLE else GONE
            navigationBarSpace.updateLayoutParams { height = remaining }
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        val panel = panelMaterial
        if (!isVisible) {
            panel?.hide()
            bottomBackdrop.detach()
        } else if (panel == null) {
            HyperOsImeBridge.recordAppliedMaterial(HyperOsImeBridge.MaterialLevel.None)
        } else {
            service.window?.window?.let(panel::show)
        }
        if (isVisible) requestApplyInsets()
    }

    internal fun openVoiceInput() {
        if (!windowManager.isAttached(voiceWindow)) {
            popup.dismissAll()
            windowManager.attachWindow(voiceWindow)
        }
    }

    /** Called when [InputView] is about to show or restart. Do not carry voice UI into another editor. */
    fun startInput(info: EditorInfo, capFlags: CapabilityFlags, restarting: Boolean = false) {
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

    override fun handleRimeEvent(it: RimeEvent<*>) {
        when (it) {
            is RimeEvent.CandidateListEvent -> {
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
): Int {
    val clearance = spaceBelowView.coerceAtLeast(0)
    // When the panel reaches the bottom edge, a consumed inset cannot have moved
    // the keys above the handle. Protect the root gesture strip in either orientation.
    return if (landscape || clearance == 0) (maxOf(viewInset, windowInset) - clearance).coerceAtLeast(0)
    else minOf(viewInset, (windowInset - clearance).coerceAtLeast(0))
}

/** Inset to the x⁴ + y⁴ = r⁴ contour 8 dp down the toolbar, in dp. */
internal fun toolbarCornerInset(radiusDp: Int): Int {
    if (radiusDp <= 8) return 0
    val y = 1.0 - 8.0 / radiusDp
    return kotlin.math.ceil(radiusDp * (1.0 - kotlin.math.sqrt(kotlin.math.sqrt(1.0 - y * y * y * y)))).toInt()
}
