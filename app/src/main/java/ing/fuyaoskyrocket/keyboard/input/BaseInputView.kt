/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024-2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import android.content.res.Configuration
import android.text.style.LocaleSpan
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
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.ThemePrefs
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

    var handleEvents = false
        set(value) {
            field = value
            if (field) {
                onStartHandleRimeEvent()
                if (eventHandlerJob == null) {
                    setupRimeEventHandler()
                }
            } else {
                eventHandlerJob?.cancel()
                eventHandlerJob = null
            }
        }

    private fun triggerCandidateAction(idx: Int, actionIdx: Int) {
        rimeConnection.runIfReady { triggerCandidateAction(idx, actionIdx) }
    }

    private var candidateActionMenu: PopupMenu? = null

    val themedContext = context.withTheme(R.style.Theme_InputViewTheme)

    fun showCandidateActionMenu(idx: Int, text: String, view: View) {
        candidateActionMenu?.dismiss()
        candidateActionMenu = null
        service.lifecycleScope.launch {
            val actions = rimeConnection.runOnReady { getCandidateActions(idx) }
            if (actions.isEmpty()) return@launch
            InputFeedbacks.hapticFeedback(view, longPress = true)
            candidateActionMenu = PopupMenu(themedContext, view).apply {
                menu.add(buildSpannedString {
                    color(context.styledColorOrDefault(
                        android.R.attr.colorAccent, theme.genericActiveForegroundColor
                    )) {
                        if (AppPrefs.getInstance().keyboard.useSystemFont.getValue()) {
                            inSpans(LocaleSpan(keyboardSystemLocales(context))) { append(text) }
                        } else {
                            bold { append(text) }
                        }
                    }
                }).apply {
                    isEnabled = false
                }
                actions.forEach { action ->
                    menu.item(action.text) {
                        triggerCandidateAction(idx, action.id)
                    }
                }
                setOnDismissListener {
                    candidateActionMenu = null
                }
                show()
            }
        }
    }

    private val navbarBackground by ThemeManager.prefs.navbarBackground
    private val ignoreSystemWindowInsets by AppPrefs.getInstance().advanced.ignoreSystemWindowInsets

    protected fun getNavBarBottomInset(windowInsets: WindowInsets): Int {
        val gestures = WindowInsets.Type.mandatorySystemGestures()
        val navigation = WindowInsets.Type.navigationBars()
        val barInset = windowInsets.getInsets(navigation or WindowInsets.Type.captionBar()).bottom
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            // HyperOS reports a zero navigation bar inset in some rotations while the gesture
            // handle still overlaps the keys. Its mandatory touch region cannot be opted out of.
            val protectedInset = windowInsets.getInsetsIgnoringVisibility(gestures or navigation).bottom
            return maxOf(barInset, windowInsets.getInsets(gestures).bottom, protectedInset)
        }
        val vendorBottomBar = HyperOsImeBridge.isMiuiBottomBarSupported
        if (!vendorBottomBar &&
            (ignoreSystemWindowInsets || navbarBackground != ThemePrefs.NavbarBackground.Full)
        ) {
            return 0
        }
        // The navigation bar and gesture handle can occupy the same pixels.
        return maxOf(barInset, windowInsets.getInsets(gestures).bottom)
    }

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
        handleEvents = false
        super.onDetachedFromWindow()
    }
}
