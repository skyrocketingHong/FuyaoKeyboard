/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.bar.ui

import ing.fuyaoskyrocket.ui.motion.InputMotion
import ing.fuyaoskyrocket.keyboard.rime.RimeMenuSwitch

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.Space
import android.widget.ViewAnimator
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.bar.toolbarResources
import ing.fuyaoskyrocket.keyboard.input.bar.ui.idle.ButtonsBarUi
import ing.fuyaoskyrocket.keyboard.input.bar.ui.idle.ClipboardSuggestionUi
import ing.fuyaoskyrocket.keyboard.input.bar.ui.idle.InlineSuggestionsUi
import ing.fuyaoskyrocket.keyboard.input.bar.ui.idle.NumberRow
import ing.fuyaoskyrocket.keyboard.input.keyboard.CommonKeyActionListener
import ing.fuyaoskyrocket.keyboard.input.popup.PopupComponent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import timber.log.Timber

/** The hide button owns both its downward swipe and the password number-row gesture. */
internal fun canPullSettings(state: IdleUi.State, downX: Float, hideLeft: Int, hideRight: Int) =
    state == IdleUi.State.Toolbar && (downX < hideLeft || downX >= hideRight)

class IdleUi(
    override val ctx: Context,
    private val theme: Theme,
    private val popup: PopupComponent,
    private val commonKeyActionListener: CommonKeyActionListener
) : Ui {

    enum class State {
        Empty, Toolbar, Clipboard, NumberRow, InlineSuggestion
    }

    var currentState = State.Empty
        private set

    private val labels = ctx.toolbarResources()
    private var inPrivate = false

    val buttonsUi = ButtonsBarUi(ctx, theme)
    val menuButton = ToolButton(ctx, R.drawable.ic_ms_expand_more, theme).apply {
        useHeaderStyle()
        menuState(false, !buttonsUi.hasVisibleActions, false, false)
    }

    val hideKeyboardButton = ToolButton(
        ctx, R.drawable.ic_ms_keyboard_hide, theme
    ).apply { contentDescription = labels.getString(R.string.hide_keyboard) }

    val emptyBar = Space(ctx)

    val clipboardUi = ClipboardSuggestionUi(ctx, theme)

    val numberRow = NumberRow(ctx, theme).apply {
        visibility = View.GONE
    }

    val inlineSuggestionsBar = InlineSuggestionsUi(ctx)

    private val animator = ViewAnimator(ctx).apply {
        add(emptyBar, lParams(matchParent, matchParent))
        add(buttonsUi.root, lParams(matchParent, matchParent))
        add(clipboardUi.root, lParams(matchParent, matchParent))
        add(inlineSuggestionsBar.root, lParams(matchParent, matchParent))
    }

    internal val idleBody = ToolbarRow(ctx, menuButton, animator, hideKeyboardButton, buttonsUi)

    override val root = frameLayout {
        add(idleBody, lParams(matchParent, matchParent))
        add(numberRow, lParams(matchParent, matchParent))
    }

    fun privateMode(activate: Boolean = true) {
        if (activate == inPrivate) return
        inPrivate = activate
        updateMenuButton()
    }

    internal fun updateSwitches(switches: List<RimeMenuSwitch>) {
        buttonsUi.updateSwitches(switches)
        updateMenuButton()
    }

    fun setPasswordField(password: Boolean) {
        buttonsUi.setPasswordField(password)
        updateMenuButton()
    }

    private fun updateMenuButtonContentDescription() {
        menuButton.contentDescription = when {
            !buttonsUi.hasVisibleActions -> labels.getString(R.string.status_area)
            inPrivate -> labels.getString(R.string.private_mode)
            currentState == State.Toolbar -> labels.getString(R.string.hide_toolbar)
            else -> labels.getString(R.string.expand_toolbar)
        }
    }

    private fun updateMenuButton(animate: Boolean = false) {
        updateMenuButtonContentDescription()
        menuButton.menuState(currentState == State.Toolbar, !buttonsUi.hasVisibleActions, inPrivate, animate)
    }

    private fun switchRow(index: Int, animate: Boolean) {
        if (animator.displayedChild == index && (index == 0 || currentState != State.Empty)) return
        InputMotion.switchRow(animator, index, closing = index == 0, animate = animate)
    }

    fun updateState(state: State, fromUser: Boolean = false) {
        Timber.d("Switch idle ui to $state")
        val animate = fromUser && KeyboardMotion.shouldAnimate() &&
            currentState != State.InlineSuggestion && currentState != State.NumberRow
        when (state) {
            State.Empty -> switchRow(0, animate)
            State.Toolbar -> switchRow(1, animate)
            State.Clipboard -> switchRow(2, animate)
            State.NumberRow -> Unit
            State.InlineSuggestion -> switchRow(3, false)
        }
        if (state == State.NumberRow) {
            numberRow.keyActionListener = commonKeyActionListener.listener
            numberRow.popupActionListener = popup.listener
            if (fromUser && KeyboardMotion.shouldAnimate()) {
                InputMotion.slideRows(root, numberRow, idleBody, Gravity.END, Gravity.START)
            }
            numberRow.visibility = View.VISIBLE
            idleBody.visibility = View.GONE
        } else if (currentState == State.NumberRow) {
            if (fromUser && KeyboardMotion.shouldAnimate()) {
                InputMotion.slideRows(root, idleBody, numberRow, Gravity.START, Gravity.END)
            }
            idleBody.visibility = View.VISIBLE
            numberRow.visibility = View.GONE
            numberRow.keyActionListener = null
            numberRow.popupActionListener = null
            popup.dismissAll()
        }
        currentState = state
        updateMenuButton(animate = fromUser)
    }
}
