/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.popup

import android.graphics.Rect
import android.view.View
import androidx.core.view.doOnLayout
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.dependency.context
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyView
import java.util.LinkedList
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.UniqueComponent
import org.mechdancer.dependency.manager.ManagedHandler
import org.mechdancer.dependency.manager.managedHandler
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.wrapContent

class PopupComponent :
    UniqueComponent<PopupComponent>(), Dependent, ManagedHandler by managedHandler() {

    private val context by manager.context()
    private val theme by manager.theme()

    private val showingEntryUi = HashMap<Int, PopupEntryUi>()
    private val freeEntryUi = LinkedList<PopupEntryUi>()

    private val showingContainerUi = HashMap<Int, PopupContainerUi>()

    private val rootLocation = intArrayOf(0, 0)
    private val rootBounds: Rect = Rect()

    val root by lazy {
        context.frameLayout {
            // we want (0, 0) at top left
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            isClickable = false
            isFocusable = false

            addOnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
                val (x, y) = rootLocation.also { v.getLocationInWindow(it) }
                val width = right - left
                val height = bottom - top
                rootBounds.set(x, y, x + width, y + height)
            }
        }
    }

    private fun showPopup(viewId: Int, content: String, key: KeyView) {
        if (rootBounds.isEmpty) return
        val face = key.faceBounds
        if (face.isEmpty || !rootBounds.contains(face)) return
        if (showingContainerUi.containsKey(viewId)) return
        showingEntryUi.filter { it.key != viewId && it.value.closing }.forEach { (id, entry) ->
            dismissPopupEntry(id, entry)
        }
        val popup = showingEntryUi.getOrPut(viewId) {
            freeEntryUi.poll() ?: PopupEntryUi(context, theme)
        }
        popup.show(key, face, rootBounds, content)
        if (popup.root.parent == null) root.addView(popup.root)
    }

    private fun updatePopup(viewId: Int, content: String) {
        showingEntryUi[viewId]?.setText(content)
    }

    private fun showKeyboard(viewId: Int, keyboard: KeyDef.Popup.Keyboard, bounds: Rect) {
        var keys: Array<String>
        var labels: Array<String>
        when (keyboard) {
            is KeyDef.Popup.Keyboard.Preset -> {
                val preset = PopupPreset[keyboard.label] ?: return
                keys = preset
                labels = keys
            }
            is KeyDef.Popup.Keyboard.Explicit -> {
                keys = keyboard.items
                labels = keyboard.items
            }
        }
        if (keys.isEmpty() || rootBounds.isEmpty) return
        showingEntryUi[viewId]?.let { dismissPopupEntry(viewId, it) }
        val keyHeight = context.dp(52)
        val keyboardUi = PopupKeyboardUi(
            context,
            theme,
            rootBounds,
            bounds,
            { dismissPopup(viewId) },
            context.dp(12f),
            minOf(context.dp(55), rootBounds.width().coerceAtLeast(1)),
            keyHeight,
            bounds.height() + keyHeight + context.dp(4),
            keys,
            labels
        )
        showPopupContainer(viewId, keyboardUi)
    }

    private fun showMenu(viewId: Int, menu: KeyDef.Popup.Menu, bounds: Rect) {
        showingEntryUi[viewId]?.let {
            dismissPopupEntry(viewId, it)
        }
        if (menu.items.isEmpty() || rootBounds.isEmpty) return
        val menuUi = PopupMenuUi(
            context,
            theme,
            rootBounds,
            bounds,
            { dismissPopup(viewId) },
            menu.items,
        )
        showPopupContainer(viewId, menuUi)
    }

    private fun showPopupContainer(viewId: Int, ui: PopupContainerUi) {
        dismissPopupContainer(viewId)
        root.apply {
            add(ui.root, lParams(wrapContent, wrapContent) {
                leftMargin = ui.triggerBounds.left + ui.offsetX - rootBounds.left
                topMargin = ui.triggerBounds.top + ui.offsetY - rootBounds.top
            })
        }
        showingContainerUi[viewId] = ui
        if (KeyboardMotion.shouldAnimate()) ui.root.doOnLayout { panel ->
            panel.pivotX = ui.triggerBounds.exactCenterX() - ui.triggerBounds.left - ui.offsetX
            panel.pivotY = panel.height.toFloat()
            panel.scaleX = .9f
            panel.scaleY = .9f
            panel.alpha = 0f
            panel.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(120L)
                .setInterpolator(KeyboardMotion.EMPHASIZED_DECELERATE).start()
        }
    }

    private fun changeFocus(viewId: Int, x: Float, y: Float): Boolean {
        return showingContainerUi[viewId]?.changeFocus(x, y) ?: false
    }

    private fun triggerFocused(viewId: Int): KeyAction? {
        return showingContainerUi[viewId]?.onTrigger()
    }

    private fun dismissPopup(viewId: Int) {
        dismissPopupContainer(viewId)
        showingEntryUi[viewId]?.let { popup ->
            popup.dismiss { dismissPopupEntry(viewId, popup) }
        }
    }

    private fun dismissPopupContainer(viewId: Int) {
        showingContainerUi[viewId]?.also {
            showingContainerUi.remove(viewId)
            it.root.animate().cancel()
            root.removeView(it.root)
        }
    }

    private fun dismissPopupEntry(viewId: Int, popup: PopupEntryUi) {
        if (!showingEntryUi.remove(viewId, popup)) return
        popup.clear()
        root.removeView(popup.root)
        freeEntryUi.add(popup)
    }

    fun dismissAll() {
        showingContainerUi.keys.toList().forEach(::dismissPopupContainer)
        showingEntryUi.toMap().forEach { (id, popup) -> dismissPopupEntry(id, popup) }
    }

    val listener = PopupActionListener { action ->
        with(action) {
            when (this) {
                is PopupAction.ChangeFocusAction -> outResult = changeFocus(viewId, x, y)
                is PopupAction.DismissAction -> dismissPopup(viewId)
                is PopupAction.PreviewAction -> showPopup(viewId, content, key)
                is PopupAction.PreviewUpdateAction -> updatePopup(viewId, content)
                is PopupAction.ShowKeyboardAction -> showKeyboard(viewId, keyboard, bounds)
                is PopupAction.ShowMenuAction -> showMenu(viewId, menu, bounds)
                is PopupAction.TriggerAction -> outAction = triggerFocused(viewId)
            }
        }
    }
}
