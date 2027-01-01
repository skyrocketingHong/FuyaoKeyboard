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
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.KeyboardService
import ing.fuyaoskyrocket.keyboard.input.keyboard.LandscapeLayout
import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction
import ing.fuyaoskyrocket.keyboard.input.bar.toolbarResources
import ing.fuyaoskyrocket.keyboard.lm.InputMode
import ing.fuyaoskyrocket.keyboard.lm.InputModel
import ing.fuyaoskyrocket.keyboard.lm.ModeChange
import ing.fuyaoskyrocket.keyboard.lm.applyMode
import ing.fuyaoskyrocket.keyboard.lm.changeNeeded
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.update.RimeUpdateService
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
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

    fun landscapeLayouts(anchor: View) {
        dismiss()
        val setting = AppPrefs.getInstance().keyboard.landscapeLayout
        val current = setting.getValue()
        val labels = anchor.context.toolbarResources()
        popup = PopupMenu(anchor.context, anchor).apply {
            LandscapeLayout.entries.forEach { layout ->
                menu.add(labels.getString(layout.stringRes)).apply {
                    isCheckable = true
                    isChecked = layout == current
                    setOnMenuItemClickListener {
                        if (anchor.isShown && anchor.isAttachedToWindow) setting.setValue(layout)
                        true
                    }
                }
            }
            menu.setGroupCheckable(0, true, true)
            setOnDismissListener { if (popup === it) popup = null }
            show()
        }
    }

    /** No network I/O or file pickers from the IME. The settings page confirms missing data. */
    fun inputModes(anchor: View) {
        dismiss()
        val active = InputMode.current()
        val labels = anchor.context.toolbarResources()
        popup = PopupMenu(anchor.context, anchor).apply {
            InputModel.entries.forEach { mode ->
                menu.add(labels.getString(mode.stringRes)).apply {
                    isCheckable = true
                    isChecked = mode == active.model
                    setOnMenuItemClickListener {
                        changeMode(active.copy(model = mode))
                        true
                    }
                }
            }
            menu.add(labels.getString(R.string.lm_mode)).setOnMenuItemClickListener {
                AppUtil.launchMainToInputModel(service)
                true
            }
            setOnDismissListener { if (popup === it) popup = null }
            show()
        }
    }

    private fun changeMode(requested: InputMode) {
        lookup = service.lifecycleScope.launch {
            try {
                val updates = RimeUpdateService.manager.state
                val before = updates.value
                if (before.isInProgress || RimeRepository.busy.value) return@launch service.toast(R.string.lm_busy)
                val state = RimeUpdateService.wanxiangStatus()
                if (before !== updates.value || RimeRepository.busy.value) return@launch service.toast(R.string.lm_busy)
                val next = requested.forInstalled(state)
                if (next.changeNeeded(state) == ModeChange.ModelRequired) {
                    service.toast(R.string.wanxiang_required)
                    AppUtil.launchMainToInputModel(service)
                    return@launch
                }
                val job = next.applyMode(state) { service.toast(next.model.stringRes) }
                if (job != null) {
                    job.join()
                    if (updates.value is ing.fuyaoskyrocket.keyboard.rime.update.UpdateState.Failed)
                        service.toast(R.string.rime_operation_failed)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                service.toast(R.string.rime_operation_failed)
            }
        }
    }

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
        val labels = anchor.context.toolbarResources()
        popup = PopupMenu(anchor.context, anchor).apply {
            menu.setGroupDividerEnabled(true)
            var group = 0
            options.forEach { option ->
                // Translate only commands supplied by the IME. Schema names and option states are user data.
                val title = if (action.icon != "rime") option.shortText else when (option.name) {
                    "ascii_mode" -> labels.getString(R.string.rime_ascii_mode)
                    "rime-deploy" -> labels.getString(R.string.rime_deploy)
                    "rime-sync" -> labels.getString(R.string.rime_sync)
                    else -> option.shortText
                }
                if (option.isSeparator) group++ else menu.add(group, option.id, 0, title).apply {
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
