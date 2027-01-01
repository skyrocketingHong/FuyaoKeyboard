/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.view.doOnLayout
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge.MaterialLevel
import java.util.function.Consumer
import timber.log.Timber

/** A translucent IME window with a strictly panel-sized Android 17 blur region. */
internal class HyperPanelMaterial(
    private val host: FrameLayout,
    private val effects: PanelEffects,
    private val onBlurEnabled: (Boolean) -> Unit,
) {
    private var window: Window? = null
    private var windowManager: WindowManager? = null
    private var originalWindowBackground: Drawable? = null
    private var originalWindowFormat = PixelFormat.UNKNOWN
    private var surface: HyperPanelSurface? = null
    private var currentSplit: SplitPanelShape? = null

    fun setSplitShape(split: SplitPanelShape?) {
        currentSplit = split
        surface?.setSplitShape(split)
    }

    private val blurListener = Consumer<Boolean> { enabled ->
        if (windowManager == null || !host.isAttachedToWindow) return@Consumer
        onBlurEnabled(enabled)
        if (!effects.transparent) return@Consumer
        if (!enabled) {
            clearSurface()
            record(false, R.string.hyperos_diag_material_blur_unavailable)
        } else if (surface == null) {
            runCatching {
                val layer = HyperPanelSurface(
                    host.context, effects.radiusPx, effects.cornerPx, allCorners = effects.floating,
                    onSubmitted = { record(true) }, onRejected = ::rejectSurface
                )
                layer.setSplitShape(currentSplit)
                surface = layer
                host.addView(layer, 0)
            }.onFailure {
                Timber.d(it, "Could not attach the keyboard blur surface")
                rejectSurface()
            }
        }
    }

    private fun rejectSurface() {
        clearSurface()
        record(false, R.string.hyperos_diag_material_region_rejected)
    }

    private fun clearSurface() {
        surface?.let(host::removeView)
        surface = null
    }

    fun show(window: Window) {
        if (this.window === window) return
        hide()
        this.window = window
        originalWindowBackground = window.decorView.background
        originalWindowFormat = window.attributes.format
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setFormat(PixelFormat.TRANSLUCENT)
        host.doOnLayout {
            if (this.window !== window || !host.isAttachedToWindow || !host.isShown || windowManager != null) {
                return@doOnLayout
            }
            runCatching {
                check(host.isHardwareAccelerated)
                val manager = checkNotNull(window.context.getSystemService(WindowManager::class.java))
                windowManager = manager
                manager.addCrossWindowBlurEnabledListener(window.context.mainExecutor, blurListener)
            }.onFailure {
                windowManager = null
                Timber.d(it, "Could not listen for cross-window blur changes")
                record(false, R.string.hyperos_diag_material_blur_unavailable)
            }
        }
    }

    fun hide() {
        val target = window ?: return
        window = null
        runCatching { windowManager?.removeCrossWindowBlurEnabledListener(blurListener) }
            .onFailure { Timber.d(it, "Could not detach the blur listener") }
        windowManager = null
        onBlurEnabled(false)
        clearSurface()
        target.setBackgroundDrawable(originalWindowBackground)
        target.setFormat(originalWindowFormat)
        originalWindowBackground = null
    }

    private fun record(crossWindow: Boolean, fallbackReason: Int? = null) {
        if (!effects.transparent) return
        HyperOsImeBridge.recordAppliedMaterial(
            if (crossWindow) MaterialLevel.AndroidGlass else MaterialLevel.GlassOnly, fallbackReason
        )
    }
}
