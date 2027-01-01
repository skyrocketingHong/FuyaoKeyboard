/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.wm

import ing.fuyaoskyrocket.ui.motion.InputMotion
import android.graphics.Canvas
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.children
import androidx.core.view.updateLayoutParams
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
import timber.log.Timber

/** The window only reserves the local strip. The panel reaches behind the vendor strip
 * as well, so scrolling content and its safe padding grow by exactly the same amount. */
internal data class PanelBottom(val local: Int = 0, val outside: Int = 0) {
    val contentInset get() = local + outside
    val bottomMargin get() = -outside
    fun touchEnd(height: Int) = (height - local).coerceAtLeast(0)
}

class InputWindowManager(internal val barHeightPx: Int) : UniqueViewComponent<InputWindowManager, FrameLayout>(),
    InputBroadcastReceiver {

    private val context by manager.context()
    private val broadcaster: InputBroadcaster by manager.must()
    private lateinit var scope: DynamicScope

    private val essentialWindows = mutableMapOf<EssentialWindow.Key, Pair<InputWindow, View?>>()

    internal var currentWindow: InputWindow? = null
        private set
    private var currentView: View? = null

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

    private var bottom = PanelBottom()
    internal var dockInsetPx by mutableIntStateOf(0)
        private set
    internal val bodyHeight get() = bottom.touchEnd(view.height - barHeightPx)

    // A reveal can resize while both windows are mounted. Keep each child's own insets.
    private class PanelParams(val window: InputWindow) : FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)

    internal fun resize(body: Int, dock: Int, outside: Int = bottom.outside) {
        val total = body + barHeightPx + dock
        if (view.layoutParams.height != total) view.updateLayoutParams { height = total }
        if (bottom.local == dock && bottom.outside == outside) return
        bottom = PanelBottom(dock, outside)
        dockInsetPx = bottom.contentInset
        for (child in view.children) {
            val params = child.layoutParams as PanelParams
            if (params.bottomMargin != bottom.bottomMargin) {
                params.bottomMargin = bottom.bottomMargin
                child.layoutParams = params
            }
            params.window.onDockInsetChanged(child, dockInsetPx)
        }
        if (dockExtension.layoutParams.height != outside) dockExtension.updateLayoutParams { height = outside }
    }

    private fun panelParams(window: InputWindow, child: View) = PanelParams(window).apply {
        topMargin = barHeightPx - window.titleInsetPx
        bottomMargin = this@InputWindowManager.bottom.bottomMargin
        window.onDockInsetChanged(child, dockInsetPx)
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
    internal val revealing get() = cancelReveal != null

    /** Keep both live views until the drag settles. Only the committed window receives
     * onAttached and the window-change broadcast. The keyboard is always the lower layer. */
    internal fun stageReveal(target: InputWindow, behind: Boolean, cancel: () -> Unit): (Boolean) -> Unit {
        check(cancelReveal == null)
        val staged = create(target)
        val previous = checkNotNull(currentView)
        view.addView(staged, if (behind) 0 else -1, panelParams(target, staged))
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
            if (animate && KeyboardMotion.shouldAnimate()) InputMotion.changePanels(
                view,
                incoming = newView.takeIf { window.animateEnter(oldWindow) },
                outgoing = oldView.takeIf { oldWindow.animateExit(window) },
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
        if (newView.parent == null) view.addView(newView, panelParams(window, newView))
        currentView = newView
        dockExtension.invalidate()
        Timber.d("Attach ${window.javaClass.simpleName}")
        // notify the window it was attached
        window.onAttached()
        currentWindow = window
        // broadcast the new window was added to layout
        broadcaster.onWindowAttached(window)
    }

    // The IME clips this host at the vendor row. Reuse the active child's hardware
    // display list in the uncovered strip of the same backdrop. Never capture the
    // editor or attach another interactive copy of a clipboard or candidate list.
    internal val dockExtension: View by lazy {
        object : View(context) {
            init {
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, 0, Gravity.BOTTOM)
            }

            override fun onDraw(canvas: Canvas) {
                val child = currentView ?: return
                if (!canvas.isHardwareAccelerated || !host.isShown || child.parent !== host ||
                    parent?.parent === host.parent ||
                    child.bottom <= host.height || height == 0 || this@InputWindowManager.bottom.outside == 0) return
                val save = canvas.save()
                canvas.clipRect(0, 0, width, height)
                canvas.translate(host.left.toFloat(), -host.height.toFloat())
                host.drawExtension(canvas, child)
                canvas.restoreToCount(save)
            }
        }
    }

    private inner class PanelHost : FrameLayout(this@InputWindowManager.context) {
        init { id = R.id.input_window }

        fun drawExtension(canvas: Canvas, child: View) {
            drawChild(canvas, child, drawingTime)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            if (this@InputWindowManager.bottom.outside > 0) dockExtension.invalidate()
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            // The underlap is visual only. Gestures already begun on the list may continue.
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                if (event.y >= this@InputWindowManager.bottom.touchEnd(height)) return false
                // A staged grid is visible before it owns any commands or key presses.
                if (revealing) return true
            }
            return super.dispatchTouchEvent(event)
        }
    }

    private val host by lazy { PanelHost() }
    override val view: FrameLayout get() = host

    override fun onScopeSetupFinished(scope: DynamicScope) {
        this.scope = scope
    }

    fun isAttached(window: InputWindow) = currentWindow === window
}
