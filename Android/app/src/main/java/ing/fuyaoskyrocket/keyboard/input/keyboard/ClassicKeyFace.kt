/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.view.View
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance.Border
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance.Variant

internal fun classicFace(
    id: Int, border: Border, bordered: Boolean, stroke: Boolean, shadow: Boolean
) = when {
    border == Border.On || (bordered && border != Border.Off) -> when {
        stroke -> ClassicFace.Outlined
        shadow -> ClassicFace.Raised
        else -> ClassicFace.Filled
    }
    id == R.id.button_space -> ClassicFace.Space
    id == R.id.button_return -> ClassicFace.Return
    else -> ClassicFace.Flat
}

internal fun View.drawClassicKey(
    face: ClassicFace, theme: Theme, variant: Variant, radius: Float, horizontal: Int, vertical: Int,
    press: Int, ripple: Boolean, widthPx: Int = width, heightPx: Int = height
) {
    val role = if (variant == Variant.Accent) GlassRole.Action else
        if (variant == Variant.Alternative) GlassRole.Function else GlassRole.Letter
    val color = when (variant) {
        Variant.Alternative -> theme.altKeyBackgroundColor
        Variant.Accent -> theme.accentKeyBackgroundColor
        else -> theme.keyBackgroundColor
    }
    drawClassicFace(face, theme.frostedSurface(color, role), theme.keyShadowColor,
        theme.frostedSurface(theme.spaceBarColor, GlassRole.Letter),
        theme.frostedSurface(theme.accentKeyBackgroundColor, GlassRole.Action),
        radius, horizontal, vertical, press, ripple, widthPx, heightPx)
}
