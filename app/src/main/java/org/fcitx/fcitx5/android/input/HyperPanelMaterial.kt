/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package org.fcitx.fcitx5.android.input

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.keyboardSkin
import org.fcitx.fcitx5.android.hyperos.HyperOsImeBridge
import org.fcitx.fcitx5.android.hyperos.HyperOsImeBridge.MaterialLevel
import org.fcitx.fcitx5.android.hyperos.backgroundBlurRadius
import org.fcitx.fcitx5.android.utils.alpha
import splitties.dimensions.dp
import timber.log.Timber
import java.util.function.Consumer

internal class HyperPanelMaterial(private val panel: View, private val theme: Theme) {
    private val radius = panel.context.dp(theme.keyboardSkin.panelRadiusDp).toFloat()
    private val drawable = HyperPanelDrawable(theme, radius, panel.resources.displayMetrics.density)
    private val transparentBackground = ColorDrawable(Color.TRANSPARENT)
    private var window: Window? = null
    private var windowManager: WindowManager? = null
    private var originalWindowBackground: Drawable? = null
    private var originalWindowFormat = PixelFormat.UNKNOWN
    private var vendorMaterialRejected = false

    private val blurListener = Consumer<Boolean> { enabled ->
        val target = window ?: return@Consumer
        if (enabled && drawable.level != MaterialLevel.AospBlur) {
            target.setBackgroundDrawable(GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadii = topCornerRadii(radius)
            })
            target.setBackgroundBlurRadius(backgroundBlurRadius(panel.resources.displayMetrics.density))
        } else if (!enabled) {
            clearAospBlur(target)
        }
        recordMaterial(
            if (enabled) MaterialLevel.AospBlur else MaterialLevel.Approximate,
            when {
                vendorMaterialRejected -> R.string.hyperos_diag_material_rejected
                !enabled -> R.string.hyperos_diag_material_blur_unavailable
                else -> null
            },
        )
    }

    init {
        panel.background = drawable
        panel.clipToOutline = true
    }

    fun show(window: Window) {
        if (this.window === window) return
        hide()
        this.window = window
        originalWindowBackground = window.decorView.background
        originalWindowFormat = window.attributes.format
        window.setBackgroundDrawable(transparentBackground)
        window.setFormat(PixelFormat.TRANSLUCENT)
        val supported = HyperOsImeBridge.materialLevel
        if (supported == MaterialLevel.SystemMaterial &&
            HyperOsImeBridge.applySystemMaterial(panel, theme.backgroundColor.alpha(0.12f))
        ) {
            recordMaterial(MaterialLevel.SystemMaterial)
            return
        }
        vendorMaterialRejected = supported == MaterialLevel.SystemMaterial

        // The AOSP drawable covers the entire IME window. Its usual fullscreen bounds also cover
        // the editor, so apply this effect only if a device places the IME in a bounded panel.
        val attrs = window.context.obtainStyledAttributes(intArrayOf(android.R.attr.windowIsTranslucent))
        val isTranslucent = try {
            attrs.getBoolean(0, false)
        } finally {
            attrs.recycle()
        }
        if (!window.isFloating || !isTranslucent || window.attributes.height == ViewGroup.LayoutParams.MATCH_PARENT) {
            recordMaterial(
                MaterialLevel.Approximate,
                if (vendorMaterialRejected) R.string.hyperos_diag_material_rejected
                else if (supported == MaterialLevel.AospBlur) R.string.hyperos_diag_material_full_window
                else R.string.hyperos_diag_material_blur_unavailable,
            )
            return
        }

        val manager = window.context.getSystemService(WindowManager::class.java)
        windowManager = manager
        val registered = runCatching {
            manager?.addCrossWindowBlurEnabledListener(window.context.mainExecutor, blurListener)
        }.onFailure { Timber.d(it, "Could not listen for AOSP window blur changes") }
        if (manager == null || registered.isFailure) {
            recordMaterial(MaterialLevel.Approximate, R.string.hyperos_diag_material_blur_unavailable)
        }
    }

    fun hide() {
        val target = window ?: return
        window = null
        windowManager?.removeCrossWindowBlurEnabledListener(blurListener)
        windowManager = null
        clearAospBlur(target)
        HyperOsImeBridge.clearSystemMaterial(panel)
        target.setBackgroundDrawable(originalWindowBackground)
        target.setFormat(originalWindowFormat)
        originalWindowBackground = null
        drawable.level = MaterialLevel.Approximate
    }

    private fun clearAospBlur(window: Window) {
        if (drawable.level != MaterialLevel.AospBlur) return
        window.setBackgroundBlurRadius(0)
        window.setBackgroundDrawable(transparentBackground)
    }

    private fun recordMaterial(level: MaterialLevel, fallbackReason: Int? = null) {
        drawable.level = level
        HyperOsImeBridge.recordAppliedMaterial(level, fallbackReason)
    }
}
