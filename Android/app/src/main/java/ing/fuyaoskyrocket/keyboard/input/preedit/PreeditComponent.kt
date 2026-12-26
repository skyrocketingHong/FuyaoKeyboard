/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.preedit

import android.animation.ValueAnimator
import android.view.Gravity
import android.view.View
import android.util.TypedValue
import android.widget.FrameLayout
import android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
import androidx.core.animation.doOnEnd
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.HyperPanelSurface
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcastReceiver
import ing.fuyaoskyrocket.keyboard.input.dependency.context
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.UniqueComponent
import org.mechdancer.dependency.manager.ManagedHandler
import org.mechdancer.dependency.manager.managedHandler
import splitties.dimensions.dp

class PreeditComponent : UniqueComponent<PreeditComponent>(), Dependent, InputBroadcastReceiver,
    ManagedHandler by managedHandler() {

    private val context by manager.context()
    private val theme by manager.theme()

    internal val style by lazy { AppPrefs.getInstance().keyboard.preeditStyle(theme) }
    private val service by manager.inputMethodService()
    private var moveJob: kotlinx.coroutines.Job? = null
    private val box by lazy {
        SoftPreeditView(context, theme).also { box ->
            box.style(style)
            box.ui.enableEditing { source, position ->
                if (!showing) return@enableEditing
                moveJob?.cancel()
                moveJob = service.postRimeJob {
                    if (inputPanelCached.preedit.toString() == source) moveCursor(position)
                }
            }
        }
    }

    internal fun touchBounds(): android.graphics.Rect? {
        if (!showing || !box.isShown) return null
        val rect = android.graphics.Rect()
        if (!box.getLocalVisibleRect(rect)) return null
        val origin = IntArray(2)
        box.getLocationInWindow(origin)
        rect.offset(origin[0], origin[1])
        return rect
    }
    private var progress = 0f
    private var animation: ValueAnimator? = null
    internal var onReveal: ((Float) -> Unit)? = null
    internal val reveal get() = progress

    val view: FrameLayout by lazy {
        object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val metrics = resources.displayMetrics
                val side = style.sideMargin(MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight,
                    metrics.density, TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, style.fontSp.toFloat(), metrics))
                (box.layoutParams as LayoutParams).setMargins(side, context.dp(if (style.integrated) 8 else 4),
                    side, context.dp(if (style.integrated) 0 else 6))
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }

            override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
                super.onLayout(changed, left, top, right, bottom)
                if (style.integrated) box.translationY = (1f - progress) * height
            }

            override fun onDetachedFromWindow() {
                moveJob?.cancel()
                stopAnimation()
                showing = false
                visibility = GONE
                progress = 0f
                box.ui.clear()
                super.onDetachedFromWindow()
            }
        }.apply {
            visibility = View.GONE
            addView(box, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.START))
        }
    }

    private var showing = false

    internal fun enableBlur(enabled: Boolean) {
        if (style.localBlurDp == 0) return
        if (!enabled) {
            box.backdrop = null
        } else if (box.backdrop == null) {
            runCatching {
                box.backdrop = HyperPanelSurface(context, context.dp(style.localBlurDp),
                    context.dp(style.radiusDp.toFloat()), allCorners = true,
                    onRejected = { box.backdrop = null })
            }.onFailure { box.backdrop = null }
        }
    }

    private fun stopAnimation() {
        animation?.removeAllListeners()
        animation?.cancel()
        animation = null
        view.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
    }

    private fun render(value: Float) {
        progress = value
        view.alpha = value
        if (style.integrated) {
            // The row clips its child. Only the panel and text move, never the keys or editor.
            box.translationY = (1f - value) * view.height
            onReveal?.invoke(value)
        } else view.translationY = (1f - value) * context.dp(5f)
    }

    override fun onInputPanelUpdate(data: RimeEvent.InputPanelEvent.Data) {
        val visible = data.preedit.isNotEmpty() || data.auxUp.isNotEmpty() || data.auxDown.isNotEmpty()
        if (visible) box.ui.update(data) else moveJob?.cancel()
        if (visible == showing) return
        showing = visible
        val panel = view
        stopAnimation()
        val endAlpha = if (visible) 1f else 0f
        if (visible) panel.visibility = View.VISIBLE
        fun finish() {
            animation = null
            panel.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
            if (!showing) {
                panel.visibility = View.GONE
                box.ui.clear()
            }
        }
        if (!panel.isAttachedToWindow || !KeyboardMotion.shouldAnimate() || progress == endAlpha) {
            render(endAlpha)
            finish()
            return
        }
        // Keep the outgoing text until the fade finishes. A new composition cancels that cleanup.
        if (style.integrated) {
            val display = panel.display
            val mode = display?.mode
            panel.requestedFrameRate = display?.supportedModes?.filter {
                it.physicalWidth == mode?.physicalWidth && it.physicalHeight == mode.physicalHeight
            }?.maxOfOrNull { it.refreshRate } ?: View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
        }
        animation = ValueAnimator.ofFloat(progress, endAlpha).apply {
            interpolator = if (style.integrated) android.view.animation.AccelerateDecelerateInterpolator()
                else KeyboardMotion.STANDARD_DECELERATE
            duration = if (visible) 150L else 110L
            addUpdateListener { render(it.animatedValue as Float) }
            doOnEnd { finish() }
            start()
        }
    }
}
