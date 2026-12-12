/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.preedit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.SpannedString
import android.text.style.ReplacementSpan
import android.view.View
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.text.buildSpannedString
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardForeground
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.utils.ContinuousRoundRectDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalLayout

open class PreeditUi(
    override val ctx: Context,
    private val theme: Theme,
    private val setupTextView: (TextView.() -> Unit)? = null
) : Ui {

    // Use the live text paint, including the selected segment's foreground and current font.
    private val cursorSpan = object : ReplacementSpan() {
        private val width = ctx.dp(1).coerceAtLeast(1)
        override fun getSize(
            paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?
        ) = width

        override fun draw(
            canvas: Canvas, text: CharSequence, start: Int, end: Int,
            x: Float, top: Int, y: Int, bottom: Int, paint: Paint
        ) {
            canvas.drawRect(x, y + paint.ascent(), x + width, y + paint.descent(), paint)
        }
    }

    private fun createTextView() = textView {
        setTextColor(theme.keyTextColor)
        textSize = 16f
        setupTextView?.invoke(this)
        applyKeyboardFont()
    }

    private val upView = createTextView()

    private val downView = createTextView()

    var visible = false
        private set

    override val root: View = verticalLayout {
        add(upView, lParams())
        add(downView, lParams())
    }

    private var bubbleStyle: PreeditStyle? = null

    // The hardware-keyboard candidate window has its own dimensions and never opts in.
    internal fun applyBubbleStyle(style: PreeditStyle) {
        if (style == bubbleStyle) return
        val fill = ColorUtils.setAlphaComponent(style.surface(theme), style.alpha)
        val ink = style.ink(theme)
        val opposite = keyboardForeground(ink, Color.WHITE)
        // A translucent bubble sits over arbitrary app content, outside the keyboard panel.
        val shadow = style.alpha == 0 ||
            ColorUtils.calculateContrast(ink, ColorUtils.compositeColors(fill, Color.WHITE)) < 4.5 ||
            ColorUtils.calculateContrast(ink, ColorUtils.compositeColors(fill, Color.BLACK)) < 4.5
        fun TextView.configure() {
            if (bubbleStyle == null) {
                setSingleLine(true)
                includeFontPadding = false
                setFallbackLineSpacing(true)
            }
            setTextColor(ink)
            textSize = style.fontSp.toFloat()
            if (shadow) setShadowLayer(ctx.dp(1.5f), 0f, 0f, opposite)
            else setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        upView.configure()
        downView.configure()
        bubbleStyle = style
        val x = ctx.dp(style.horizontalDp)
        val y = ctx.dp(style.verticalDp)
        root.setPadding(x, y, x, y)
        root.background = if (style.alpha == 0) null else ContinuousRoundRectDrawable(
            fill, ctx.dp(style.radiusDp.toFloat()), strokeWidth = ctx.dp(1),
            strokeColor = ColorUtils.setAlphaComponent(ink, style.alpha / 8)
        )
        root.elevation = if (style.alpha == 0) 0f else ctx.dp(2f)
    }

    private fun updateTextView(view: TextView, str: CharSequence, visible: Boolean) {
        view.text = str
        view.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun clear() {
        visible = false
        updateTextView(upView, "", false)
        updateTextView(downView, "", false)
    }

    fun update(inputPanel: RimeEvent.InputPanelEvent.Data) {
        val activeBkg = theme.genericActiveBackgroundColor
        val upString: SpannedString
        val upCursor: Int
        if (inputPanel.auxUp.isEmpty()) {
            upString = inputPanel.preedit.toSpannedString(activeBkg, theme.genericActiveForegroundColor)
            upCursor = inputPanel.preedit.cursor
        } else {
            upString = buildSpannedString {
                append(inputPanel.auxUp.toSpannedString(activeBkg, theme.genericActiveForegroundColor))
                append(inputPanel.preedit.toSpannedString(activeBkg, theme.genericActiveForegroundColor))
            }
            upCursor = inputPanel.preedit.cursor.let {
                if (it < 0) it
                else inputPanel.auxUp.length + it
            }
        }
        val downString = inputPanel.auxDown.toSpannedString(activeBkg, theme.genericActiveForegroundColor)
        val hasUp = upString.isNotEmpty()
        val hasDown = downString.isNotEmpty()
        visible = hasUp || hasDown
        if (!visible) {
            clear()
            return
        }
        val caret = preeditCaret(upString, upCursor)
        val upStringWithCursor = if (caret == upString.length) upString else SpannableStringBuilder(upString).apply {
            // Inserting in a single span buffer keeps selections that cross the caret intact.
            insert(caret, "|")
            setSpan(cursorSpan, caret, caret + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        updateTextView(upView, upStringWithCursor, hasUp)
        updateTextView(downView, downString, hasDown)
        if (bubbleStyle != null) {
            if (hasUp) upView.bringPointIntoView(caret)
            if (hasDown) downView.bringPointIntoView(downString.length)
        }
    }
}

internal fun preeditCaret(text: CharSequence, cursor: Int): Int = when {
    cursor !in text.indices -> text.length
    cursor > 0 && text[cursor].isLowSurrogate() && text[cursor - 1].isHighSurrogate() -> cursor - 1
    else -> cursor
}
