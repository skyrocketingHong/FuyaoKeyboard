/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.popup

import android.content.Context
import android.graphics.Rect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import ing.fuyaoskyrocket.keyboard.input.dialog.KeyboardPopupSurface
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoKeyboardTheme
import ing.fuyaoskyrocket.ui.AppUiTheme
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import kotlin.math.floor
import kotlin.math.roundToInt

/** One physical grid for both drawing and drag selection. Row zero is at the bottom. */
internal class PopupGrid(
    count: Int, width: Int, height: Int, preferredWidth: Int, preferredHeight: Int,
    leftSpace: Int, rightSpace: Int, private val menu: Boolean
) {
    private val maxColumns = if (menu) count else (width / preferredWidth).coerceIn(1, 6)
    val rows = (count + maxColumns - 1) / maxColumns
    val columns = (count + rows - 1) / rows
    val cellWidth = minOf(preferredWidth, width / columns).coerceAtLeast(1)
    val cellHeight = minOf(if (menu) cellWidth else preferredHeight, height / rows).coerceAtLeast(1)
    val focusColumn: Int

    // Item zero sits over the trigger. Fill to its right and left in turn, skipping out-of-bounds cells.
    private val order = IntArray(columns)
    init {
        var col = (columns - 1) / 2
        while (col > 0 && cellWidth * col > leftSpace) col--
        while (col < columns - 1 && cellWidth * (columns - col - 1) > rightSpace) col++
        focusColumn = col
        var next = 1
        for (distance in 1 until columns) {
            if (col + distance < columns) order[col + distance] = next++
            if (col - distance >= 0) order[col - distance] = next++
        }
    }

    fun index(row: Int, column: Int) = row * columns + order[column]

    /** Keep the previous drag thresholds. A hole keeps the current choice, null dismisses the panel. */
    fun hit(x: Float, y: Float): Int? {
        val column = floor(x / cellWidth).toInt()
        val row = if (menu) 0 else rows - (y / cellHeight - 0.2).roundToInt()
        if (column !in -2..(columns + 1) || row !in -2..(rows + 1)) return null
        return index(row.coerceIn(0, rows - 1), column.coerceIn(0, columns - 1))
    }
}

internal abstract class PopupContainerUi(
    override val ctx: Context,
    outerBounds: Rect,
    val triggerBounds: Rect,
    private val onDismissSelf: PopupContainerUi.() -> Unit,
    private val itemCount: Int,
    menu: Boolean
) : Ui {
    private val pad = ctx.dp(4)
    private val inner = Rect(outerBounds).apply { inset(pad, pad) }
    private val grid = PopupGrid(
        itemCount, inner.width(), inner.height(), ctx.dp(if (menu) 48 else 55), ctx.dp(if (menu) 48 else 52),
        triggerBounds.left - inner.left, inner.right - triggerBounds.right, menu
    )
    val width = grid.columns * grid.cellWidth + 2 * pad
    val height = grid.rows * grid.cellHeight + 2 * pad
    val offsetX = ((triggerBounds.width() - grid.cellWidth) / 2 - grid.cellWidth * grid.focusColumn - pad)
        .coerceIn(outerBounds.left - triggerBounds.left,
            maxOf(outerBounds.left, outerBounds.right - width) - triggerBounds.left)
    val offsetY = maxOf(outerBounds.top - triggerBounds.top, -height - ctx.dp(4))

    protected var focusedIndex by mutableIntStateOf(0)
        private set

    // Keep the pointer stream on the original key. A new PopupWindow would break slide-to-select.
    override val root = ComposeView(ctx).apply {
        setContent {
            FuyaoKeyboardTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Options()
                }
            }
        }
    }

    @Composable
    private fun Options() {
        val palette = AppUiTheme.palette
        // Some flat themes delegate selection to native controls and expose identical roles.
        val useAccent = palette.selected == palette.surface
        val highlight = if (useAccent) palette.accent else palette.selected
        val highlightedText = if (useAccent) palette.onAccent else palette.onSelected
        val rowShape = AppUiTheme.shapes.row.roundedShape()
        val density = LocalDensity.current
        val cell = with(density) { Modifier.size(grid.cellWidth.toDp(), grid.cellHeight.toDp()) }
        KeyboardPopupSurface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(with(density) { pad.toDp() })) {
                for (row in grid.rows - 1 downTo 0) {
                    Row {
                        for (column in 0 until grid.columns) {
                            val index = grid.index(row, column)
                            if (index >= itemCount) {
                                Spacer(cell)
                                continue
                            }
                            val active = index == focusedIndex
                            val slot = if (active) cell.background(highlight, rowShape) else cell
                            Box(slot.semantics { selected = active }, contentAlignment = Alignment.Center) {
                                Cell(index, if (active) highlightedText else palette.surfaceContent)
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    protected abstract fun Cell(index: Int, tint: Color)

    fun changeFocus(x: Float, y: Float): Boolean {
        val index = grid.hit(x - offsetX - pad, y - offsetY - pad)
        if (index == null) {
            onDismissSelf(this)
            return true
        }
        if (index < itemCount) focusedIndex = index
        return false
    }

    abstract fun onTrigger(): KeyAction?
}
