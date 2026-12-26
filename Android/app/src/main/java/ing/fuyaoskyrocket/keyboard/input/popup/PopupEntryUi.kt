/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.popup

import ing.fuyaoskyrocket.keyboard.input.keyboard.classicRect
import android.os.SystemClock

import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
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

internal class PopupEntryUi(override val ctx: Context, private val theme: Theme) : Ui {
    private val label = view(::AutoScaleTextView) {
        scaleMode = AutoScaleTextView.Mode.Proportional
        gravity = gravityCenter
        setTextColor(theme.popupTextColor)
    }
    override val root = FrameLayout(ctx).apply {
        addView(label)
    }
    private var owner: KeyView? = null
    private var lastShow = 0L
    private val finishClassic = Runnable { if (closing) onClosed?.invoke() }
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
        root.removeCallbacks(finishClassic)
        root.animate().cancel()
    }

    fun show(key: KeyView, face: Rect, outer: Rect, content: String) {
        val resume = owner === key
        if (!resume) clear()
        owner = key
        cancelRetraction()
        lastShow = SystemClock.uptimeMillis()
        val classic = key.face.skin == KeyboardSkin.Classic
        label.applyKeyboardFont(if (classic) KeyboardWeight.Regular else KeyboardWeight.Medium)
        label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, (if (classic) 23f else 28f) * AppPrefs.getInstance().keyboard.labelScale)
        if (classic) {
            val width = minOf(ctx.dp(38), outer.width())
            val height = minOf(ctx.dp(116), face.bottom - outer.top)
            root.layoutParams = FrameLayout.LayoutParams(width, height).apply {
                leftMargin = bubbleHeadLeft(face.centerX(), width, outer.left, outer.right) - outer.left
                topMargin = face.bottom - outer.top - height
            }
            root.background = classicRect(theme.popupBackgroundColor, key.face.radius)
            root.elevation = ctx.dp(2f)
            // Classic keeps the platform's black shadow.
            root.outlineSpotShadowColor = Color.BLACK
            root.outlineAmbientShadowColor = Color.BLACK
            root.alpha = 1f
            root.scaleX = 1f
            root.scaleY = 1f
            root.translationY = 0f
            label.layoutParams = FrameLayout.LayoutParams(width, minOf(ctx.dp(48), height))
            label.text = content
            return
        }
        val width = maxOf(face.width() + ctx.dp(14), ctx.dp(50)).coerceAtMost(outer.width())
        val head = minOf(ctx.dp(50), maxOf(face.top - outer.top, face.height() / 2))
        val left = bubbleHeadLeft(face.centerX(), width, outer.left, outer.right)
        val top = maxOf(outer.top, face.top - head - ctx.dp(5))
        val height = face.bottom - top
        face.offset(-left, -top)
        collapsed = (face.width().toFloat() / width).coerceIn(.1f, 1f)
        root.layoutParams = FrameLayout.LayoutParams(width, height).apply {
            leftMargin = left - outer.left
            topMargin = top - outer.top
        }
        root.elevation = ctx.dp(4f)
        // The same slate shadow SoftPreeditView casts, instead of the pure black default.
        root.outlineSpotShadowColor = 0xff38455a.toInt()
        root.outlineAmbientShadowColor = 0xff38455a.toInt()
        root.background = KeyPopupBubbleDrawable(key.face, face, head)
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
        if (owner?.face?.skin == KeyboardSkin.Classic || !KeyboardMotion.shouldAnimate()) return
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
        if (owner?.face?.skin == KeyboardSkin.Classic) {
            root.postDelayed(finishClassic, (100L - (SystemClock.uptimeMillis() - lastShow)).coerceAtLeast(0))
        } else root.postDelayed(retract, 45L)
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
