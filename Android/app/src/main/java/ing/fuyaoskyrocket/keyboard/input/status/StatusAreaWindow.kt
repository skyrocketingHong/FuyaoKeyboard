/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.status

import android.view.View
import androidx.core.view.updatePadding
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.Action
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardBarColor
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcastReceiver
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import splitties.views.backgroundColor
import splitties.views.dsl.recyclerview.recyclerView
import splitties.views.recyclerview.gridLayoutManager

internal class StatusAreaWindow(private val launch: (ToolbarAction, View) -> Unit) :
    InputWindow.ExtendedInputWindow<StatusAreaWindow>(scrollsUnderTitle = true, scrollsUnderDock = true), InputBroadcastReceiver {
    private val service by manager.inputMethodService()
    private val theme by manager.theme()
    private val commands by lazy { StatusActions(service) }
    private val adapter by lazy {
        object : StatusAreaAdapter() {
            override val theme = this@StatusAreaWindow.theme
            override fun onItemClick(view: View, entry: StatusAreaEntry) {
                when (entry) {
                    is StatusAreaEntry.Shortcut -> launch(entry.action, view)
                    is StatusAreaEntry.RimeEngine -> commands.open(view, entry.action)
                }
            }
        }
    }
    override val title get() = context.getString(R.string.status_area)

    override fun onStatusAreaUpdate(actions: Array<Action>) {
        val shortcuts = listOfNotNull(ToolbarAction.Palette, ToolbarAction.Rime, ToolbarAction.Reload,
            ToolbarAction.Settings, ToolbarAction.Phrases, ToolbarAction.Convert.takeIf { service.canConvert() },
            ToolbarAction.Inspector.takeIf {
                AppPrefs.getInstance().internal.editorInfoInspector.getValue()
            })
        adapter.entries = (shortcuts.map { StatusAreaEntry.Shortcut(it, context.getString(it.label)) } +
            actions.map { StatusAreaEntry.fromAction(it) }).toTypedArray()
    }

    override fun onDockInsetChanged(root: View, inset: Int) = root.updatePadding(bottom = inset)

    override fun onCreateView() = context.recyclerView {
        keyboardScrollEdge(titleInsetPx)
        backgroundColor = theme.keyboardBarColor()
        layoutManager = gridLayoutManager(4)
        adapter = this@StatusAreaWindow.adapter
    }

    private var loadMenu: Job? = null
    override fun onAttached() {
        onStatusAreaUpdate(emptyArray())
        loadMenu = service.postRimeJob {
            val data = statusArea()
            withContext(Dispatchers.Main.immediate) { onStatusAreaUpdate(data) }
        }
    }

    override fun onDetached() {
        loadMenu?.cancel()
        commands.dismiss()
    }
}
