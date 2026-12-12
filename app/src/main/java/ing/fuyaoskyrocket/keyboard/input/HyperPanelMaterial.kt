/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.view.doOnLayout
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge.MaterialLevel
import ing.fuyaoskyrocket.keyboard.hyperos.backgroundBlurRadius
import ing.fuyaoskyrocket.keyboard.utils.alpha
import timber.log.Timber
import java.util.function.Consumer

internal class HyperPanelMaterial(
    private val host: FrameLayout,
    tintLayer: View,
    theme: Theme,
    private val panelRadius: Float,
    private val onMaterialChanged: (MaterialLevel) -> Unit,
) {
    private val density = host.resources.displayMetrics.density
    private val radiusPx = backgroundBlurRadius(density, ThemeManager.prefs.hyperBlurRadius.getValue())
    private val panelColor = theme.backgroundColor.alpha(0.12f)
    private val drawable = HyperPanelDrawable(theme, panelRadius, density)
    private var window: Window? = null
    private var windowManager: WindowManager? = null
    private var originalWindowBackground: Drawable? = null
    private var originalWindowFormat = PixelFormat.UNKNOWN
    private var vendorMaterialRejected = false
    private var surface: HyperPanelSurface? = null

    private val blurListener = Consumer<Boolean> { enabled ->
        if (windowManager == null || !host.isAttachedToWindow) return@Consumer
        if (!enabled) {
            clearSurface()
            recordFallback()
        } else if (surface == null) {
            runCatching {
                val layer = HyperPanelSurface(host.context, radiusPx, panelRadius, ::rejectSurface)
                surface = layer
                host.addView(layer)
                recordMaterial(MaterialLevel.AospBlur)
            }.onFailure {
                Timber.d(it, "Could not attach the keyboard blur surface")
                rejectSurface()
            }
        }
    }

    private fun rejectSurface() {
        clearSurface()
        recordMaterial(MaterialLevel.Approximate, R.string.hyperos_diag_material_region_rejected)
    }

    private fun clearSurface() {
        surface?.let(host::removeView)
        surface = null
    }

    init {
        tintLayer.background = drawable
    }

    fun show(window: Window) {
        if (this.window === window) return
        hide()
        this.window = window
        originalWindowBackground = window.decorView.background
        originalWindowFormat = window.attributes.format
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setFormat(PixelFormat.TRANSLUCENT)
        if (radiusPx == 0) {
            recordMaterial(MaterialLevel.Approximate, R.string.hyperos_diag_material_disabled)
            return
        }
        // A parent may receive visibility before its children have a window and render node.
        host.doOnLayout {
            if (this.window === window && host.isAttachedToWindow && host.isShown) requestBlur(window)
        }
    }

    private fun requestBlur(window: Window) {
        val supported = HyperOsImeBridge.materialLevel
        if (supported == MaterialLevel.SystemMaterial &&
            HyperOsImeBridge.applySystemMaterial(host, panelColor, radiusPx)
        ) {
            recordMaterial(MaterialLevel.SystemMaterial)
            return
        }
        vendorMaterialRejected = supported == MaterialLevel.SystemMaterial
        val manager = window.context.getSystemService(WindowManager::class.java)
        if (manager == null) {
            recordFallback()
            return
        }
        windowManager = manager
        runCatching {
            manager.addCrossWindowBlurEnabledListener(window.context.mainExecutor, blurListener)
        }.onFailure {
            windowManager = null
            Timber.d(it, "Could not listen for cross-window blur changes")
            recordFallback()
        }
    }

    fun hide() {
        val target = window ?: return
        window = null
        runCatching { windowManager?.removeCrossWindowBlurEnabledListener(blurListener) }
            .onFailure { Timber.d(it, "Could not detach the blur listener") }
        windowManager = null
        clearSurface()
        HyperOsImeBridge.clearSystemMaterial(host)
        target.setBackgroundDrawable(originalWindowBackground)
        target.setFormat(originalWindowFormat)
        originalWindowBackground = null
        drawable.level = MaterialLevel.Approximate
    }

    private fun recordFallback() {
        recordMaterial(
            MaterialLevel.Approximate,
            if (vendorMaterialRejected) R.string.hyperos_diag_material_rejected
            else R.string.hyperos_diag_material_blur_unavailable
        )
    }

    private fun recordMaterial(level: MaterialLevel, fallbackReason: Int? = null) {
        drawable.level = level
        onMaterialChanged(level)
        HyperOsImeBridge.recordAppliedMaterial(level, fallbackReason)
    }
}
