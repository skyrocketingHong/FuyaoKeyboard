/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.status

import android.os.Parcelable
import android.view.View
import android.view.inputmethod.EditorInfo
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.Action
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlags
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.input.PanelSegments
import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction
import ing.fuyaoskyrocket.keyboard.input.bar.toolbarResources
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcastReceiver
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.ExpandedGrid
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.window.ExpandedGridWindow
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dependency.rimeConnection
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.rime.RimeMenuSwitch
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

internal class StatusAreaWindow(
    private val launch: (ToolbarAction, View) -> Unit, private val close: () -> Boolean
) : ExpandedGridWindow<StatusAreaWindow>(), InputBroadcastReceiver {
    private val service by manager.inputMethodService()
    private val theme by manager.theme()
    private val rime by manager.rimeConnection()
    private val commands by lazy { StatusActions(service) }
    private val labels by lazy { context.toolbarResources() }
    private val prefs = AppPrefs.getInstance()
    private val layout = prefs.keyboard.landscapeLayout.getValue()
    private val adapter by lazy { StatusAreaAdapter(context, theme, windows.view.width) }
    private var section = QuickSection.Settings
    private var switches = emptyList<RimeMenuSwitch>()
    private var loadMenu: Job? = null
    private var dispatcher: OnBackInvokedDispatcher? = null
    private val back = OnBackInvokedCallback { close() }

    override val grid by lazy {
        val tabs = PanelSegments(context, theme, QuickSection.entries.map { labels.getString(it.label) }) {
            commands.dismiss()
            loadMenu?.cancel()
            section = QuickSection.entries[it]
            refresh(reset = true)
            if (section == QuickSection.Rime) refreshMenu()
        }
        ExpandedGrid(context, theme, titleInsetPx, tabs, adapter.rowHeightDp).apply {
            recyclerView.layoutManager = adapter.manager
            recyclerView.adapter = adapter
            recyclerView.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
                adapter.resize(right - left)
            }
        }
    }

    // An appearance switch can rebuild the entire IME. Restore this list only for
    // the same layout; picking another keyboard should immediately show its keys.
    fun settingsScroll(): Parcelable? = if (section == QuickSection.Settings && layout == prefs.keyboard.landscapeLayout.getValue())
        adapter.manager.onSaveInstanceState() else null

    fun restoreScroll(state: Parcelable) = adapter.manager.onRestoreInstanceState(state)

    override fun onCreateView(): View {
        // Populate the first drag frame without starting input jobs before the user commits.
        refresh(reset = false)
        return super.onCreateView()
    }

    private fun refresh(reset: Boolean) {
        val allowed = service.editorAllowsShortcut()
        val convert = allowed && service.canConvert()
        val variants = prefs.keyboard.toolbarAlternateIcons.getValue()
        val catalog = ToolbarAction.catalog(switches, prefs.internal.editorInfoInspector.getValue())
        adapter.entries = buildList {
            fun mounted() = windows.isAttached(this@StatusAreaWindow) && !windows.revealing

            for ((item, switch) in catalog) {
                if (item.quickSection != section || !item.allowedInQuickSettings(allowed, convert)) continue
                val title = when (item) {
                    ToolbarAction.Status -> R.string.back_to_keyboard
                    ToolbarAction.Ascii -> R.string.quick_ascii
                    ToolbarAction.Inspector -> R.string.quick_inspector
                    ToolbarAction.InputMethod -> R.string.quick_input_method
                    ToolbarAction.Sync -> R.string.quick_sync
                    else -> item.label
                }
                val label = switch?.label ?: labels.getString(title)
                val description = when {
                    switch != null -> switch.states.joinToString(" / ")
                    item == ToolbarAction.Status -> label
                    else -> labels.getString(item.label)
                }
                val checked = when {
                    item == ToolbarAction.Ascii -> rime.runImmediately { inputMethodEntryCached.ascii }
                    switch != null && switch.options.isEmpty() -> switch.index == 1
                    else -> null
                }
                add(StatusAreaEntry(label, item.iconFor(variants), description,
                    switch?.icon?.takeIf { item.useSymbol(variants) }, checked) { anchor ->
                    if (!mounted() || !item.allowedInQuickSettings(service.editorAllowsShortcut(), service.canConvert())) {
                        return@StatusAreaEntry
                    }
                    when {
                        item == ToolbarAction.Status -> close()
                        item == ToolbarAction.Schema || item.option != null -> commands.open(anchor, item)
                        else -> launch(item, anchor)
                    }
                })
            }

            if (section != QuickSection.Settings) return@buildList
            fun toggle(title: Int, icon: Int, preference: ManagedPreference.PBool, short: Int = title) {
                add(StatusAreaEntry(labels.getString(short), icon, labels.getString(title), checked = preference.getValue()) {
                    if (mounted()) {
                        preference.setValue(!preference.getValue())
                        refresh(reset = false)
                    }
                })
            }
            add(StatusAreaEntry(labels.getString(R.string.typing_settings), R.drawable.ic_ms_gesture) {
                if (mounted()) AppUtil.launchMainToTyping(context)
            })
            if (allowed) add(StatusAreaEntry(labels.getString(R.string.quick_voice_settings), R.drawable.ic_ms_mic_gear,
                labels.getString(R.string.voice_settings)) {
                if (mounted() && service.editorAllowsShortcut()) AppUtil.launchMainToVoice(context)
            })
            with(prefs.keyboard) {
                toggle(R.string.keyboard_dock, R.drawable.ic_ms_keyboard_hide, customDock)
                toggle(R.string.show_lang_switch_key, R.drawable.ic_ms_translate, showLangSwitchKey, R.string.quick_language_key)
                toggle(R.string.show_candidate_index, R.drawable.ic_ms_format_list_bulleted, showCandidateIndex, R.string.tab_candidate_index)
                toggle(R.string.popup_on_key_press, R.drawable.ic_ms_chat_bubble, popupOnKeyPress, R.string.quick_key_preview)
                toggle(R.string.use_system_font, R.drawable.ic_ms_text_fields, useSystemFont, R.string.quick_font)
                toggle(R.string.space_swipe_move_cursor, R.drawable.ic_ms_space_bar, spaceSwipeMoveCursor, R.string.quick_cursor)
                toggle(R.string.swipe_delete_by_word, R.drawable.ic_ms_backspace, swipeDeleteByWord, R.string.quick_word_delete)
            }
        }
        if (reset) adapter.manager.scrollToPositionWithOffset(0, 0)
    }

    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {
        commands.dismiss()
        loadMenu?.cancel()
        switches = emptyList()
        refresh(reset = true)
        if (section == QuickSection.Rime) refreshMenu()
    }

    override fun onStatusAreaUpdate(actions: Array<Action>) = refreshMenu()

    override fun onImeUpdate(ime: InputMethodEntry) {
        switches = emptyList()
        if (section == QuickSection.Rime) {
            refresh(reset = false)
            refreshMenu()
        }
    }

    /** Resolve the same options as Toolbar buttons. Menu IDs are obtained only at tap time. */
    private fun refreshMenu() {
        if (section != QuickSection.Rime || !windows.isAttached(this) || !service.editorAllowsShortcut()) return
        commands.dismiss()
        loadMenu?.cancel()
        loadMenu = service.postRimeJob {
            val available = toolbarSwitches()
            withContext(Dispatchers.Main.immediate) {
                if (!windows.isAttached(this@StatusAreaWindow) || section != QuickSection.Rime ||
                    !service.editorAllowsShortcut()) return@withContext
                switches = available
                refresh(reset = false)
            }
        }
    }

    override fun onAttached() {
        dispatcher = grid.findOnBackInvokedDispatcher()
        dispatcher?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, back)
        if (section == QuickSection.Rime) refreshMenu()
    }

    override fun onDetached() {
        dispatcher?.unregisterOnBackInvokedCallback(back)
        dispatcher = null
        loadMenu?.cancel()
        commands.dismiss()
        super.onDetached()
    }
}
