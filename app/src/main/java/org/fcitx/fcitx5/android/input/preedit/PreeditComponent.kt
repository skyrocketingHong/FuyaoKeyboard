/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.theme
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
            root.background = GradientDrawable().apply {
                setColor(ColorUtils.setAlphaComponent(theme.popupBackgroundColor, 255))
                cornerRadius = context.dp(12f)
                setStroke(context.dp(1), ColorUtils.setAlphaComponent(theme.popupTextColor, 32))
            }
            root.elevation = context.dp(2f)
        }
    }

    val view by lazy {
        FrameLayout(context).apply {
            visibility = View.INVISIBLE
            addView(ui.root, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.START).apply {
                marginStart = context.dp(8)
                marginEnd = context.dp(8)
                topMargin = context.dp(4)
                bottomMargin = context.dp(6)
            })
        }
    }

    override fun onInputPanelUpdate(data: FcitxEvent.InputPanelEvent.Data) {
        ui.update(data)
        view.visibility = if (ui.visible) View.VISIBLE else View.INVISIBLE
    }
}
