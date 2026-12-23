/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.popup

import android.content.Context
import android.graphics.Rect
import android.view.ViewOutlineProvider
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiLibrary
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.AutoScaleTextView
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.keyboard.GlassRole
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.frostedSurface
import ing.fuyaoskyrocket.keyboard.utils.ContinuousRoundRectDrawable
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.view
import splitties.views.gravityCenter
import splitties.views.gravityEnd
import splitties.views.gravityStart

/**
 * @param ctx [Context]
 * @param theme [Theme]
 * @param outerBounds bound [Rect] of [PopupComponent] root view.
 * @param triggerBounds bound [Rect] of popup trigger view. Used to calculate free space of both sides and
 * determine column order. See [focusColumn] and [columnOrder].
 * @param onDismissSelf callback when popup keyboard wants to close
 * @param radius popup keyboard and key radius
 * @param keyWidth key width in popup keyboard
 * @param keyHeight key height in popup keyboard
 * @param popupHeight popup preview view height. Used to transform gesture coordinate from
 * trigger view to popup keyboard view. See [offsetX] and [offsetY].
 * @param keys character to commit when triggered
 * @param labels symbols to show on keys
 */
class PopupKeyboardUi(
    override val ctx: Context,
    theme: Theme,
    outerBounds: Rect,
    triggerBounds: Rect,
    onDismissSelf: PopupContainerUi.() -> Unit = {},
    private val radius: Float,
    private val keyWidth: Int,
    private val keyHeight: Int,
    private val popupHeight: Int,
    private val keys: Array<String>,
    private val labels: Array<String>
) : PopupContainerUi(ctx, theme, outerBounds, triggerBounds, onDismissSelf) {

    class PopupKeyUi(override val ctx: Context, val theme: Theme, val text: String) : Ui {

        val textView = view(::AutoScaleTextView) {
            applyKeyboardFont()
            val label = this@PopupKeyUi.text
            text = label
            if (EmojiModifier.isEmojiSequence(label) || label.codePoints().anyMatch { it in 0x1F3FB..0x1F3FF }) {
                EmojiLibrary.state.value.faceFor(label)?.let { typeface = it }
            }
            scaleMode = AutoScaleTextView.Mode.Proportional
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 23f * AppPrefs.getInstance().keyboard.labelScale)
            setTextColor(theme.popupTextColor)
        }

        override val root = frameLayout {
            add(textView, lParams {
                gravity = gravityCenter
            })
        }
    }

    // A padded shell frames the keys with a concentric corner and carries the shadow.
    // Everything inside keeps its place, so the shell moves outward by the padding.
    private val pad = ctx.dp(4)
    private val inner = Rect(outerBounds).apply { inset(pad, pad) }
    private val shell = ContinuousRoundRectDrawable(
        theme.frostedSurface(theme.popupBackgroundColor, GlassRole.Popup), radius + pad,
        strokeWidth = maxOf(1, ctx.dp(0.75f).roundToInt()),
        strokeColor = if (theme.isDark) 0x26ffffff else 0x18000000
    )
    private val focusBackground = ContinuousRoundRectDrawable(theme.genericActiveBackgroundColor, radius)

    private val rowCount: Int
    private val columnCount: Int

    // those 2 variables meas initial focus row/column during initialization
    private val focusRow: Int
    private val focusColumn: Int

    init {
        val maxColumns = (inner.width() / keyWidth).coerceIn(1, 6)
        rowCount = ceil(keys.size.toDouble() / maxColumns).toInt()
        columnCount = ceil(keys.size.toDouble() / rowCount).toInt()

        focusRow = 0
        focusColumn = calcInitialFocusedColumn(columnCount, keyWidth, inner, triggerBounds)
    }

    /**
     * Offset on X axis made up of 2 parts:
     *  1. from trigger view bounds left to popup entry view left
     *  2. from left-most column to initial focused column
     *
     * Offset on Y axis made up of 2 parts as well:
     *  1. from trigger view top to popup entry view top
     *  2. from top-most row to initial focused row (bottom row)
     *
     * ```
     *                    c───┬───┬───┐
     *                    │   │ 4 │ 5 │
     *                 ┌─ ├───p───┼───┤ ─┐
     *   popupKeyHeight│  │ 3 │ 1 │ 2 │  │
     *                 └─ └───┼───┼───┘  │
     *                        │   │      │popupHeight
     *                 ┌───── │o─┐│      │
     *  bounds.height()│      ││a││      │
     *                 └───── └┴─┴┘ ─────┘
     * ```
     * o: trigger view top-left origin
     *
     * p: popup preview ([PopupEntryUi]) top-left origin
     *
     * c: container view top-left origin
     *
     * Applying only `1.` parts of both X and Y offset, the origin should transform from `o` to `p`.
     * `2.` parts of both offset transform it from `p` to `c`.
     *
     * The shell's padding is added on top: the origin lands on the shell, `pad` outside
     * the first key, and the last row keeps `pad` clear of the preview.
     */
    override val offsetX = (((triggerBounds.width() - keyWidth) / 2) - (keyWidth * focusColumn))
        .coerceIn(inner.left - triggerBounds.left,
            inner.left - triggerBounds.left + (inner.width() - keyWidth * columnCount).coerceAtLeast(0)) - pad
    override val offsetY = (triggerBounds.height() - popupHeight - pad - keyHeight * (rowCount - 1))
        .coerceAtLeast(inner.top - triggerBounds.top) - pad

    private val columnOrder = createColumnOrder(columnCount, focusColumn)

    /**
     * row with smaller index displays at bottom.
     * for example, keyOrders array:
     * ```
     * [[2, 0, 1, 3], [6, 4, 5, 7]]
     * ```
     * displays as
     * ```
     * | 6 | 4 | 5 | 7 |
     * | 2 | 0 | 1 | 3 |
     * ```
     * in which `0` indicates default focus
     */
    private val keyOrders = Array(rowCount) { row ->
        IntArray(columnCount) { col -> row * columnCount + columnOrder[col] }
    }

    private var focusedIndex = keyOrders[focusRow][focusColumn]

    // The monochrome font maps different skin tones to the same glyph. The tone chooser
    // must use the platform font so the user can distinguish the choices before committing.
    private val keyUis = labels.map {
        PopupKeyUi(ctx, theme, it)
    }

    init {
        markFocus(focusedIndex)
    }

    override val root = verticalLayout root@{
        background = shell
        setPadding(pad, pad, pad, pad)
        outlineProvider = ViewOutlineProvider.BACKGROUND
        // The same slate shadow SoftPreeditView casts, instead of the pure black default.
        outlineSpotShadowColor = 0xff38455a.toInt()
        outlineAmbientShadowColor = 0xff38455a.toInt()
        elevation = dp(4f)
        // add rows in reverse order, because newly added view shows at bottom
        for (i in rowCount - 1 downTo 0) {
            val order = keyOrders[i]
            add(horizontalLayout row@{
                for (j in 0 until columnCount) {
                    val keyUi = keyUis.getOrNull(order[j])
                    if (keyUi == null) {
                        // align columns to right (end) when first column is empty, eg.
                        // |   | 6 | 5 | 4 |(no free space)
                        // | 3 | 2 | 1 | 0 |(no free space)
                        gravity = if (j == 0) gravityEnd else gravityStart
                    } else {
                        add(keyUi.root, lParams(keyWidth, keyHeight))
                    }
                }
            }, lParams(width = matchParent))
        }
    }

    private fun markFocus(index: Int) {
        keyUis.getOrNull(index)?.apply {
            root.background = focusBackground
            textView.setTextColor(theme.genericActiveForegroundColor)
        }
    }

    private fun markInactive(index: Int) {
        keyUis.getOrNull(index)?.apply {
            root.background = null
            textView.setTextColor(theme.popupTextColor)
        }
    }

    override fun onChangeFocus(x: Float, y: Float): Boolean {
        // The shell's padding is not part of the grid.
        val gx = x - pad
        val gy = y - pad
        // move to next row when gesture moves above 30% from bottom of current row
        var newRow = rowCount - (gy / keyHeight - 0.2).roundToInt()
        // move to next column when gesture moves out of current column
        var newColumn = floor(gx / keyWidth).toInt()
        // retain focus when gesture moves between ±2 rows/columns of range
        if (newRow < -2 || newRow > rowCount + 1 || newColumn < -2 || newColumn > columnCount + 1) {
            onDismissSelf(this)
            return true
        }
        newRow = limitIndex(newRow, rowCount)
        newColumn = limitIndex(newColumn, columnCount)
        val newFocus = keyOrders[newRow][newColumn]
        if (newFocus < keyUis.size) {
            markInactive(focusedIndex)
            markFocus(newFocus)
            focusedIndex = newFocus
        }
        return false
    }

    override fun onTrigger(): KeyAction? {
        val key = keys.getOrNull(focusedIndex) ?: return null
        return if (key.codePointCount(0, key.length) == 1) KeyAction.CharacterAction(key)
        else KeyAction.CommitAction(key)
    }

}
