/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.wm

import android.view.View
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.updatePadding
import ing.fuyaoskyrocket.keyboard.input.dependency.context
import kotlin.reflect.KClass
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.IUniqueComponent
import org.mechdancer.dependency.ScopeEvent
import org.mechdancer.dependency.manager.DependencyManager

sealed class InputWindow : Dependent {

    internal open val scrollsUnderTitle: Boolean = false
    internal var titleInsetPx = 0

    /** All panels fill the same backdrop. Only content avoids the dock. Compose panels
     * consume InputWindowManager.dockInsetPx inside their scrolling content. */
    internal open fun onDockInsetChanged(root: View, inset: Int) {
        if (root !is ComposeView && root.paddingBottom != inset) root.updatePadding(bottom = inset)
    }

    protected val manager: DependencyManager = DependencyManager()

    protected val context by manager.context()

    /**
     * Animation when the window is added to the layout
     */
    open fun animateEnter(lastWindow: InputWindow): Boolean = true

    /**
     * Animation when the window is removed from the layout
     */
    open fun animateExit(nextWindow: InputWindow): Boolean = true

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
        override val scrollsUnderTitle: Boolean = false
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
