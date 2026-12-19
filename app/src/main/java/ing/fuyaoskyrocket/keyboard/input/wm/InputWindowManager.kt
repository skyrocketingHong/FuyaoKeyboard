/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.wm

import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.children
import androidx.core.view.updateLayoutParams
import androidx.transition.Transition
import androidx.transition.TransitionManager
import androidx.transition.TransitionSet
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcastReceiver
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcaster
import ing.fuyaoskyrocket.keyboard.input.dependency.UniqueViewComponent
import ing.fuyaoskyrocket.keyboard.input.dependency.context
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.manager.must
import org.mechdancer.dependency.minusAssign
import org.mechdancer.dependency.plusAssign
import splitties.views.dsl.core.matchParent
import timber.log.Timber

class InputWindowManager(internal val barHeightPx: Int) : UniqueViewComponent<InputWindowManager, FrameLayout>(),
    InputBroadcastReceiver {

    private val context by manager.context()
    private val broadcaster: InputBroadcaster by manager.must()
    private lateinit var scope: DynamicScope

    private val essentialWindows = mutableMapOf<EssentialWindow.Key, Pair<InputWindow, View?>>()

    private var currentWindow: InputWindow? = null
    private var currentView: View? = null

    private fun prepareAnimation(
        exitAnimation: Transition?,
        enterAnimation: Transition?,
        remove: View,
        add: View
    ) {
        if (!KeyboardMotion.shouldAnimate() ||
            (enterAnimation == null && exitAnimation == null))
            return
        enterAnimation?.addTarget(add)
        exitAnimation?.addTarget(remove)
        TransitionManager.beginDelayedTransition(view, TransitionSet().apply {
            enterAnimation?.let { addTransition(it) }
            exitAnimation?.let { addTransition(it) }
        })
    }

    /**
     * Associate essential window with its key and add it to scope
     * If [createView] is `true`, the view will be created immediately.
     * Otherwise, it will be created on first attach
     */
    fun <R> addEssentialWindow(
        window: R,
        createView: Boolean = false
    ) where R : InputWindow, R : EssentialWindow {
        if (window.key in essentialWindows) {
            if (essentialWindows[window.key]!!.first === window)
                Timber.d("Skip adding essential window ${window.javaClass.simpleName}")
            else
                throw IllegalStateException("${window.key} is already occupied")
        }
        scope += window
        val view = if (createView) window.onCreateView() else null
        essentialWindows[window.key] = window to view
    }

    fun getEssentialWindow(windowKey: EssentialWindow.Key) =
        essentialWindows[windowKey]?.first
            ?: throw IllegalArgumentException("Unable to find essential window associated with $windowKey")

    /**
     * Attach an essential window by key
     * IMPORTANT: the window key must be known,
     * i.e. the essential window should be added first via [addEssentialWindow].
     * Moreover, [attachWindow] can also add the essential window with key.
     */
    fun attachWindow(windowKey: EssentialWindow.Key) {
        essentialWindows[windowKey]?.let { (window, _) ->
            attachWindow(window)
        } ?: throw IllegalStateException("$windowKey is not a known essential window key")
    }

    /**
     * Remove an essential window
     */
    fun removeEssentialWindow(windowKey: EssentialWindow.Key) {
        val (window, _) = essentialWindows[windowKey]
            ?: throw IllegalStateException("$windowKey is not a known essential window key")
        if (currentWindow === window)
            throw IllegalStateException("$windowKey cannot be removed when it's active")
        // remove from scope
        scope -= window
        // remove from map
        essentialWindows.remove(windowKey)
    }

    /**
     * Attach a new window, removing the old one
     * This function initialize the view for windows and save it for essential windows.
     * [attachWindow] includes the operation done by [addEssentialWindow].
     */
    fun attachWindow(window: InputWindow) {
        cancelReveal?.invoke()
        attach(window, create(window), animate = true)
    }

    internal var dockInsetPx by mutableIntStateOf(0)
        private set
    internal val bodyHeight get() = (view.height - barHeightPx - dockInsetPx).coerceAtLeast(0)

    // The host spans the keyboard and its local bottom padding. Only scrolling text panels
    // use that extra space; keys and the candidate reveal keep the original body height.
    internal fun resize(body: Int, dock: Int) {
        val total = body + barHeightPx + dock
        if (view.layoutParams.height != total) view.updateLayoutParams { height = total }
        if (dockInsetPx == dock) return
        dockInsetPx = dock
        for (child in view.children) {
            val underDock = child === currentView &&
                (currentWindow as? InputWindow.ExtendedInputWindow<*>)?.scrollsUnderDock == true
            child.updateLayoutParams<FrameLayout.LayoutParams> { bottomMargin = if (underDock) 0 else dock }
        }
    }

    private fun panelParams(window: InputWindow) = FrameLayout.LayoutParams(view.matchParent, view.matchParent).apply {
        val panel = window as? InputWindow.ExtendedInputWindow<*>
        topMargin = barHeightPx - window.titleInsetPx
        bottomMargin = if (panel?.scrollsUnderDock == true) 0 else dockInsetPx
    }

    private fun create(window: InputWindow): View {
        if (window.scrollsUnderTitle) {
            window.titleInsetPx = barHeightPx
        }
        if (window is EssentialWindow) return essentialWindows[window.key]?.second ?: window.onCreateView()
            .also { essentialWindows[window.key] = window to it }
        scope += window
        return window.onCreateView()
    }

    private var cancelReveal: (() -> Unit)? = null

    /** Keep both live views until the drag settles. Only the committed window receives
     * onAttached and the window-change broadcast. The keyboard is always the lower layer. */
    internal fun stageReveal(target: InputWindow, behind: Boolean, cancel: () -> Unit): (Boolean) -> Unit {
        check(cancelReveal == null)
        val staged = create(target)
        val previous = checkNotNull(currentView)
        view.addView(staged, if (behind) 0 else -1, panelParams(target))
        cancelReveal = cancel
        return { commit ->
            cancelReveal = null
            previous.clipBounds = null
            staged.clipBounds = null
            if (commit) {
                attach(target, staged, animate = false)
            } else {
                view.removeView(staged)
                if (target !is EssentialWindow) {
                    target.onDetached()
                    scope -= target
                }
            }
        }
    }

    private fun attach(window: InputWindow, newView: View, animate: Boolean) {
        if (currentWindow != null) {
            val oldWindow = currentWindow!!
            val oldView = currentView!!
            if (animate) prepareAnimation(
                oldWindow.exitAnimation(window),
                window.enterAnimation(oldWindow),
                oldView,
                newView
            )
            // notify the window that it will be detached
            oldWindow.onDetached()
            // remove the old window from layout
            view.removeView(oldView)
            // broadcast the old window was removed from layout
            broadcaster.onWindowDetached(oldWindow)
            Timber.d("Detach ${oldWindow.javaClass.simpleName}")
            // finally remove the old window from scope only if it's not an essential window,
            if (oldWindow !is EssentialWindow)
                scope -= oldWindow
        }
        // call before attached for essential window
        if (window is EssentialWindow)
            window.beforeAttached()
        // add the new window to layout
        if (newView.parent == null) view.addView(newView, panelParams(window))
        currentView = newView
        Timber.d("Attach ${window.javaClass.simpleName}")
        // notify the window it was attached
        window.onAttached()
        currentWindow = window
        // broadcast the new window was added to layout
        broadcaster.onWindowAttached(window)
    }

    override val view: FrameLayout by lazy {
        object : FrameLayout(context) {
            init { id = R.id.input_window }

            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                // The underlap is visual only. Gestures already begun on the list may continue.
                if (event.actionMasked == MotionEvent.ACTION_DOWN && event.y >= height - dockInsetPx) return false
                return super.dispatchTouchEvent(event)
            }
        }
    }

    override fun onScopeSetupFinished(scope: DynamicScope) {
        this.scope = scope
    }

    fun isAttached(window: InputWindow) = currentWindow === window
}
