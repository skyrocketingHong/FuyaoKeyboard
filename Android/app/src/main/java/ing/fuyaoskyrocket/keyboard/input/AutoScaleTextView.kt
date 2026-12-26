/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.LocaleList
import android.text.StaticLayout
import android.text.Layout
import android.util.AttributeSet
import android.view.Gravity
import android.widget.TextView
import androidx.core.graphics.withSave
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Adapted from Gboard 18.8.3 AutoCenterScaleTextView.e/f, using the same measured
// ink rectangle for both axes. A narrow label must also fit a short key.
internal fun fitLabelScale(width: Int, height: Int, inkWidth: Float, inkHeight: Float): Float {
    if (width <= 0 || height <= 0) return 0f
    return minOf(1f, width / inkWidth.coerceAtLeast(1f), height / inkHeight.coerceAtLeast(1f))
}

internal fun fitLabelBaseline(
    preferred: Float, top: Int, height: Int, inkTop: Int, inkBottom: Int, scale: Float
): Float {
    val minBaseline = top - inkTop * scale
    val maxBaseline = top + height - inkBottom * scale
    // Rounding an exact fit may otherwise invert the interval by a fraction of a pixel.
    return preferred.coerceIn(minBaseline, maxOf(minBaseline, maxBaseline))
}

@SuppressLint("AppCompatCustomView")
class AutoScaleTextView @JvmOverloads constructor(
    context: Context?,
    attributeSet: AttributeSet? = null
) : TextView(context, attributeSet) {

    enum class Mode {
        /**
         * do not scale or ellipse text, overflow when cannot fit width
         */
        None,

        /**
         * only scale in X axis, makes text looks "condensed" or "slim"
         */
        Horizontal,

        /**
         * scale both in X and Y axis, align center vertically
         */
        Proportional
    }

    var scaleMode = Mode.None
        set(value) {
            if (field == value) return
            field = value
            needsCalculateTransform = true
            invalidate()
        }

    internal var useLetterMetrics = false
    private var letterHeight = 0
    private var needsMeasureText = true
    private val fontMetrics = Paint.FontMetrics()
    private val textBounds = Rect()
    private var measuredFontSize = 0f
    private var measuredTypeface: android.graphics.Typeface? = null
    private var measuredLocales: LocaleList? = null
    internal var fallback: Typeface? = null
        set(value) {
            if (field === value) return
            field = value
            invalidateTextMetrics()
        }
    private var fallbackLayout: StaticLayout? = null

    internal fun hasKeyboardGlyph(label: String) = paint.hasGlyph(label) ||
        fallback?.let { Paint(paint).apply { typeface = it }.hasGlyph(label) } == true

    private var needsCalculateTransform = true
    private var baselineX = 0.0f
    private var baselineY = 0.0f
    private var textScaleX = 1.0f
    private var textScaleY = 1.0f

    override fun setText(charSequence: CharSequence?, bufferType: BufferType) {
        if (charSequence == null || !text.contentEquals(charSequence)) {
            super.setText(charSequence, bufferType)
            invalidateTextMetrics()
        }
    }

    override fun setTypeface(tf: Typeface?) {
        val previous = paint.typeface
        super.setTypeface(tf)
        // TextView only requests layout when it owns a Layout. We measure and draw our own glyphs.
        if (previous !== paint.typeface) invalidateTextMetrics()
    }

    private fun invalidateTextMetrics() {
        needsMeasureText = true
        needsCalculateTransform = true
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        val heightSize = MeasureSpec.getSize(heightMeasureSpec)
        needsCalculateTransform = true
        val width = measureTextBounds().width() + paddingLeft + paddingRight
        val height = ceil(fontMetrics.bottom - fontMetrics.top + paddingTop + paddingBottom).toInt()
        val maxHeight = if (maxHeight >= 0) maxHeight else Int.MAX_VALUE
        val maxWidth = if (maxWidth >= 0) maxWidth else Int.MAX_VALUE
        setMeasuredDimension(
            measure(widthMode, widthSize, min(max(width, minimumWidth), maxWidth)),
            measure(heightMode, heightSize, min(max(height, minimumHeight), maxHeight))
        )
    }

    private fun measure(specMode: Int, specSize: Int, calculatedSize: Int): Int = when (specMode) {
        MeasureSpec.EXACTLY -> specSize
        MeasureSpec.AT_MOST -> min(calculatedSize, specSize)
        else -> calculatedSize
    }

    private fun measureTextBounds(): Rect {
        val paint = paint
        if (needsMeasureText || paint.textSize != measuredFontSize ||
            paint.typeface != measuredTypeface || paint.textLocales != measuredLocales
        ) {
            paint.getFontMetrics(fontMetrics)
            measuredFontSize = paint.textSize
            measuredTypeface = paint.typeface
            measuredLocales = paint.textLocales
            val label = text.toString()
            textBounds.setEmpty()
            if (useLetterMetrics) {
                // Use the cap height and descender for a common scale, without centering
                // individual letters on the font's (often asymmetric) extra line space.
                paint.getTextBounds("Hg", 0, 2, textBounds)
                letterHeight = textBounds.height()
                textBounds.setEmpty()
            }
            fallbackLayout = fallback?.let { paint.withFallback(label, it) }?.let { styled ->
                val width = ceil(Layout.getDesiredWidth(styled, paint)).toInt().coerceAtLeast(1)
                StaticLayout.Builder.obtain(styled, 0, styled.length, paint, width)
                    .setUseLineSpacingFromFallbacks(true).setIncludePad(false).setMaxLines(1).build()
            }
            val layout = fallbackLayout
            if (layout != null) {
                layout.computeDrawingBoundingBox().roundOut(textBounds)
                textBounds.offset(0, -layout.getLineBaseline(0))
                fontMetrics.ascent = min(fontMetrics.ascent, textBounds.top.toFloat())
                fontMetrics.descent = max(fontMetrics.descent, textBounds.bottom.toFloat())
                fontMetrics.top = min(fontMetrics.top, fontMetrics.ascent)
                fontMetrics.bottom = max(fontMetrics.bottom, fontMetrics.descent)
            } else paint.getTextBounds(label, 0, label.length, textBounds)
            if (label.codePointCount(0, label.length) > 1) {
                // Include advance width for strings with spacing and any overhanging glyphs.
                textBounds.left = min(0, textBounds.left)
                textBounds.right = max(layout?.width ?: ceil(paint.measureText(label)).toInt(), textBounds.right)
            }
            needsMeasureText = false
        }
        return textBounds
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (needsCalculateTransform || changed) {
            calculateTransform(right - left, bottom - top)
            needsCalculateTransform = false
        }
    }

    private fun calculateTransform(viewWidth: Int, viewHeight: Int) {
        val contentWidth = (viewWidth - paddingLeft - paddingRight).coerceAtLeast(0)
        val contentHeight = (viewHeight - paddingTop - paddingBottom).coerceAtLeast(0)
        val ink = measureTextBounds()
        val textWidth = ink.width().toFloat()
        textScaleX = when (scaleMode) {
            Mode.None -> 1f
            Mode.Horizontal -> min(1f, contentWidth / textWidth.coerceAtLeast(1f))
            Mode.Proportional -> fitLabelScale(contentWidth, contentHeight, textWidth,
                max(ink.height(), letterHeight).toFloat())
        }
        textScaleY = if (scaleMode == Mode.Proportional) textScaleX else 1f
        baselineX = calculateBaselineX(paddingLeft, contentWidth, ink.left.toFloat(), textWidth, textScaleX)
        // Start with a common font baseline, then keep overhangs and descenders inside the cell.
        val preferred = if (useLetterMetrics) calculateBaselineY(
            paddingTop, contentHeight, ink.top.toFloat(), ink.height().toFloat(), textScaleY
        ) else calculateBaselineY(
            paddingTop, contentHeight, fontMetrics.ascent, fontMetrics.descent - fontMetrics.ascent, textScaleY
        )
        baselineY = if (scaleMode == Mode.Proportional)
            fitLabelBaseline(preferred, paddingTop, contentHeight, ink.top, ink.bottom, textScaleY)
        else preferred
    }

    private fun calculateBaselineX(
        contentLeft: Int,
        contentWidth: Int,
        textLeft: Float,
        textWidth: Float,
        scaleX: Float
    ): Float {
        val scaledTextLeft = textLeft * scaleX
        val scaledTextWidth = textWidth * scaleX
        val horizontalGravity =
            Gravity.getAbsoluteGravity(gravity, layoutDirection) and Gravity.HORIZONTAL_GRAVITY_MASK
        val targetLeft: Float = @SuppressLint("RtlHardcoded") when (horizontalGravity) {
            Gravity.LEFT -> contentLeft.toFloat()
            Gravity.RIGHT -> contentLeft + contentWidth - scaledTextWidth
            else -> contentLeft + (contentWidth - scaledTextWidth) / 2.0f
        }
        return targetLeft - scaledTextLeft
    }

    private fun calculateBaselineY(
        contentTop: Int,
        contentHeight: Int,
        textTop: Float,
        textHeight: Float,
        scaleY: Float
    ): Float {
        val scaledTextTop = textTop * scaleY
        val scaledTextHeight = textHeight * scaleY
        val verticalGravity = gravity and Gravity.VERTICAL_GRAVITY_MASK
        val targetTop: Float = when (verticalGravity) {
            Gravity.TOP -> contentTop.toFloat()
            Gravity.BOTTOM -> contentTop + contentHeight - scaledTextHeight
            else -> contentTop + (contentHeight - scaledTextHeight) / 2.0f
        }
        return targetTop - scaledTextTop
    }

    override fun onDraw(canvas: Canvas) {
        if (needsCalculateTransform) {
            calculateTransform(width, height)
            needsCalculateTransform = false
        }
        val paint = paint
        paint.color = currentTextColor
        canvas.withSave {
            translate(scrollX.toFloat(), scrollY.toFloat())
            translate(baselineX, baselineY)
            scale(textScaleX, textScaleY)
            val layout = fallbackLayout
            if (layout == null) drawText(text.toString(), 0.0f, 0.0f, paint)
            else {
                translate(0f, -layout.getLineBaseline(0).toFloat())
                layout.draw(this)
            }
        }
    }

    override fun getBaseline(): Int {
        return baselineY.roundToInt()
    }
}
