// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.graphics.Color
import androidx.core.graphics.ColorUtils
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.GboardProSpec as Spec
import ing.fuyaoskyrocket.keyboard.data.theme.GboardProStyle
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.utils.alpha

internal fun KeyDef.Appearance.proRole() = when {
    viewId == R.id.button_space || viewId == R.id.button_mini_space -> ProKeyRole.Space
    viewId == R.id.button_lang -> ProKeyRole.Language
    variant == KeyDef.Appearance.Variant.Accent -> ProKeyRole.Action
    this is KeyDef.Appearance.Image || variant != KeyDef.Appearance.Variant.Normal -> ProKeyRole.Function
    else -> ProKeyRole.Letter
}

internal fun proShape(style: GboardProStyle, role: ProKeyRole): ProShape {
    val modifier = role == ProKeyRole.Function || role == ProKeyRole.Action
    return when (style) {
        GboardProStyle.Expressive -> ProShape(2.5f, 0f, 0f, 0f, 0f)
        GboardProStyle.Nothing -> ProShape(Spec.NothingInsetX, Spec.NothingInsetY, Spec.NothingInsetY, Spec.NothingRound, 0f)
        GboardProStyle.LiquidGlass -> ProShape(Spec.LiquidInsetX, Spec.LiquidInsetTop, Spec.LiquidInsetBottom,
            if (role == ProKeyRole.Letter) Spec.LiquidRound else Spec.LiquidFunctionRound, Spec.LiquidStroke)
        GboardProStyle.Glassmorphism -> {
            val kind = when { role == ProKeyRole.Space -> 0; modifier -> 1; else -> 2 }
            ProShape(Spec.GlassX[kind], Spec.GlassTop[kind], Spec.GlassBottom[kind],
                if (kind == 2) Spec.GlassRound else Spec.GlassFunctionRound, Spec.GlassStroke)
        }
    }
}

private fun solid(color: Int, pressed: Int) = ProPaints(intArrayOf(color), intArrayOf(pressed))

private fun nothing(role: ProKeyRole): ProPaints {
    val colors = when (role) {
        ProKeyRole.Action -> Spec.NothingAction
        ProKeyRole.Space -> Spec.NothingSpace
        ProKeyRole.Letter -> Spec.NothingLetter
        else -> Spec.NothingFunction
    }
    return solid(colors.first(), colors.last())
}

private fun glass(theme: Theme, role: ProKeyRole): ProPaints {
    val dark = theme.isDark
    if (role != ProKeyRole.Action && role != ProKeyRole.Function) return if (dark)
        ProPaints(Spec.GlassDarkLetter, Spec.GlassDarkPressed, Spec.GlassDarkRim)
    else ProPaints(Spec.GlassLightLetter, Spec.GlassLightPressed, Spec.GlassLightRim)
    val sage = if (dark) 0xff2d4927.toInt() else 0xffa2c49c.toInt()
    val ink = ColorUtils.blendARGB(sage, theme.genericActiveBackgroundColor, if (dark) .10f else .14f)
    fun shades(top: Float) = intArrayOf(ink.alpha(top), ink.alpha(top - .08f), ink.alpha(top - .04f))
    val action = role == ProKeyRole.Action
    return if (dark) ProPaints(shades(if (action) .78f else .74f), shades(.88f), Spec.GlassDarkModifierRim)
        else ProPaints(shades(if (action) .70f else .64f), shades(.82f), Spec.GlassLightModifierRim)
}

private fun liquid(theme: Theme, role: ProKeyRole): ProPaints {
    val black = theme.backgroundColor == Color.BLACK
    val function = role != ProKeyRole.Letter
    val base = when {
        black -> if (function) Spec.LiquidBlackFunction else Spec.LiquidBlackLetter
        theme.isDark -> if (function) Spec.LiquidDarkFunction else Spec.LiquidDarkLetter
        else -> if (function) Spec.LiquidLightFunction else Spec.LiquidLightLetter
    }
    val rim = when {
        black -> Spec.LiquidBlackRim
        theme.isDark -> Spec.LiquidDarkRim
        else -> Spec.LiquidLightRim
    }
    val mix = when {
        black -> 0f
        theme.isDark -> if (function) .34f else .22f
        else -> if (function) .25f else .16f
    }
    val surface = if (function) theme.altKeyBackgroundColor else theme.backgroundColor
    val rest = IntArray(3) { ColorUtils.blendARGB(base[it], surface, if (it == 2) mix * .88f else mix) }
    val pressure = floatArrayOf(.22f, .28f, .18f)
    val down = IntArray(3) { ColorUtils.blendARGB(rest[it], theme.genericActiveBackgroundColor, pressure[it]) }
    return ProPaints(rest, down, rim)
}

/** [pressedColor] is a solid cap already checked against the label ink. Only the opaque
 * Expressive style uses it; glass keeps the highlight composited over its own fill. */
internal fun proPaints(
    theme: Theme, style: GboardProStyle, role: ProKeyRole, normal: Int, transparent: Boolean,
    pressedColor: Int? = null
): ProPaints {
    if (normal == Color.TRANSPARENT) return solid(normal, theme.keyPressHighlightColor)
    return when (style) {
        GboardProStyle.Nothing -> nothing(role)
        GboardProStyle.LiquidGlass -> liquid(theme, role)
        GboardProStyle.Glassmorphism -> glass(theme, role)
        GboardProStyle.Expressive -> {
            val glass = when (role) {
                ProKeyRole.Action -> GlassRole.Action
                ProKeyRole.Function, ProKeyRole.Language -> GlassRole.Function
                else -> GlassRole.Letter
            }
            val base = if (transparent) paletteGlassColor(normal, glass) else normal
            val pressed = if (transparent || pressedColor == null)
                ColorUtils.compositeColors(theme.keyPressHighlightColor, base) else pressedColor
            solid(base, pressed)
        }
    }
}
