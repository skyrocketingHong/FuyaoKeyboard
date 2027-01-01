/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.status

import android.view.View
import android.widget.PopupWindow
import androidx.lifecycle.lifecycleScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.Action
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.KeyboardService
import ing.fuyaoskyrocket.keyboard.input.dialog.KeyboardMenuItem
import ing.fuyaoskyrocket.keyboard.input.dialog.showKeyboardMenu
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
    private var popup: PopupWindow? = null
    private var lookup: Job? = null

    private fun show(anchor: View, items: List<KeyboardMenuItem>) {
        popup?.dismiss()
        popup = service.showKeyboardMenu(anchor, items) { if (popup === it) popup = null }
    }

    fun landscapeLayouts(anchor: View) {
        dismiss()
        val setting = AppPrefs.getInstance().keyboard.landscapeLayout
        val current = setting.getValue()
        val labels = anchor.context.toolbarResources()
        show(anchor, LandscapeLayout.entries.map { layout ->
            KeyboardMenuItem(labels.getString(layout.stringRes), layout == current) { setting.setValue(layout) }
        })
    }

    /** No network I/O or file pickers from the IME. The settings page confirms missing data. */
    fun inputModes(anchor: View) {
        dismiss()
        val active = InputMode.current()
        val labels = anchor.context.toolbarResources()
        show(anchor, buildList {
            for (mode in InputModel.entries) {
                add(KeyboardMenuItem(labels.getString(mode.stringRes), mode == active.model) {
                    changeMode(active.copy(model = mode))
                })
            }
            add(KeyboardMenuItem(labels.getString(R.string.lm_mode), divider = true) {
                AppUtil.launchMainToInputModel(service)
            })
        })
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
        val labels = anchor.context.toolbarResources()
        show(anchor, buildList {
            var divider = false
            for (option in options) {
                if (option.isSeparator) {
                    divider = isNotEmpty()
                    continue
                }
                // Translate only commands supplied by the IME. Schema names and option states are user data.
                val title = if (action.icon != "rime") option.shortText else when (option.name) {
                    "ascii_mode" -> labels.getString(R.string.rime_ascii_mode)
                    "rime-deploy" -> labels.getString(R.string.rime_deploy)
                    "rime-sync" -> labels.getString(R.string.rime_sync)
                    else -> option.shortText
                }
                val checked = if (option.isCheckable) option.isChecked else null
                add(KeyboardMenuItem(title, checked, divider = divider) { activate(option) })
                divider = false
            }
        })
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
