/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.FloatRange
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.utils.styledFloat
import kotlin.math.roundToInt
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent

/** This outer view always fills its touch slot, regardless of its child's style. */
abstract class KeyView internal constructor(
    ctx: Context, theme: Theme, val def: KeyDef.Appearance, row: KeyRowGeometry
) : CustomGestureView(ctx) {
    internal val face = KeyFaceView(ctx, theme, def, row)
    internal val faceBounds: Rect
        get() {
            updateBounds()
            return face.visibleBounds(cachedBounds)
        }

    internal fun previewVisible(visible: Boolean) {
        face.visibility = if (visible) View.INVISIBLE else View.VISIBLE
    }

    private val cachedLocation = intArrayOf(0, 0)
    private val cachedBounds = Rect()
    // Moving the floating panel changes window coordinates without laying out individual keys.
    val bounds: Rect
        get() = cachedBounds.also { updateBounds() }

    // Edge expansion enlarges the hit area without stretching the face.
    @FloatRange(0.0, 1.0)
    var layoutMarginLeft = 0f

    @FloatRange(0.0, 1.0)
    var layoutMarginRight = 0f

    init {
        isClickable = true
        isHapticFeedbackEnabled = false
        if (def.viewId > 0) id = def.viewId
        add(face, lParams(matchParent, matchParent) {
            topMargin = face.topInset
            bottomMargin = face.bottomInset
            if (def.viewId == R.id.button_caps) rightMargin = face.groupInset
            if (def.viewId == R.id.button_backspace) leftMargin = face.groupInset
        })
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val targetWidth = MeasureSpec.getSize(widthMeasureSpec)
        val params = face.layoutParams as LayoutParams
        val minimum = (16 * resources.displayMetrics.density).roundToInt()
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val (top, bottom) = fitRowInsets(face.topInset, face.bottomInset, height, minimum)
        params.topMargin = top
        params.bottomMargin = bottom
        if (layoutMarginLeft != 0f || layoutMarginRight != 0f) {
            params.leftMargin = (targetWidth * layoutMarginLeft).roundToInt()
            params.rightMargin = (targetWidth * layoutMarginRight).roundToInt()
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        face.alpha = if (enabled) 1f else styledFloat(android.R.attr.disabledAlpha)
    }

    fun updateBounds() {
        val (x, y) = cachedLocation.also { face.getLocationInWindow(it) }
        cachedBounds.set(x, y, x + face.width, y + face.height)
    }
}

@SuppressLint("ViewConstructor")
class TextKeyView internal constructor(
    ctx: Context, theme: Theme, def: KeyDef.Appearance.Text,
    row: KeyRowGeometry = KeyRowGeometry(KeyboardSkin.Material)
) : KeyView(ctx, theme, def, row) {
    val mainText = face.requireLabel()

    internal fun showSpaceLabel(ime: InputMethodEntry) {
        if (face.layoutMode != LandscapeLayout.Full) {
            val space = context.getString(R.string.picker_space)
            contentDescription = space
            mainText.text = if (face.layoutMode.split || ime.ascii) "" else space
            return
        }
        mainText.text = when {
            ime.ascii -> "En"
            face.skin == KeyboardSkin.Apple -> ime.profile().mark
            ime.schemaName.isBlank() -> ime.displayName
            face.skin == KeyboardSkin.Classic -> "${ime.displayName} (${ime.schemaName})"
            else -> ime.schemaName
        }
    }
}

@SuppressLint("ViewConstructor")
class ImageKeyView internal constructor(
    ctx: Context, theme: Theme, def: KeyDef.Appearance.Image, row: KeyRowGeometry
) : KeyView(ctx, theme, def, row) {
    fun setIcon(@DrawableRes icon: Int) = face.setIcon(icon)
}
