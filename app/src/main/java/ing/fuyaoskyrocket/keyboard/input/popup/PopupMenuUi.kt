/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.popup

import android.content.Context
import android.graphics.Rect
import android.view.ViewOutlineProvider
import android.widget.ImageView
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.GlassRole
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef
import ing.fuyaoskyrocket.keyboard.input.keyboard.frostedSurface
import ing.fuyaoskyrocket.keyboard.utils.ContinuousRoundRectDrawable
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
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

    // A padded shell frames the keys with a concentric corner and carries the shadow.
    // Everything inside keeps its place, so the shell moves outward by the padding.
    private val pad = ctx.dp(4)
    private val inner = Rect(outerBounds).apply { inset(pad, pad) }
    private val keySize = minOf(ctx.dp(48), inner.width() / items.size).coerceAtLeast(1)
    private val activeBackground = ContinuousRoundRectDrawable(theme.genericActiveBackgroundColor, ctx.dp(12f))
    private val shell = ContinuousRoundRectDrawable(
        theme.frostedSurface(theme.popupBackgroundColor, GlassRole.Popup), ctx.dp(12f) + pad,
        strokeWidth = maxOf(1, ctx.dp(0.75f).roundToInt()),
        strokeColor = if (theme.isDark) 0x26ffffff else 0x18000000
    )

    private val columnCount = items.size
    private val focusColumn =
        calcInitialFocusedColumn(columnCount, keySize, inner, triggerBounds)

    // The keys keep their place and the shell moves outward; its lower edge stays 4 dp
    // above the trigger instead of resting on it.
    override val offsetX = ((triggerBounds.width() - keySize) / 2 - keySize * focusColumn)
        .coerceIn(inner.left - triggerBounds.left,
            maxOf(inner.left, inner.right - keySize * columnCount) - triggerBounds.left) - pad
    override val offsetY = maxOf(inner.top - triggerBounds.top, -keySize - pad - ctx.dp(4)) - pad

    private val columnOrder = createColumnOrder(columnCount, focusColumn)

    private var focusedIndex = columnOrder[focusColumn]

    private val keyViews = items.map {
        imageView {
            contentDescription = ctx.getString(it.label)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            imageDrawable = drawable(it.icon)!!.mutate().apply {
                setTint(theme.popupTextColor)
            }
        }
    }

    init {
        markFocus(focusedIndex)
    }

    override val root = horizontalLayout root@{
        background = shell
        setPadding(pad, pad, pad, pad)
        outlineProvider = ViewOutlineProvider.BACKGROUND
        // The same slate shadow SoftPreeditView casts, instead of the pure black default.
        outlineSpotShadowColor = 0xff38455a.toInt()
        outlineAmbientShadowColor = 0xff38455a.toInt()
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
        // The shell's padding is not part of the key row.
        var newColumn = floor((x - pad) / keySize).toInt()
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
