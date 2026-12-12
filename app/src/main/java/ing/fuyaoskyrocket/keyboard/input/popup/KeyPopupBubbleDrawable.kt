package ing.fuyaoskyrocket.keyboard.input.popup

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.input.keyboard.GlassRole
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyView
import ing.fuyaoskyrocket.keyboard.input.keyboard.classicKeyEdgeColor
import ing.fuyaoskyrocket.keyboard.input.keyboard.frostedSurface
import ing.fuyaoskyrocket.keyboard.utils.addCorner
import ing.fuyaoskyrocket.keyboard.utils.continuousRadius
import splitties.dimensions.dp

internal class KeyPopupBubbleDrawable(
    key: KeyView,
    private val base: Rect,
    private val headHeight: Int
) : Drawable() {
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = key.theme.classicKeyEdgeColor
    private val classic = key.skin == KeyboardSkin.Classic
    private val tapered = !classic && !key.bordered
    private val radius = if (tapered) key.context.dp(10f) else key.radius
    private val headRadius = key.context.dp(12f)
    private val line = key.context.dp(1f)
    private val stroke = key.bordered && key.borderStroke
    private val shadow = key.castsShadow
    private val fill = key.theme.frostedSurface(key.theme.popupBackgroundColor, GlassRole.Popup)
    private var opacity = 255
    private val surface = key.previewSurface?.let { color ->
        LinearGradient(0f, headHeight * .75f, 0f, maxOf(base.top.toFloat(), headHeight.toFloat()),
            fill, color, Shader.TileMode.CLAMP)
    }

    override fun onBoundsChange(bounds: Rect) {
        val width = bounds.width().toFloat()
        val top = headHeight.toFloat()
        val bottom = base.bottom.toFloat()
        val inset = if (tapered) base.width() * .22f else 0f
        val left = base.left + inset
        val right = base.right - inset
        val foot = continuousRadius(right - left, base.height().toFloat(), radius)
        val cap = continuousRadius(width, top, headRadius)
        val neck = minOf(bottom - foot, base.top + foot * .55f)
        val shoulder = minOf(neck, top - cap * .6f)
        val mid = (shoulder + neck) / 2f
        path.rewind()
        path.moveTo(cap, 0f)
        path.lineTo(width - cap, 0f)
        path.addCorner(width - cap, cap, 0f, -cap)
        path.lineTo(width, shoulder)
        path.cubicTo(width, mid, right, mid, right, neck)
        path.lineTo(right, bottom - foot)
        path.addCorner(right - foot, bottom - foot, foot, 0f)
        path.lineTo(left + foot, bottom)
        path.addCorner(left + foot, bottom - foot, 0f, foot)
        path.lineTo(left, neck)
        path.cubicTo(left, mid, 0f, mid, 0f, shoulder)
        path.lineTo(0f, cap)
        path.addCorner(cap, cap, -cap, 0f)
        path.close()
    }

    override fun draw(canvas: Canvas) {
        val layer = if (opacity == 255) null else canvas.saveLayerAlpha(null, opacity)
        paint.style = Paint.Style.FILL
        if (shadow) {
            val saved = canvas.save()
            canvas.clipOutPath(path)
            canvas.translate(0f, line)
            paint.color = edge
            canvas.drawPath(path, paint)
            canvas.restoreToCount(saved)
        }
        paint.color = Color.WHITE
        paint.shader = surface
        if (surface == null) paint.color = fill
        canvas.drawPath(path, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = line
        if (stroke) {
            paint.color = edge
            canvas.drawPath(path, paint)
        }
        if (layer != null) canvas.restoreToCount(layer)
    }

    override fun getOutline(outline: Outline) {
        outline.setPath(path)
        outline.alpha = .6f
    }

    override fun setAlpha(alpha: Int) {
        opacity = alpha
        invalidateSelf()
    }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
