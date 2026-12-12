/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.popup

import android.content.Context
import android.graphics.Rect
import android.widget.ImageView
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef
import ing.fuyaoskyrocket.keyboard.input.keyboardIcon
import ing.fuyaoskyrocket.keyboard.utils.ContinuousRoundRectDrawable
import kotlin.math.floor
import splitties.dimensions.dp
import splitties.resources.drawable
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.imageDrawable

class PopupMenuUi(
    override val ctx: Context,
    theme: Theme,
    outerBounds: Rect,
    triggerBounds: Rect,
    onDismissSelf: PopupContainerUi.() -> Unit = {},
    private val items: Array<KeyDef.Popup.Menu.Item>
) : PopupContainerUi(ctx, theme, outerBounds, triggerBounds, onDismissSelf) {

    private val keySize = minOf(ctx.dp(48), outerBounds.width() / items.size).coerceAtLeast(1)
    private val activeBackground = ContinuousRoundRectDrawable(theme.genericActiveBackgroundColor, ctx.dp(12f))

    private val columnCount = items.size
    private val focusColumn =
        calcInitialFocusedColumn(columnCount, keySize, outerBounds, triggerBounds)

    override val offsetX = ((triggerBounds.width() - keySize) / 2 - keySize * focusColumn)
        .coerceIn(outerBounds.left - triggerBounds.left,
            maxOf(outerBounds.left, outerBounds.right - keySize * columnCount) - triggerBounds.left)
    override val offsetY = maxOf(outerBounds.top - triggerBounds.top, -keySize - ctx.dp(4))

    private val columnOrder = createColumnOrder(columnCount, focusColumn)

    private var focusedIndex = columnOrder[focusColumn]

    private val keyViews = items.map {
        imageView {
            contentDescription = ctx.getString(it.label)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            imageDrawable = drawable(theme.keyboardIcon(it.icon))!!.mutate().apply {
                setTint(theme.popupTextColor)
            }
        }
    }

    init {
        markFocus(focusedIndex)
    }

    override val root = horizontalLayout root@{
        background = ContinuousRoundRectDrawable(theme.popupBackgroundColor, ctx.dp(12f))
        elevation = ctx.dp(4f)
        for (i in 0 until columnCount) {
            val view = keyViews[columnOrder[i]]
            add(view, lParams(keySize, keySize))
        }
    }

    private fun markFocus(index: Int) {
        keyViews.getOrNull(index)?.apply {
            background = activeBackground
            drawable?.setTint(theme.genericActiveForegroundColor)
        }
    }

    private fun markInactive(index: Int) {
        keyViews.getOrNull(index)?.apply {
            background = null
            drawable?.setTint(theme.popupTextColor)
        }
    }

    override fun onChangeFocus(x: Float, y: Float): Boolean {
        var newColumn = floor(x / keySize).toInt()
        if (newColumn < -2 || newColumn > columnCount + 1) {
            onDismissSelf(this)
            return true
        }
        newColumn = limitIndex(newColumn, columnCount)
        val newFocus = columnOrder[newColumn]
        if (newFocus < keyViews.size) {
            markInactive(focusedIndex)
            markFocus(newFocus)
            focusedIndex = newFocus
        }
        return false
    }

    override fun onTrigger() = items.getOrNull(focusedIndex)?.action
}
