/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.preedit

import android.animation.ValueAnimator
import android.view.animation.PathInterpolator
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.utils.ContinuousRoundRectDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
import androidx.core.graphics.ColorUtils
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcastReceiver
import ing.fuyaoskyrocket.keyboard.input.dependency.context
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.UniqueComponent
import org.mechdancer.dependency.manager.ManagedHandler
import org.mechdancer.dependency.manager.managedHandler
import splitties.dimensions.dp

class PreeditComponent : UniqueComponent<PreeditComponent>(), Dependent, InputBroadcastReceiver,
    ManagedHandler by managedHandler() {

    private val context by manager.context()
    private val theme by manager.theme()

    private val ui by lazy {
        PreeditUi(context, theme, setupTextView = {
            setTextColor(theme.popupTextColor)
            textSize = 16f
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
        }).apply {
            root.setPadding(context.dp(12), context.dp(7), context.dp(12), context.dp(7))
            root.background = ContinuousRoundRectDrawable(
                ColorUtils.setAlphaComponent(theme.popupBackgroundColor, 255), context.dp(12f),
                strokeWidth = context.dp(1),
                strokeColor = ColorUtils.setAlphaComponent(theme.popupTextColor, 32)
            )
            root.elevation = context.dp(2f)
        }
    }

    val view by lazy {
        FrameLayout(context).apply {
            visibility = View.INVISIBLE
            alpha = 0f
            translationY = context.dp(5f)
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) {
                    v.animate().cancel()
                    v.visibility = View.INVISIBLE
                    v.alpha = 0f
                    v.translationY = context.dp(5f)
                    ui.clear()
                    showing = false
                }
            })
            addView(ui.root, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.START).apply {
                marginStart = context.dp(8)
                marginEnd = context.dp(8)
                topMargin = context.dp(4)
                bottomMargin = context.dp(6)
            })
        }
    }

    private var showing = false
    private val easing = PathInterpolator(0.2f, 0f, 0f, 1f)

    override fun onInputPanelUpdate(data: RimeEvent.InputPanelEvent.Data) {
        val visible = data.preedit.isNotEmpty() || data.auxUp.isNotEmpty() || data.auxDown.isNotEmpty()
        if (visible) ui.update(data)
        if (visible == showing) return
        showing = visible
        val panel = view
        panel.animate().cancel()
        val endAlpha = if (visible) 1f else 0f
        val offset = if (visible) 0f else context.dp(5f)
        if (visible) panel.visibility = View.VISIBLE
        fun finish() {
            if (!showing) {
                panel.visibility = View.INVISIBLE
                ui.clear()
            }
        }
        if (!panel.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled() ||
            AppPrefs.getInstance().advanced.disableAnimation.getValue()) {
            panel.alpha = endAlpha
            panel.translationY = offset
            finish()
            return
        }
        // Keep the outgoing text until the fade finishes. A new composition cancels that cleanup.
        panel.animate().alpha(endAlpha).translationY(offset)
            .setInterpolator(easing).setDuration(150L).withEndAction { finish() }.start()
    }
}
