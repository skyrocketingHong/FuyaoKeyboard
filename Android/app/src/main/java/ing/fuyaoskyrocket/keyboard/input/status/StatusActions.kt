/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.status

import android.view.View
import android.widget.PopupMenu
import androidx.lifecycle.lifecycleScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.Action
import ing.fuyaoskyrocket.keyboard.input.KeyboardService
import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.utils.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Menu IDs belong to one Rime snapshot. Resolve a pinned name again on each click. */
internal class StatusActions(private val service: KeyboardService) {
    private var popup: PopupMenu? = null
    private var lookup: Job? = null

    fun open(anchor: View, shortcut: ToolbarAction) {
        dismiss()
        lookup = service.postRimeJob {
            val action = statusArea().firstOrNull {
                if (shortcut == ToolbarAction.Schema) it.name == "schema" && it.icon == "rime"
                else it.name == shortcut.option && it.icon != "rime"
            }
            withContext(Dispatchers.Main.immediate) {
                if (!anchor.isShown || !anchor.isAttachedToWindow) return@withContext
                if (action != null) open(anchor, action) else service.toast(R.string.rime_operation_failed)
            }
        }
    }

    fun open(anchor: View, action: Action) {
        val options = action.menu
        if (options.isNullOrEmpty()) {
            activate(action)
            return
        }
        popup?.dismiss()
        popup = PopupMenu(anchor.context, anchor).apply {
            menu.setGroupDividerEnabled(true)
            var group = 0
            options.forEach { option ->
                if (option.isSeparator) group++ else menu.add(group, option.id, 0, option.shortText).apply {
                    isCheckable = option.isCheckable
                    isChecked = option.isChecked
                    setOnMenuItemClickListener { activate(option); true }
                }
            }
            setOnDismissListener { if (popup === it) popup = null }
            show()
        }
    }

    private fun activate(action: Action) {
        when {
            !action.isCheckable && action.name == "rime-deploy" -> maintain(ToolbarAction.Deploy)
            !action.isCheckable && action.name == "rime-sync" -> maintain(ToolbarAction.Sync)
            else -> service.postRimeJob { activateAction(action.id) }
        }
    }

    fun maintain(action: ToolbarAction) {
        service.lifecycleScope.launch {
            try {
                if (action == ToolbarAction.Sync) RimeRepository.sync()
                else check(RimeRepository.deploy(full = action == ToolbarAction.Deploy).success)
                service.toast(R.string.done)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                service.toast(R.string.rime_operation_failed)
            }
        }
    }

    fun dismiss() {
        lookup?.cancel()
        lookup = null
        popup?.dismiss()
        popup = null
    }
}
