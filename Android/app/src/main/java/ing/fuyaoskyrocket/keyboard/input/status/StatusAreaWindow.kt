/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.status

import android.content.res.Configuration
import android.os.Parcelable
import android.view.View
import android.view.inputmethod.EditorInfo
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.Action
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlags
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.input.PanelSegments
import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcastReceiver
import ing.fuyaoskyrocket.keyboard.input.candidates.candidateStyle
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.ExpandedGrid
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.window.ExpandedGridWindow
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dependency.rimeConnection
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import splitties.dimensions.dp

internal class StatusAreaWindow(
    private val launch: (ToolbarAction, View) -> Unit, close: () -> Boolean
) : ExpandedGridWindow<StatusAreaWindow>(), InputBroadcastReceiver {
    private enum class Section(val label: Int) {
        Settings(R.string.toolbar_settings), Tools(R.string.settings_tools), Rime(R.string.rime_title)
    }

    private val service by manager.inputMethodService()
    private val theme by manager.theme()
    private val rime by manager.rimeConnection()
    private val commands by lazy { StatusActions(service) }
    private val prefs = AppPrefs.getInstance()
    private val layout = prefs.keyboard.landscapeLayout.getValue()
    private val landscape get() = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val style = prefs.keyboard.candidateStyle().copy(indexSize = 0)
    private val adapter by lazy {
        StatusAreaAdapter(context, theme, style, style.columns(landscape, windows.view.width, context.dp(44)))
    }
    private var section = Section.Settings
    private var actions = emptyArray<Action>()
    private var loadMenu: Job? = null
    private var dispatcher: OnBackInvokedDispatcher? = null
    private val back = OnBackInvokedCallback { close() }

    override val grid by lazy {
        val tabs = PanelSegments(context, theme, Section.entries.map { context.getString(it.label) }) {
            commands.dismiss()
            section = Section.entries[it]
            refresh(reset = true)
            if (section == Section.Rime) refreshMenu()
        }
        ExpandedGrid(context, theme, titleInsetPx, tabs, style.rowHeight).apply {
            recyclerView.layoutManager = adapter.manager
            recyclerView.adapter = adapter
        }
    }

    // An appearance switch can rebuild the entire IME. Restore this list only for
    // the same layout; picking another keyboard should immediately show its keys.
    fun settingsScroll(): Parcelable? = if (section == Section.Settings && layout == prefs.keyboard.landscapeLayout.getValue())
        adapter.manager.onSaveInstanceState() else null

    fun restoreScroll(state: Parcelable) = adapter.manager.onRestoreInstanceState(state)

    override fun onCreateView(): View {
        // Populate the first drag frame without starting input jobs before the user commits.
        actions = rime.runImmediately { statusAreaActionsCached }
        refresh(reset = false)
        return super.onCreateView()
    }

    private fun refresh(reset: Boolean) {
        val allowed = service.editorAllowsShortcut()
        adapter.entries = buildList {
            fun action(title: Int, run: (View) -> Unit) {
                add(StatusAreaEntry(context.getString(title)) { anchor ->
                    if (windows.isAttached(this@StatusAreaWindow) && (!allowed || service.editorAllowsShortcut())) run(anchor)
                })
            }
            fun shortcut(item: ToolbarAction) = action(item.label) { launch(item, it) }
            fun toggle(title: Int, preference: ManagedPreference.PBool) {
                add(StatusAreaEntry(context.getString(title), preference.getValue()) {
                    if (windows.isAttached(this@StatusAreaWindow)) {
                        preference.setValue(!preference.getValue())
                        refresh(reset = false)
                    }
                })
            }
            when (section) {
                Section.Settings -> with(prefs.keyboard) {
                    if (landscape) shortcut(ToolbarAction.Landscape)
                    shortcut(ToolbarAction.Palette)
                    action(R.string.typing_settings) { AppUtil.launchMainToTyping(context) }
                    if (allowed) {
                        shortcut(ToolbarAction.Model)
                        action(R.string.voice_settings) { AppUtil.launchMainToVoice(context) }
                    }
                    shortcut(ToolbarAction.Settings)
                    toggle(R.string.keyboard_dock, customDock)
                    toggle(R.string.show_lang_switch_key, showLangSwitchKey)
                    toggle(R.string.show_candidate_index, showCandidateIndex)
                    toggle(R.string.popup_on_key_press, popupOnKeyPress)
                    toggle(R.string.use_system_font, useSystemFont)
                    toggle(R.string.space_swipe_move_cursor, spaceSwipeMoveCursor)
                    toggle(R.string.swipe_delete_by_word, swipeDeleteByWord)
                }
                Section.Tools -> {
                    if (allowed) {
                        shortcut(ToolbarAction.Clipboard)
                        shortcut(ToolbarAction.Phrases)
                        shortcut(ToolbarAction.Edit)
                        if (service.canConvert()) shortcut(ToolbarAction.Convert)
                        if (prefs.internal.editorInfoInspector.getValue()) shortcut(ToolbarAction.Inspector)
                    }
                    shortcut(ToolbarAction.Emoji)
                    shortcut(ToolbarAction.Symbols)
                    shortcut(ToolbarAction.Emoticons)
                    shortcut(ToolbarAction.InputMethod)
                }
                Section.Rime -> {
                    shortcut(ToolbarAction.Rime)
                    if (allowed) {
                        shortcut(ToolbarAction.Reload)
                        for (item in actions) {
                            add(StatusAreaEntry(item.shortText, item.isChecked.takeIf { item.isCheckable }) {
                                if (windows.isAttached(this@StatusAreaWindow) && service.editorAllowsShortcut()) commands.open(it, item)
                            })
                        }
                    }
                }
            }
        }
        if (reset) adapter.manager.scrollToPositionWithOffset(0, 0)
    }

    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {
        commands.dismiss()
        loadMenu?.cancel()
        actions = rime.runImmediately { statusAreaActionsCached }
        refresh(reset = true)
        if (section == Section.Rime) refreshMenu()
    }

    override fun onStatusAreaUpdate(actions: Array<Action>) {
        this.actions = actions
        if (section == Section.Rime) {
            commands.dismiss()
            refresh(reset = false)
        }
    }

    private fun refreshMenu() {
        if (!windows.isAttached(this) || !service.editorAllowsShortcut()) return
        loadMenu?.cancel()
        loadMenu = service.postRimeJob {
            val data = statusArea()
            withContext(Dispatchers.Main.immediate) {
                if (windows.isAttached(this@StatusAreaWindow) && service.editorAllowsShortcut()) onStatusAreaUpdate(data)
            }
        }
    }

    override fun onAttached() {
        dispatcher = grid.findOnBackInvokedDispatcher()
        dispatcher?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, back)
    }

    override fun onDetached() {
        dispatcher?.unregisterOnBackInvokedCallback(back)
        dispatcher = null
        loadMenu?.cancel()
        commands.dismiss()
        super.onDetached()
    }
}
