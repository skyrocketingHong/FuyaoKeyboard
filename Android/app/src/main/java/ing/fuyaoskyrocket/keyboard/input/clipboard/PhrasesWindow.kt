// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.clipboard

import android.content.ClipData
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import ing.fuyaoskyrocket.ui.component.deleteViewport
import ing.fuyaoskyrocket.ui.component.rememberDeleteEffects
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.DiffUtil
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.clipboard.SavedPhrases
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dependency.inputView
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.keyboard.pasteClipboardText
import ing.fuyaoskyrocket.keyboard.input.keyboard.protectedEditor
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import ing.fuyaoskyrocket.keyboard.utils.clipboardManager
import ing.fuyaoskyrocket.keyboard.utils.toast
import kotlinx.coroutines.launch
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp

internal class PhrasesWindow : InputWindow.ExtendedInputWindow<PhrasesWindow>(scrollsUnderTitle = true, scrollsUnderDock = true) {
    private val service by manager.inputMethodService()
    private val host by manager.inputView()
    private val windows: InputWindowManager by manager.must()
    private val theme by manager.theme()
    override val title get() = context.getString(R.string.phrases)

    private val phrases = object : ListAdapter<String, TextCardHolder>(object : DiffUtil.ItemCallback<String>() {
        override fun areItemsTheSame(oldItem: String, newItem: String) = oldItem == newItem
        override fun areContentsTheSame(oldItem: String, newItem: String) = oldItem == newItem
    }) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = TextCardHolder(parent)

        override fun onBindViewHolder(holder: TextCardHolder, position: Int) {
            val phrase = getItem(position)
            fun current() = currentList.getOrNull(holder.bindingAdapterPosition) == phrase
            holder.bind(phrase, ClipboardAdapter.excerptText(phrase), theme,
                paste = { if (current()) paste(phrase) },
                longPress = { if (current()) showMenu(holder.itemView, phrase) })
        }

        override fun onViewRecycled(holder: TextCardHolder) = holder.clear()
    }

    private fun showMenu(target: View, phrase: String) {
        val editor = service.currentInputEditorInfo ?: return
        if (protectedEditor(editor.inputType, editor.imeOptions)) return
        val actions = listOf(android.R.string.copy, R.string.edit, R.string.share, R.string.delete)
        host.cardMenu.show(target, actions, confirmDelete = true) { action ->
            if (!windows.isAttached(this) || phrase !in SavedPhrases.items.value.orEmpty()) return@show
            when (action) {
                android.R.string.copy -> context.clipboardManager.setPrimaryClip(ClipData.newPlainText("", phrase))
                R.string.edit -> AppUtil.launchPhrases(context, editKey = SavedPhrases.editKey(phrase))
                R.string.share -> service.sharePanelText(phrase)
                R.string.delete -> service.lifecycleScope.launch {
                    val current = service.currentInputEditorInfo
                    target.captureCard(phrase, current == null || protectedEditor(current.inputType, current.imeOptions))
                    val result = SavedPhrases.update(phrase, null)
                    if (result != R.string.done) service.toast(result)
                }
            }
        }
    }

    private fun paste(phrase: String) {
        val editor = service.currentInputEditorInfo ?: return
        if (protectedEditor(editor.inputType, editor.imeOptions)) return
        if (!service.pasteClipboardText(phrase)) return
        windows.attachWindow(KeyboardWindow)
    }

    override fun onCreateView() = context.textPanel {
        val items by SavedPhrases.items.collectAsState()
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { failed = SavedPhrases.load() != R.string.done }
        LaunchedEffect(items) { phrases.submitList(items) }
        val message = when {
            failed -> R.string.phrase_problem
            items?.isEmpty() == true -> R.string.phrase_empty
            else -> null
        }
        val exits = rememberDeleteEffects(items.orEmpty())
        Box(Modifier.fillMaxSize().deleteViewport(exits)) {
            TextPanelBody(phrases, theme, message, R.drawable.ic_ms_chat_bubble, titleInsetPx, windows.dockInsetPx, exits,
                action = if (failed) R.string.phrases else R.string.phrase_add) { AppUtil.launchPhrases(context, add = !failed) }
        }
    }

    override fun onCreateBarExtension() = LinearLayout(context).apply {
        addView(ToolButton(context, R.drawable.ic_ms_add, theme).apply {
            contentDescription = context.getString(R.string.phrase_add)
            setOnClickListener { AppUtil.launchPhrases(context, add = true) }
        }, dp(44), -1)
        addView(ToolButton(context, R.drawable.ic_ms_edit, theme).apply {
            contentDescription = context.getString(R.string.edit)
            setOnClickListener { AppUtil.launchPhrases(context) }
        }, dp(44), -1)
    }

    override fun onAttached() = Unit
    override fun onDetached() { host.cardMenu.dismiss(immediate = true) }
}
