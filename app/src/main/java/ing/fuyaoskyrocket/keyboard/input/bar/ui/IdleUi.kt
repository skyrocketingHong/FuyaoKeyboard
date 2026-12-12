/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.bar.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.Space
import android.widget.ViewAnimator
import androidx.transition.Slide
import androidx.transition.TransitionManager
import androidx.transition.TransitionSet
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.bar.ui.idle.ButtonsBarUi
import ing.fuyaoskyrocket.keyboard.input.bar.ui.idle.ClipboardSuggestionUi
import ing.fuyaoskyrocket.keyboard.input.bar.ui.idle.InlineSuggestionsUi
import ing.fuyaoskyrocket.keyboard.input.bar.ui.idle.NumberRow
import ing.fuyaoskyrocket.keyboard.input.keyboard.CommonKeyActionListener
import ing.fuyaoskyrocket.keyboard.input.popup.PopupComponent
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.after
import splitties.views.dsl.constraintlayout.before
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import timber.log.Timber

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

    private var inPrivate = false

    private val translateDirection by lazy {
        if (ctx.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_LTR) 1f else -1f
    }

    private val menuButtonRotation
        get() = when {
            inPrivate || !buttonsUi.hasVisibleActions -> 0f
            currentState == State.Toolbar -> 90f * translateDirection
            else -> -90f * translateDirection
        }

    val buttonsUi = ButtonsBarUi(ctx, theme)
    private val menuIcon = R.drawable.ic_baseline_expand_more_24
    val menuButton = ToolButton(ctx, menuIcon, theme).apply {
        iconRotation = menuButtonRotation
    }

    val hideKeyboardButton = ToolButton(
        ctx, R.drawable.ic_baseline_arrow_drop_down_24, theme
    ).apply { contentDescription = ctx.getString(R.string.hide_keyboard) }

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

    private val idleBody = constraintLayout {
        val size = dp(44)
        val height = matchParent
        add(menuButton, lParams(size, height) {
            startOfParent()
            centerVertically()
        })
        add(hideKeyboardButton, lParams(size, height) {
            endOfParent()
            centerVertically()
        })
        add(animator, lParams(matchConstraints, matchParent) {
            after(menuButton)
            before(hideKeyboardButton)
            centerVertically()
        })
    }

    override val root = frameLayout {
        add(idleBody, lParams(matchParent, matchParent))
        add(numberRow, lParams(matchParent, matchParent))
    }

    fun privateMode(activate: Boolean = true) {
        if (activate == inPrivate) return
        inPrivate = activate
        updateMenuButtonIcon()
        updateMenuButtonContentDescription()
        updateMenuButtonRotation(instant = true)
    }

    fun setPasswordField(password: Boolean) {
        buttonsUi.setPasswordField(password)
        updateMenuButtonIcon()
        updateMenuButtonContentDescription()
        updateMenuButtonRotation(instant = true)
    }

    private fun updateMenuButtonIcon() {
        menuButton.setIcon(when {
            inPrivate -> R.drawable.ic_view_private
            !buttonsUi.hasVisibleActions -> R.drawable.gb_key_features
            else -> menuIcon
        })
    }

    private fun updateMenuButtonContentDescription() {
        menuButton.contentDescription = when {
            !buttonsUi.hasVisibleActions -> ctx.getString(R.string.status_area)
            inPrivate -> ctx.getString(R.string.private_mode)
            currentState == State.Toolbar -> ctx.getString(R.string.hide_toolbar)
            else -> ctx.getString(R.string.expand_toolbar)
        }
    }

    private fun updateMenuButtonRotation(instant: Boolean = false) {
        val targetRotation = menuButtonRotation
        menuButton.apply {
            iconAnimate().cancel()
            if (targetRotation == iconRotation) return
            if (!instant && KeyboardMotion.shouldAnimate()) {
                iconAnimate().setDuration(200L).rotation(targetRotation)
                    .setInterpolator(KeyboardMotion.EMPHASIZED_DECELERATE).start()
            } else {
                iconRotation = targetRotation
            }
        }
    }

    private fun switchRow(index: Int, animate: Boolean) {
        if (animator.displayedChild == index && (index == 0 || currentState != State.Empty)) return
        val old = animator.currentView ?: return
        val next = animator.getChildAt(index)
        val closing = index == 0
        val target = if (closing) old else next
        val shift = -ctx.dp(12f) * translateDirection
        old.animate().cancel()
        next.animate().cancel()
        if (!animate) {
            animator.displayedChild = index
            next.alpha = 1f
            next.translationX = 0f
            return
        }
        if (!closing && target !== old) {
            target.alpha = 0f
            target.translationX = shift
            animator.displayedChild = index
        }
        target.animate().alpha(if (closing) 0f else 1f).translationX(if (closing) shift else 0f)
            .setDuration(if (closing) 120L else 180L)
            .setInterpolator(KeyboardMotion.STANDARD_DECELERATE)
            .withEndAction { if (closing) animator.displayedChild = index }.start()
    }

    private fun enableSlideTransition(inTarget: View, outTarget: View, inGravity: Int, outGravity: Int) {
        val slideIn = Slide(inGravity).apply { duration = 180L; interpolator = KeyboardMotion.STANDARD_DECELERATE }
        val slideOut = Slide(outGravity).apply { duration = 180L; interpolator = KeyboardMotion.STANDARD_DECELERATE }
        slideIn.addTarget(inTarget)
        slideOut.addTarget(outTarget)
        val set = TransitionSet().apply {
            ordering = TransitionSet.ORDERING_TOGETHER
            addTransition(slideIn)
            addTransition(slideOut)
        }
        TransitionManager.beginDelayedTransition(root, set)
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
                enableSlideTransition(numberRow, idleBody, Gravity.END, Gravity.START)
            }
            numberRow.visibility = View.VISIBLE
            idleBody.visibility = View.GONE
        } else if (currentState == State.NumberRow) {
            if (fromUser && KeyboardMotion.shouldAnimate()) {
                enableSlideTransition(idleBody, numberRow, Gravity.START, Gravity.END)
            }
            idleBody.visibility = View.VISIBLE
            numberRow.visibility = View.GONE
            numberRow.keyActionListener = null
            numberRow.popupActionListener = null
            popup.dismissAll()
        }
        currentState = state
        updateMenuButtonContentDescription()
        updateMenuButtonRotation(instant = !fromUser)
    }
}
