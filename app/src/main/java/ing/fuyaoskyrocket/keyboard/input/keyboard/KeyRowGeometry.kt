// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.content.Context
import android.content.res.Configuration
import ing.fuyaoskyrocket.keyboard.data.theme.GboardProStyle
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.proStyle
import kotlin.math.roundToInt

internal data class KeyRowGeometry(
    val skin: KeyboardSkin, val top: Int = 0, val bottom: Int = 0, val groupInset: Int = 0,
    val proStyle: GboardProStyle? = null
)

/** Large Classic spacing must leave room for the key even on a short or very narrow row. */
internal fun fitKeyMargin(requested: Int, size: Int, minimumFace: Int): Int =
    requested.coerceIn(0, ((size - minimumFace) / 2).coerceAtLeast(0))

/** Distribute gaps and outer insets across equal touch rows to keep all visible faces the same height. */
internal fun keyRowGeometry(
    skin: KeyboardSkin, index: Int, count: Int, landscape: Boolean, density: Float,
    startsWithShift: Boolean = false, main: Boolean = true
): KeyRowGeometry {
    if (skin == KeyboardSkin.Classic || count == 1) return KeyRowGeometry(skin)
    val gapDp = when {
        landscape -> 6
        skin == KeyboardSkin.Apple -> 11
        else -> 10
    }
    fun px(dp: Int) = (dp * density).roundToInt()
    val apple = skin == KeyboardSkin.Apple
    val gap = px(gapDp)
    val leading = when {
        !main -> 0
        apple -> px(if (landscape) 4 else 6)
        else -> px(if (landscape) 2 else 8)
    }
    val trailing = if (main && apple && !landscape) px(2) else 0
    val total = leading + trailing + gap * (count - 1)
    fun share(row: Int) = (total * row.toFloat() / count).roundToInt()
    val offset = leading + index * gap
    val groupInset = if (apple && startsWithShift) px(6) else 0
    return KeyRowGeometry(skin, offset - share(index), share(index + 1) - offset, groupInset)
}

/** Insets are local to the key face. They never change a ConstraintLayout chain. */
internal class KeyboardFaces(context: Context, theme: Theme, private val main: Boolean) {
    private val skin = if (main) theme.keyboardSkin else KeyboardSkin.Material
    private val pro = theme.proStyle.takeIf { main }
    private val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val density = context.resources.displayMetrics.density

    fun row(index: Int, count: Int, startsWithShift: Boolean): KeyRowGeometry {
        if (pro != null && pro != GboardProStyle.Expressive) return KeyRowGeometry(skin, proStyle = pro)
        return keyRowGeometry(skin, index, count, landscape, density, startsWithShift, main).copy(proStyle = pro)
    }
}
