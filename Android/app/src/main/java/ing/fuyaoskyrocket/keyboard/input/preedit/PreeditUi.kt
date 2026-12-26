/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.preedit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.SpannedString
import android.text.style.ReplacementSpan
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.text.buildSpannedString
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardForeground
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import kotlin.math.roundToInt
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
        private val width get() = (if (bubbleStyle == null) ctx.dp(1) else ctx.dp(1.5f).roundToInt()).coerceAtLeast(1)
        override fun getSize(
            paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?
        ) = width

        override fun draw(
            canvas: Canvas, text: CharSequence, start: Int, end: Int,
            x: Float, top: Int, y: Int, bottom: Int, paint: Paint
        ) {
            val original = paint.color
            if (bubbleStyle != null && original == ink) paint.color = caretColor
            // A rounded capsule instead of a hairline bar, kept inside the line's ascent and descent.
            canvas.drawRoundRect(x, y + paint.ascent() + 1f, x + width, y + paint.descent() - 1f,
                width / 2f, width / 2f, paint)
            paint.color = original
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
    private var ink = theme.keyTextColor
    private var caretColor = ink
    private var activeBkg = theme.genericActiveBackgroundColor
    private var activeInk = theme.genericActiveForegroundColor

    // The hardware-keyboard candidate window has its own dimensions and never opts in.
    internal fun applyBubbleStyle(style: PreeditStyle) {
        if (style == bubbleStyle) return
        val fill = ColorUtils.setAlphaComponent(style.surface(theme), style.alpha)
        ink = style.ink(theme)
        val surface = style.surface(theme) or Color.BLACK
        val accent = theme.genericActiveBackgroundColor or Color.BLACK
        caretColor = keyboardForeground(surface, accent)
        activeBkg = ColorUtils.blendARGB(surface, caretColor, .22f)
        activeInk = keyboardForeground(activeBkg, ink)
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
        // A light bubble gets a faint dark rim; a dark one keeps the soft light rim.
        val rim = if (ColorUtils.calculateLuminance(surface) > 0.5)
            ColorUtils.setAlphaComponent(ink, (style.alpha * 0.14f).roundToInt())
        else ColorUtils.setAlphaComponent(Color.WHITE, (style.alpha * 0.24f).roundToInt())
        root.background = if (style.alpha == 0) null else GradientDrawable().apply {
            setColor(fill)
            cornerRadius = ctx.dp(style.radiusDp.toFloat())
            setStroke(ctx.dp(.5f).roundToInt().coerceAtLeast(1), rim)
        }
    }

    private fun updateTextView(view: TextView, str: CharSequence, visible: Boolean) {
        view.text = str
        view.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private var source = ""
    private var prefix = 0
    private var insertedCursor = -1

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    internal fun enableEditing(move: (String, Int) -> Unit) {
        var last = -1
        root.setOnTouchListener { _, event ->
            if (source.isEmpty() || upView.layout == null) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> last = -1
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> Unit
                else -> return@setOnTouchListener true
            }
            val x = event.x - upView.left
            val hit = upView.getOffsetForPosition(x, event.y - upView.top)
            val offset = preeditHit(source, hit, prefix, insertedCursor)
            if (last != offset) {
                last = offset
                move(source, offset)
            }
            true
        }
    }

    fun clear() {
        source = ""
        visible = false
        updateTextView(upView, "", false)
        updateTextView(downView, "", false)
    }

    fun update(inputPanel: RimeEvent.InputPanelEvent.Data) {
        val upString: SpannedString
        val upCursor: Int
        if (inputPanel.auxUp.isEmpty()) {
            upString = inputPanel.preedit.toSpannedString(activeBkg, activeInk)
            upCursor = inputPanel.preedit.cursor
        } else {
            upString = buildSpannedString {
                append(inputPanel.auxUp.toSpannedString(activeBkg, activeInk))
                append(inputPanel.preedit.toSpannedString(activeBkg, activeInk))
            }
            upCursor = inputPanel.preedit.cursor.let {
                if (it < 0) it
                else inputPanel.auxUp.length + it
            }
        }
        val downString = inputPanel.auxDown.toSpannedString(activeBkg, activeInk)
        val hasUp = upString.isNotEmpty()
        val hasDown = downString.isNotEmpty()
        visible = hasUp || hasDown
        if (!visible) {
            clear()
            return
        }
        val caret = preeditCaret(upString, upCursor)
        val showTail = bubbleStyle != null && hasUp && upCursor == upString.length
        val upStringWithCursor = if (caret == upString.length && !showTail) upString else SpannableStringBuilder(upString).apply {
            // Inserting in a single span buffer keeps selections that cross the caret intact.
            insert(caret, "|")
            setSpan(cursorSpan, caret, caret + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        source = inputPanel.preedit.toString()
        prefix = inputPanel.auxUp.length
        insertedCursor = if (upStringWithCursor.length > upString.length) caret else -1
        updateTextView(upView, upStringWithCursor, hasUp)
        updateTextView(downView, downString, hasDown)
        if (bubbleStyle != null) {
            if (hasUp) upView.bringPointIntoView(if (showTail) caret + 1 else caret)
            if (hasDown) downView.bringPointIntoView(downString.length)
        }
    }
}

internal fun preeditHit(source: String, hit: Int, prefix: Int, inserted: Int): Int {
    val offset = hit - prefix - if (inserted >= 0 && hit > inserted) 1 else 0
    return source.codePointCount(0, preeditCaret(source, offset.coerceIn(0, source.length)))
}

internal fun preeditCaret(text: CharSequence, cursor: Int): Int = when {
    cursor !in text.indices -> text.length
    cursor > 0 && text[cursor].isLowSurrogate() && text[cursor - 1].isHighSurrogate() -> cursor - 1
    else -> cursor
}
