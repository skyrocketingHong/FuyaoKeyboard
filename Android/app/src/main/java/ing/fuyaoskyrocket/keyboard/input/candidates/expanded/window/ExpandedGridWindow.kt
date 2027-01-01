/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.candidates.expanded.window

import android.view.View
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.ExpandedGrid
import ing.fuyaoskyrocket.keyboard.input.dependency.inputView
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import org.mechdancer.dependency.manager.must

internal abstract class ExpandedGridWindow<T : ExpandedGridWindow<T>> : InputWindow.SimpleInputWindow<T>() {
    final override val scrollsUnderTitle = true
    protected val input by manager.inputView()
    protected val windows: InputWindowManager by manager.must()
    abstract val grid: ExpandedGrid

    private val resize = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncInsets() }

    override fun onDockInsetChanged(root: View, inset: Int) = syncInsets()

    private fun syncInsets() {
        val extra = (input.panelBackdrop.height - input.keyboardView.height).coerceAtLeast(0)
        grid.setInsets(input.compositionInset, windows.dockInsetPx, extra)
        grid.extensions.invalidate()
    }

    override fun onCreateView(): View {
        input.panelBackdrop.addView(grid.extensions)
        input.panelBackdrop.addOnLayoutChangeListener(resize)
        input.keyboardView.addOnLayoutChangeListener(resize)
        grid.addOnLayoutChangeListener(resize)
        syncInsets()
        return grid
    }

    override fun onDetached() {
        grid.drag = null
        grid.removeOnLayoutChangeListener(resize)
        input.keyboardView.removeOnLayoutChangeListener(resize)
        input.panelBackdrop.removeOnLayoutChangeListener(resize)
        input.panelBackdrop.removeView(grid.extensions)
    }
}
