/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.wm

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.view.View
import android.view.ViewGroup
import androidx.transition.Transition
import androidx.transition.TransitionValues
import androidx.transition.Visibility
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.dependency.context
import kotlin.reflect.KClass
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.IUniqueComponent
import org.mechdancer.dependency.ScopeEvent
import org.mechdancer.dependency.manager.DependencyManager
import splitties.dimensions.dp

private class PanelTransition(enter: Boolean) : Visibility() {
    init {
        mode = if (enter) MODE_IN else MODE_OUT
        duration = if (enter) 180L else 120L
        interpolator = if (enter) KeyboardMotion.EMPHASIZED_DECELERATE else KeyboardMotion.STANDARD_DECELERATE
    }

    override fun onAppear(parent: ViewGroup, view: View, start: TransitionValues?, end: TransitionValues?) =
        move(view, true)

    override fun onDisappear(parent: ViewGroup, view: View, start: TransitionValues?, end: TransitionValues?) =
        move(view, false)

    private fun move(view: View, enter: Boolean): Animator {
        val distance = view.context.dp(16f)
        if (enter) {
            view.alpha = 0f
            view.translationY = distance
        }
        return ObjectAnimator.ofPropertyValuesHolder(view,
            PropertyValuesHolder.ofFloat(View.ALPHA, if (enter) 1f else 0f),
            PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, if (enter) 0f else distance)
        ).apply {
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    view.alpha = 1f
                    view.translationY = 0f
                }
            })
        }
    }
}

sealed class InputWindow : Dependent {

    internal open val scrollsUnderTitle: Boolean = false
    internal open val scrollsUnderDock: Boolean = false
    internal var titleInsetPx = 0

    protected val manager: DependencyManager = DependencyManager()

    protected val context by manager.context()

    /**
     * Animation when the window is added to the layout
     */
    open fun enterAnimation(lastWindow: InputWindow): Transition? = PanelTransition(true)

    /**
     * Animation when the window is removed from the layout
     */
    open fun exitAnimation(nextWindow: InputWindow): Transition? = PanelTransition(false)

    /**
     * After the window was set up in dynamic scope
     */
    abstract fun onCreateView(): View

    /**
     * After the view was added to window manager's layout
     */
    abstract fun onAttached()

    /**
     * Before the view is removed from window manager's layout
     */
    abstract fun onDetached()

    final override fun handle(scopeEvent: ScopeEvent) = manager.handle(scopeEvent)

    abstract class SimpleInputWindow<T : SimpleInputWindow<T>> : IUniqueComponent<T>,
        InputWindow() {

        override val type: KClass<out IUniqueComponent<*>> by lazy { defaultType() }

        override fun equals(other: Any?): Boolean = defaultEquals(other)

        override fun hashCode(): Int = defaultHashCode()

        override fun toString(): String = javaClass.name
    }

    abstract class ExtendedInputWindow<T : ExtendedInputWindow<T>>(
        override val scrollsUnderTitle: Boolean = false,
        override val scrollsUnderDock: Boolean = false
    ) : IUniqueComponent<T>,
        InputWindow() {

        open val showTitle: Boolean = true

        open val title: String = ""

        open fun onCreateBarExtension(): View? {
            return null
        }

        override val type: KClass<out IUniqueComponent<*>> by lazy { defaultType() }

        override fun equals(other: Any?): Boolean = defaultEquals(other)

        override fun hashCode(): Int = defaultHashCode()

        override fun toString(): String = javaClass.name

    }
}
