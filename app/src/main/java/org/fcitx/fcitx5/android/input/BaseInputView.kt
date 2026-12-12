/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.content.res.Configuration
import android.view.View
import android.view.WindowInsets
import android.widget.PopupMenu
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.text.bold
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePrefs
import org.fcitx.fcitx5.android.hyperos.HyperOsImeBridge
import org.fcitx.fcitx5.android.utils.item
import org.fcitx.fcitx5.android.utils.styledColorOrDefault
import splitties.views.dsl.core.withTheme

abstract class BaseInputView(
    val service: FcitxInputMethodService,
    val fcitx: FcitxConnection,
    val theme: Theme
) : ConstraintLayout(service) {

    /**
     * Update UI (from cached events in FcitxAPI) to match fcitx's state, before ready to receive real events
     */
    protected abstract fun onStartHandleFcitxEvent()

    protected abstract fun handleFcitxEvent(it: FcitxEvent<*>)

    private var eventHandlerJob: Job? = null

    private fun setupFcitxEventHandler() {
        eventHandlerJob = service.lifecycleScope.launch {
            fcitx.runImmediately { eventFlow }.collect {
                handleFcitxEvent(it)
            }
        }
    }

    var handleEvents = false
        set(value) {
            field = value
            if (field) {
                onStartHandleFcitxEvent()
                if (eventHandlerJob == null) {
                    setupFcitxEventHandler()
                }
            } else {
                eventHandlerJob?.cancel()
                eventHandlerJob = null
            }
        }

    private fun triggerCandidateAction(idx: Int, actionIdx: Int) {
        fcitx.runIfReady { triggerCandidateAction(idx, actionIdx) }
    }

    private var candidateActionMenu: PopupMenu? = null

    val themedContext = context.withTheme(R.style.Theme_InputViewTheme)

    fun showCandidateActionMenu(idx: Int, text: String, view: View) {
        candidateActionMenu?.dismiss()
        candidateActionMenu = null
        service.lifecycleScope.launch {
            val actions = fcitx.runOnReady { getCandidateActions(idx) }
            if (actions.isEmpty()) return@launch
            InputFeedbacks.hapticFeedback(view, longPress = true)
            candidateActionMenu = PopupMenu(themedContext, view).apply {
                menu.add(buildSpannedString {
                    bold {
                        color(
                            context.styledColorOrDefault(
                                android.R.attr.colorAccent,
                                theme.genericActiveForegroundColor
                            )
                        ) {
                            append(text)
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
        // HyperOS can put the bottom bar outside the IME's frame and report zero insets.
        return if (barInset > 0 || vendorBottomBar) barInset
        else windowInsets.getInsets(gestures).bottom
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
