// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.content.Context
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.skins.KeyAppearance
import android.content.res.Configuration
import ing.fuyaoskyrocket.keyboard.data.theme.GboardProStyle
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.proStyle
import kotlin.math.roundToInt

internal data class KeyRowGeometry(
    val skin: KeyboardSkin, val top: Int = 0, val bottom: Int = 0, val groupInset: Int = 0,
    val proStyle: GboardProStyle? = null, val appearance: KeyAppearance? = null,
    val layout: LandscapeLayout = LandscapeLayout.Full
)

/** Large Classic spacing must leave room for the key even on a short or very narrow row. */
internal fun fitKeyMargin(requested: Int, size: Int, minimumFace: Int): Int =
    requested.coerceIn(0, ((size - minimumFace) / 2).coerceAtLeast(0))

/** Preserve the original asymmetry as far as the row height permits. */
internal fun fitRowInsets(top: Int, bottom: Int, height: Int, minimum: Int): Pair<Int, Int> {
    val budget = (height - minimum).coerceAtLeast(0)
    val total = top + bottom
    if (total <= budget || total <= 0) return top to bottom
    val first = (budget * top.toFloat() / total).roundToInt().coerceIn(0, budget)
    return first to budget - first
}

/** Distribute gaps and outer insets across equal touch rows to keep all visible faces the same height. */
internal fun keyRowGeometry(
    skin: KeyboardSkin, index: Int, count: Int, landscape: Boolean, density: Float,
    startsWithShift: Boolean = false, main: Boolean = true, vertical: Float = 1f
): KeyRowGeometry {
    if (skin == KeyboardSkin.Classic || count == 1) return KeyRowGeometry(skin)
    val design = skin.design
    fun px(dp: Int) = (dp * density * vertical).roundToInt()
    val gap = px(if (landscape) design.landscapeGap else design.gap)
    val leading = if (!main) 0 else px(if (landscape) design.landscapeTop else design.top)
    val trailing = if (main && !landscape) px(design.bottom) else 0
    val total = leading + trailing + gap * (count - 1)
    fun share(row: Int) = (total * row.toFloat() / count).roundToInt()
    val offset = leading + index * gap
    val groupInset = if (startsWithShift) (design.shiftInset * density).roundToInt() else 0
    return KeyRowGeometry(skin, offset - share(index), share(index + 1) - offset, groupInset)
}

/** Insets are local to the key face. They never change a ConstraintLayout chain. */
internal class KeyboardFaces(context: Context, theme: Theme, private val main: Boolean) {
    private val skin = if (main) theme.keyboardSkin else KeyboardSkin.Material
    private val pro = theme.proStyle.takeIf { main }
    private val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val layout = if (main) context.landscapeLayout() else LandscapeLayout.Full
    private val density = context.resources.displayMetrics.density
    private val appearance = if (main) ThemeManager.prefs.keys(skin).snapshot(landscape) else null

    fun row(index: Int, count: Int, startsWithShift: Boolean): KeyRowGeometry {
        if (pro != null && pro != GboardProStyle.Expressive)
            return KeyRowGeometry(skin, proStyle = pro, appearance = appearance, layout = layout)
        // The floating Apple deck uses the phone's taller gaps in the same touch rows.
        val compact = skin == KeyboardSkin.Apple && layout == LandscapeLayout.Floating
        return keyRowGeometry(skin, index, count, landscape && !compact, density, startsWithShift, main, appearance?.vertical ?: 1f)
            .copy(proStyle = pro, appearance = appearance, layout = layout)
    }
}
