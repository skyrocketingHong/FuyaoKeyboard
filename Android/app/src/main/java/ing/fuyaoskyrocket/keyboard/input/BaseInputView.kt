/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024-2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import android.content.res.Configuration
import android.text.style.LocaleSpan
import android.text.style.TypefaceSpan
import android.view.View
import android.view.WindowInsets
import android.widget.PopupMenu
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.text.bold
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import androidx.core.text.inSpans
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.daemon.RimeConnection
import ing.fuyaoskyrocket.keyboard.data.InputFeedbacks
import ing.fuyaoskyrocket.keyboard.data.KeyFeedbackEvent
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge
import ing.fuyaoskyrocket.keyboard.utils.item
import ing.fuyaoskyrocket.keyboard.utils.styledColorOrDefault
import splitties.views.dsl.core.withTheme

abstract class BaseInputView(
    val service: KeyboardService,
    val rimeConnection: RimeConnection,
    val theme: Theme
) : ConstraintLayout(service) {

    /**
     * Update UI (from cached events in RimeApi) to match Rime's state, before ready to receive real events
     */
    protected abstract fun onStartHandleRimeEvent()

    protected abstract fun handleRimeEvent(it: RimeEvent<*>)

    private var eventHandlerJob: Job? = null

    private fun setupRimeEventHandler() {
        eventHandlerJob = service.lifecycleScope.launch {
            rimeConnection.runImmediately { eventFlow }.collect {
                handleRimeEvent(it)
            }
        }
    }

    protected var predictionId: Long? = null
    protected abstract val showingCandidates: Boolean

    internal val visiblePrediction get() = predictionId?.takeIf { handleEvents && isShown && showingCandidates }

    var handleEvents = false
        set(value) {
            field = value
            if (field) {
                onStartHandleRimeEvent()
                if (eventHandlerJob == null) {
                    setupRimeEventHandler()
                }
            } else {
                predictionId = null
                eventHandlerJob?.cancel()
                eventHandlerJob = null
            }
        }

    private var candidateActionJob: Job? = null
    internal fun dismissCandidateActions() {
        candidateActionJob?.cancel()
        candidateActionJob = null
        candidateActionMenu?.dismiss()
        candidateActionMenu = null
    }

    private var candidateActionMenu: PopupMenu? = null

    val themedContext = context.withTheme(R.style.Theme_InputViewTheme)

    fun showCandidateActionMenu(idx: Int, text: String, view: View) {
        dismissCandidateActions()
        candidateActionJob = service.lifecycleScope.launch {
            val actions = rimeConnection.runOnReady { getCandidateActions(idx) }
            if (!view.isAttachedToWindow || actions.isEmpty()) return@launch
            InputFeedbacks.hapticFeedback(view, KeyFeedbackEvent.Hold)
            candidateActionMenu = PopupMenu(themedContext, view).apply {
                menu.add(buildSpannedString {
                    color(context.styledColorOrDefault(
                        android.R.attr.colorAccent, theme.genericActiveForegroundColor
                    )) {
                        val system = keyboardSystemFont(context)
                        if (system != null) {
                            val font = system[KeyboardWeight.Title]
                            inSpans(LocaleSpan(system.locales), TypefaceSpan(font)) { append(text) }
                        } else {
                            bold { append(text) }
                        }
                    }
                }).apply {
                    isEnabled = false
                }
                actions.forEach { action ->
                    menu.item(action.text) {
                        service.postRimeJob { triggerCandidateAction(idx, action.id, text) }
                    }
                }
                setOnDismissListener {
                    candidateActionMenu = null
                }
                show()
            }
        }
    }

    protected fun getNavBarBottomInset(windowInsets: WindowInsets): Int =
        windowInsets.bottomBarInset(resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Request insets after replacing the view, including when the vendor bottom bar is active.
        requestApplyInsets()
    }

    override fun dispatchApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (this is InputView) HyperOsImeBridge.recordWindowInsets(insets)
        return super.dispatchApplyWindowInsets(insets)
    }

    override fun onDetachedFromWindow() {
        dismissCandidateActions()
        handleEvents = false
        super.onDetachedFromWindow()
    }
}

/** Geometry stays available to the backdrop and floating candidates even when key avoidance is off. */
internal fun WindowInsets.bottomBarInset(landscape: Boolean): Int {
    val bars = WindowInsets.Type.mandatorySystemGestures() or WindowInsets.Type.navigationBars()
    // The navigation bar and gesture handle can occupy the same pixels.
    val visible = getInsets(bars or WindowInsets.Type.captionBar() or WindowInsets.Type.displayCutout()).bottom
    // HyperOS may report zero for a visible gesture handle in landscape.
    return if (landscape) maxOf(visible, getInsetsIgnoringVisibility(bars).bottom) else visible
}

/** Hands and the center pad stay symmetric when a cutout or side navigation bar changes sides. */
internal fun remainingSideInset(left: Int, right: Int, reservedLeft: Int, reservedRight: Int): Int =
    maxOf(0, left - reservedLeft.coerceAtLeast(0), right - reservedRight.coerceAtLeast(0))

internal fun WindowInsets.keyboardSideInset(reservedLeft: Int = 0, reservedRight: Int = 0): Int {
    val safe = getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout() or
        WindowInsets.Type.mandatorySystemGestures())
    return remainingSideInset(safe.left, safe.right, reservedLeft, reservedRight)
}
