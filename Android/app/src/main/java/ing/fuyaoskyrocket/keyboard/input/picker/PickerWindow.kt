/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.picker

import android.content.res.Configuration
import android.view.View
import androidx.annotation.StringRes
import androidx.lifecycle.lifecycleScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.core.KeySym
import ing.fuyaoskyrocket.keyboard.core.KeySymMapping
import ing.fuyaoskyrocket.keyboard.data.RecentlyUsed
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiLibrary
import ing.fuyaoskyrocket.keyboard.input.PanelSegments
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcastReceiver
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dependency.inputView
import ing.fuyaoskyrocket.keyboard.input.dependency.rimeConnection
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.CommonKeyActionListener
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyActionListener
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.keyboard.profile
import ing.fuyaoskyrocket.keyboard.input.popup.PopupComponent
import ing.fuyaoskyrocket.keyboard.input.wm.EssentialWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.mechdancer.dependency.manager.must

class PickerWindow(
    override val key: Key,
    private val data: () -> List<Pair<PickerData.Category, Array<String>>>,
    private val popupPreview: Boolean = true,
    private val policy: PickerPolicy = DefaultPickerPolicy()
) : InputWindow.ExtendedInputWindow<PickerWindow>(scrollsUnderDock = true), EssentialWindow, InputBroadcastReceiver {
    enum class Key(@StringRes val label: Int) : EssentialWindow.Key {
        Symbol(R.string.picker_symbols),
        Emoji(R.string.picker_emoji),
        Emoticon(R.string.picker_emoticons)
    }

    private val modes = listOf(Key.Emoji, Key.Symbol, Key.Emoticon)
    private val theme by manager.theme()
    private val input by manager.inputView()
    private val service by manager.inputMethodService()
    private val rime by manager.rimeConnection()
    private val windows: InputWindowManager by manager.must()
    private val common: CommonKeyActionListener by manager.must()
    private val popup: PopupComponent by manager.must()
    private val rows by lazy {
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val fields = ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs.getInstance().keyboard.gridRows
        pickerRows(key, landscape, (if (landscape) fields.second else fields.first).getValue())
    }
    private val recent by lazy { RecentlyUsed(key.name, 36) }
    private var groups = emptyList<Pair<PickerData.Category, List<String>>>()
    private var loaded: Any? = null
    private var refresh: Job? = null
    private var search: EmojiSearch? = null
    internal val searchInput get() = search?.input
    private lateinit var layout: PickerLayout
    private lateinit var bar: View
    private val gridCells by lazy { cells() }

    override fun animateEnter(lastWindow: InputWindow) = false
    override fun animateExit(nextWindow: InputWindow) = false
    override val showTitle = false

    private fun dispatch(action: KeyAction) {
        common.listener.onKeyAction(action, KeyActionListener.Source.Keyboard)
    }

    private fun commit(text: String) {
        if (!windows.isAttached(this)) return
        dispatch(KeyAction.CommitAction(text))
        if (text.singleOrNull()?.isDigit() != true) {
            recent.insert(text)
            layout.post { if (windows.isAttached(this)) display() }
        }
    }

    private fun switch(name: String) {
        (windows.getEssentialWindow(KeyboardWindow) as KeyboardWindow).switchLayout(name)
        windows.attachWindow(KeyboardWindow)
    }

    private fun cells() = PickerCells(theme, key, policy, popupPreview, popup.listener, ::commit)

    override fun onCreateView(): View {
        layout = PickerLayout(context, theme, key, rows, gridCells, ::switch) {
            dispatch(KeyAction.SymAction(KeySym(KeySymMapping.KeySym_BackSpace)))
        }
        if (key == Key.Emoji) {
            EmojiLibrary.load()
            search = EmojiSearch(context, theme, layout, cells(), rime, popup.listener, ::switchMode) { commit(policy.transform(it)) }
        }
        bar = search?.bar ?: layout.header(PanelSegments(
            context, theme, modes.map { context.getString(it.label) }, modes.indexOf(key)
        ) { switchMode(modes[it]) })
        return layout
    }

    private fun switchMode(mode: Key) {
        if (mode != key) dispatch(KeyAction.PickerSwitchAction(mode))
    }

    override fun onCreateBarExtension(): View = bar

    private fun display() {
        val items = recent.items.take(recent.limit)
        val data = PickerGrid(listOf(items) + groups.map { it.second }, rows)
        layout.display(data, listOf(PickerData.RecentlyUsedCategory) + groups.map { it.first }, items.size)
    }

    private fun refreshCatalog() {
        val token = policy.invalidateKey()
        if (token != loaded) {
            loaded = token
            val updated = if (key == Key.Emoji) EmojiLibrary.state.value.catalog else null
            groups = data().mapIndexedNotNull { index, (category, source) ->
                val values = (updated?.groups?.getOrNull(index) ?: source).filter(policy::filter)
                if (values.isEmpty()) null else category to values
            }
            search?.catalog = groups.flatMap { it.second }
        }
        display()
    }

    override fun onImeUpdate(ime: InputMethodEntry) {
        if (!::layout.isInitialized) return
        layout.setAscii(ime.ascii)
        searchInput?.select(ime)
        if (key == Key.Symbol && gridCells.profile != ime.profile()) {
            gridCells.profile = ime.profile()
            gridCells.notifyItemRangeChanged(0, gridCells.itemCount)
        }
    }

    override fun onDockInsetChanged(root: View, inset: Int) = layout.setDockInset(inset)

    override fun onAttached() {
        layout.bindDock(input.panelDock)
        onImeUpdate(rime.runImmediately { inputMethodEntryCached })
        refreshCatalog()
        if (key == Key.Emoji) {
            refresh = service.lifecycleScope.launch {
                EmojiLibrary.appearance.collect {
                    if (loaded != policy.invalidateKey()) refreshCatalog()
                }
            }
        }
    }

    internal fun closeOverlay() = search?.cancel() == true || (::layout.isInitialized && layout.closeCategories())

    override fun onDetached() {
        layout.bindDock(null)
        refresh?.cancel()
        refresh = null
        closeOverlay()
        popup.dismissAll()
    }
}
