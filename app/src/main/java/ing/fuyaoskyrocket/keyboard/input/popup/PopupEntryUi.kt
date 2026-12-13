/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.popup

import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs

import android.content.Context
import android.graphics.Rect
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.FrameLayout
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.AutoScaleTextView
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.KeyboardWeight
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyView
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.view
import splitties.views.gravityCenter

internal fun bubbleHeadLeft(center: Int, width: Int, outerLeft: Int, outerRight: Int): Int =
    (center - width / 2).coerceIn(outerLeft, maxOf(outerLeft, outerRight - width))

internal class PopupEntryUi(override val ctx: Context, theme: Theme) : Ui {
    private val label = view(::AutoScaleTextView) {
        applyKeyboardFont(KeyboardWeight.Medium) { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 28f * AppPrefs.getInstance().keyboard.labelScale)
        scaleMode = AutoScaleTextView.Mode.Proportional
        gravity = gravityCenter
        setTextColor(theme.popupTextColor)
    }
    override val root = FrameLayout(ctx).apply {
        addView(label)
    }
    private var owner: KeyView? = null
    private var collapsed = 1f
    var closing = false
        private set

    private var onClosed: (() -> Unit)? = null
    private val retract = Runnable {
        root.animate().alpha(0f).scaleX(collapsed).scaleY(.72f).translationY(ctx.dp(6f))
            .setDuration(70L).setInterpolator(KeyboardMotion.STANDARD_DECELERATE)
            .withEndAction { if (closing) onClosed?.invoke() }.start()
    }

    private fun cancelRetraction() {
        closing = false
        onClosed = null
        root.removeCallbacks(retract)
        root.animate().cancel()
    }

    fun show(key: KeyView, face: Rect, outer: Rect, content: String) {
        val resume = owner === key
        if (!resume) clear()
        owner = key
        cancelRetraction()
        val width = maxOf(face.width() + ctx.dp(14), ctx.dp(50)).coerceAtMost(outer.width())
        val head = minOf(ctx.dp(50), maxOf(face.top - outer.top, face.height() / 2))
        val left = bubbleHeadLeft(face.centerX(), width, outer.left, outer.right)
        val top = maxOf(outer.top, face.top - head - ctx.dp(5))
        val height = face.bottom - top + if (key.castsShadow) ctx.dp(1) else 0
        face.offset(-left, -top)
        collapsed = (face.width().toFloat() / width).coerceIn(.1f, 1f)
        root.layoutParams = FrameLayout.LayoutParams(width, height).apply {
            leftMargin = left - outer.left
            topMargin = top - outer.top
        }
        root.elevation = if (key.skin == KeyboardSkin.Classic) 0f else ctx.dp(4f)
        root.background = KeyPopupBubbleDrawable(key, face, head)
        label.layoutParams = FrameLayout.LayoutParams(width, minOf(head, height))
        label.text = content
        key.previewVisible(true)
        root.pivotX = face.exactCenterX()
        root.pivotY = height.toFloat()
        val animate = KeyboardMotion.shouldAnimate()
        if (!resume || !animate) {
            root.alpha = 1f
            root.scaleX = if (animate) collapsed else 1f
            root.scaleY = if (animate) .72f else 1f
            root.translationY = if (animate) ctx.dp(6f) else 0f
        }
        if (animate) root.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
            .setInterpolator(KeyboardMotion.STANDARD_DECELERATE).setDuration(60L).start()
    }

    fun setText(text: String) {
        if (closing || label.text.toString() == text) return
        label.text = text
        if (!KeyboardMotion.shouldAnimate()) return
        label.animate().cancel()
        label.scaleX = .92f
        label.scaleY = .92f
        label.animate().scaleX(1f).scaleY(1f).setDuration(70L)
            .setInterpolator(KeyboardMotion.STANDARD_DECELERATE).start()
    }

    fun dismiss(done: () -> Unit) {
        if (closing) return
        closing = true
        if (!KeyboardMotion.shouldAnimate()) return done()
        onClosed = done
        root.postDelayed(retract, 45L)
    }

    fun clear() {
        cancelRetraction()
        label.animate().cancel()
        label.scaleX = 1f
        label.scaleY = 1f
        owner?.previewVisible(false)
        owner = null
    }
}
