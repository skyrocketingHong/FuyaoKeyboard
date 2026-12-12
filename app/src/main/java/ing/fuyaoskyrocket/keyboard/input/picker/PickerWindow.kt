/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.picker

import android.view.View
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.transition.Transition
import androidx.viewpager2.widget.ViewPager2
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiLibrary
import ing.fuyaoskyrocket.keyboard.data.theme.hasKeyBorders
import ing.fuyaoskyrocket.keyboard.input.broadcast.ReturnKeyDrawableComponent
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.CommonKeyActionListener
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyActionListener
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.popup.PopupAction
import ing.fuyaoskyrocket.keyboard.input.popup.PopupActionListener
import ing.fuyaoskyrocket.keyboard.input.popup.PopupComponent
import ing.fuyaoskyrocket.keyboard.input.usesGboardControls
import ing.fuyaoskyrocket.keyboard.input.wm.EssentialWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.mechdancer.dependency.manager.must

class PickerWindow(
    override val key: Key,
    private val data: List<Pair<PickerData.Category, Array<String>>>,
    private val density: PickerPageUi.Density,
    private val popupPreview: Boolean = true,
    private val followKeyBorder: Boolean = true,
    private val policy: PickerPolicy = DefaultPickerPolicy()
) : InputWindow.ExtendedInputWindow<PickerWindow>(), EssentialWindow {

    enum class Key(@StringRes val label: Int) : EssentialWindow.Key {
        Symbol(R.string.picker_symbols),
        Emoji(R.string.picker_emoji),
        Emoticon(R.string.picker_emoticons)
    }

    private val modes = listOf(Key.Emoji, Key.Symbol, Key.Emoticon)
    private val theme by manager.theme()
    private val windowManager: InputWindowManager by manager.must()
    private val commonKeyActionListener: CommonKeyActionListener by manager.must()
    private val popup: PopupComponent by manager.must()
    private val returnKeyDrawable: ReturnKeyDrawableComponent by manager.must()


    private lateinit var pickerLayout: PickerLayout
    private lateinit var pickerPagesAdapter: PickerPagesAdapter

    override fun enterAnimation(lastWindow: InputWindow): Transition? = null

    override fun exitAnimation(nextWindow: InputWindow): Transition? = null

    private val keyActionListener = KeyActionListener { it, source ->
        when (it) {
            is KeyAction.LayoutSwitchAction -> {
                // Switch to NumberKeyboard before attaching KeyboardWindow
                (windowManager.getEssentialWindow(KeyboardWindow) as KeyboardWindow)
                    .switchLayout(it.act)
                // The real switchLayout (detachCurrentLayout and attachLayout) in KeyboardWindow is postponed,
                // so we have to postpone attachWindow as well
                ContextCompat.getMainExecutor(context).execute {
                    windowManager.attachWindow(KeyboardWindow)
                }
            }

            is KeyAction.CharacterAction -> {
                // we want the behavior of CommitAction (commit the character as-is),
                // but don't want to include it in recently used list
                commonKeyActionListener.listener.onKeyAction(KeyAction.CommitAction(it.act), source)
            }

            else -> {
                if (it is KeyAction.CommitAction) {
                    pickerPagesAdapter.insertRecent(it.text)
                }
                commonKeyActionListener.listener.onKeyAction(it, source)
            }
        }
    }

    private val popupActionListener: PopupActionListener by lazy {
        PopupActionListener {
            when (it) {
                is PopupAction.PreviewAction -> {
                    if (!popupPreview) return@PopupActionListener
                }
                is PopupAction.ShowKeyboardAction -> {
                    // prevent ViewPager from consuming swipe gesture when popup keyboard shown
                    pickerLayout.pager.isUserInputEnabled = false
                }
                is PopupAction.DismissAction -> {
                    // restore ViewPager scrolling
                    pickerLayout.pager.isUserInputEnabled = true
                }
                else -> {}
            }
            popup.listener.onPopupAction(it)
        }
    }

    override fun onCreateView() = PickerLayout(context, theme, showNumberPad = key == Key.Symbol).apply {
        pickerLayout = this
        if (key == Key.Emoji) {
            EmojiLibrary.load()
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                private var refresh: Job? = null

                override fun onViewAttachedToWindow(v: View) {
                    refresh = v.findViewTreeLifecycleOwner()?.lifecycleScope?.launch {
                        EmojiLibrary.state.collect { if (it.ready && !it.busy) refreshPages() }
                    }
                }

                override fun onViewDetachedFromWindow(v: View) {
                    refresh?.cancel()
                    refresh = null
                }
            })
        }
        val bordered = followKeyBorder && theme.hasKeyBorders
        val layout = when {
            !theme.usesGboardControls -> density
            key == Key.Emoji -> PickerPageUi.Density.emoji(resources.configuration.fontScale)
            key == Key.Symbol -> PickerPageUi.Density.Symbols
            else -> density
        }
        pickerPagesAdapter = PickerPagesAdapter(
            theme, keyActionListener, popupActionListener, data,
            layout, key.name, bordered, policy
        )
        modesUi.setTabs(modes.map { PickerData.Category(it.label) }) { index ->
            val mode = modes[index]
            if (mode != key) {
                keyActionListener.onKeyAction(
                    KeyAction.PickerSwitchAction(mode), KeyActionListener.Source.Keyboard
                )
            }
        }
        modesUi.activateTab(modes.indexOf(key))
        setCategories()
        pager.apply {
            adapter = pickerPagesAdapter
            selectPage(pickerPagesAdapter.firstContentPage)
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageScrolled(
                    position: Int,
                    positionOffset: Float,
                    positionOffsetPixels: Int
                ) {
                    val range = pickerPagesAdapter.getCategoryRangeOfPage(position)
                    paginationUi.updatePageCount(range.run { last - first + 1 })
                    paginationUi.updateScrollProgress(position - range.first, positionOffset)
                }

                override fun onPageSelected(position: Int) {
                    tabsUi.activateTab(pickerPagesAdapter.getCategoryIndexOfPage(position))
                    popup.dismissAll()
                }
            })
        }
    }

    private fun setCategories() = with(pickerLayout) {
        tabsUi.setTabs(pickerPagesAdapter.getCategoryList()) { index ->
            selectPage(pickerPagesAdapter.getRangeOfCategoryIndex(index).first)
        }
    }

    private fun selectPage(page: Int) = with(pickerLayout) {
        pager.setCurrentItem(page, false)
        tabsUi.activateTab(pickerPagesAdapter.getCategoryIndexOfPage(page))
        val range = pickerPagesAdapter.getCategoryRangeOfPage(page)
        paginationUi.updatePageCount(range.last - range.first + 1)
        paginationUi.updateScrollProgress(page - range.first, 0f)
    }

    override fun onCreateBarExtension() = pickerLayout.modesUi.root

    private fun refreshPages() {
        val page = pickerLayout.pager.currentItem
        val category = pickerPagesAdapter.getCategoryOfPage(page)
        val pageOffset = page - pickerPagesAdapter.getCategoryRangeOfPage(page).first
        if (pickerPagesAdapter.refreshIfNeeded()) {
            popup.dismissAll()
            setCategories()
            val range = pickerPagesAdapter.getRangeOfCategory(category)
            selectPage(range?.let { (it.first + pageOffset).coerceAtMost(it.last) }
                ?: pickerPagesAdapter.firstContentPage)
        }
    }

    override fun onAttached() {
        refreshPages()
        pickerLayout.embeddedKeyboard.apply {
            onReturnDrawableUpdate(returnKeyDrawable.resourceId)
            keyActionListener = this@PickerWindow.keyActionListener
            popupActionListener = this@PickerWindow.popupActionListener
        }
    }

    override fun onDetached() {
        popup.dismissAll()
        pickerLayout.pager.isUserInputEnabled = true
        pickerLayout.embeddedKeyboard.apply {
            keyActionListener = null
            popupActionListener = null
        }
    }

    override val showTitle = false
}
