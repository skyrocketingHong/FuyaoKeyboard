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
    private var currentSplit: SplitPanelShape? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        holder.setFormat(PixelFormat.TRANSLUCENT)
        holder.addCallback(this)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateRegions(w, h)
    }

    fun setSplitShape(split: SplitPanelShape?) {
        if (currentSplit == split) return
        currentSplit = split
        updateRegions(width, height)
    }

    private fun updateRegions(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        runCatching {
            val parts = panelRegions(w, h, resources.displayMetrics.density, cornerPx, allCorners, currentSplit)
            setBlurRegions(parts.map { part ->
                RoundedRectBlurRegion(
                    RectF(part.left.toFloat(), part.top.toFloat(), part.right.toFloat(), part.bottom.toFloat()),
                    glassPanelRadii(part.width, part.height, part.radius, part.allCorners),
                    1f, radiusPx.toFloat()
                )
            })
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
