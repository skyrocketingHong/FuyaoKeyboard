// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.preedit

import android.content.Context
import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.utils.continuousRadius
import splitties.dimensions.dp

/** Only the text determines the blur bounds. A SurfaceView must never enlarge a wrap-content row. */
internal class SoftPreeditView(context: Context, theme: Theme) : FrameLayout(context) {
    val ui = PreeditUi(context, theme)
    private var corner = 0f
    var backdrop: View? = null
        set(value) {
            if (field === value) return
            field?.let(::removeView)
            field = value
            if (value != null) addView(value, 0)
        }

    init {
        addView(ui.root, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, width, height, continuousRadius(width.toFloat(), height.toFloat(), corner))
            }
        }
        setOutlineSpotShadowColor(0xff38455a.toInt())
        setOutlineAmbientShadowColor(0xff38455a.toInt())
    }

    fun style(style: PreeditStyle) {
        ui.applyBubbleStyle(style)
        corner = context.dp(style.radiusDp.toFloat())
        clipToOutline = !style.integrated && (style.alpha > 0 || style.localBlurDp > 0)
        elevation = if (style.alpha > 0) context.dp(3f) else 0f
        invalidateOutline()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        measureChild(ui.root, widthMeasureSpec, heightMeasureSpec)
        val w = ui.root.measuredWidth
        val h = ui.root.measuredHeight
        setMeasuredDimension(w, h)
        backdrop?.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }
}
