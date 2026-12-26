/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.RectF
import android.view.RoundedRectBlurRegion
import android.view.SurfaceHolder
import android.view.SurfaceView
import ing.fuyaoskyrocket.keyboard.utils.continuousRadius
import timber.log.Timber

/**
 * Android 17 applies SurfaceView blur to the layers under the surface. Post a transparent
 * buffer and leave the surface at its default Z, behind the keyboard tint and key legends.
 * The IME window itself is full height and must never receive a window-wide blur request.
 */
internal class HyperPanelSurface(
    context: Context,
    private val radiusPx: Int,
    private val cornerPx: Float,
    private val allCorners: Boolean = false,
    private val onSubmitted: () -> Unit = {},
    private val onRejected: () -> Unit,
) : SurfaceView(context), SurfaceHolder.Callback2 {
    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        holder.setFormat(PixelFormat.TRANSLUCENT)
        holder.addCallback(this)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        runCatching {
            val region = RoundedRectBlurRegion(
                RectF(0f, 0f, w.toFloat(), h.toFloat()),
                if (allCorners) FloatArray(8) { continuousRadius(w.toFloat(), h.toFloat(), cornerPx) }
                else glassPanelRadii(w.toFloat(), h.toFloat(), cornerPx),
                1f, radiusPx.toFloat()
            )
            setBlurRegions(listOf(region))
        }.onSuccess { onSubmitted() }.onFailure(::reject)
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
    override fun surfaceDestroyed(holder: SurfaceHolder) = Unit

    override fun surfaceRedrawNeeded(holder: SurfaceHolder) {
        runCatching {
            val canvas = holder.lockHardwareCanvas()
            try {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
        }.onFailure(::reject)
    }

    private fun reject(error: Throwable) {
        Timber.d(error, "Could not submit the keyboard blur region")
        // Do not remove a SurfaceView from its own layout or draw callback.
        post { if (isAttachedToWindow) onRejected() }
    }
}
