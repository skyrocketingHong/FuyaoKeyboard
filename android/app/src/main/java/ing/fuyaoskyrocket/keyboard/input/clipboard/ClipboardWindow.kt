/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.clipboard

import android.app.Dialog
import ing.fuyaoskyrocket.keyboard.input.keyboard.protectedEditor
import android.view.View
import android.widget.LinearLayout
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.dialog.keyboardDialog
import ing.fuyaoskyrocket.keyboard.data.clipboard.ClipboardManager
import ing.fuyaoskyrocket.keyboard.data.clipboard.SavedPhrases
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardEntry
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.input.bar.toolbarResources
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dependency.inputView
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.keyboard.pasteClipboardText
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp

class ClipboardWindow : InputWindow.ExtendedInputWindow<ClipboardWindow>(scrollsUnderTitle = true) {
    private val service by manager.inputMethodService()
    private val host by manager.inputView()
    private val windows: InputWindowManager by manager.must()
    private val theme by manager.theme()
    private val prefs = AppPrefs.getInstance().clipboard
    private var dialog: Dialog? = null
    private var pending by mutableStateOf(emptyList<Int>())
    private var attached = false
    override val title get() = context.toolbarResources().getString(R.string.clipboard)

    private var deletion: DeleteEffects? = null
    private val deleteAll by lazy {
        ToolButton(context, R.drawable.ic_ms_delete_sweep, theme).apply {
            visibility = View.INVISIBLE
            contentDescription = context.getString(R.string.delete_all)
            setOnClickListener {
                service.lifecycleScope.launch {
                    val skipPinned = ClipboardManager.haveUnpinned()
                    if (attached) promptDeleteAll(skipPinned)
                }
            }
        }
    }

    override fun onCreateBarExtension() = LinearLayout(context).apply {
        addView(ToolButton(context, R.drawable.ic_ms_chat_bubble, theme).apply {
            contentDescription = context.getString(R.string.phrases)
            setOnClickListener { windows.attachWindow(PhrasesWindow()) }
        }, dp(44), -1)
        addView(deleteAll, dp(44), -1)
    }

    override fun onCreateView() = context.textPanel {
        rememberPreferenceRevision(prefs)
        val listening = prefs.clipboardListening.getValue()
        val mask = prefs.clipboardMaskSensitive.getValue()
        val adapter = remember(mask) { ClipboardAdapter(theme, mask, ::paste, ::togglePin, ::showMenu) }
        var ids by remember(adapter) { mutableStateOf(emptyList<Int>()) }
        val exits = rememberDeleteEffects(ids)
        DisposableEffect(exits) {
            deletion = exits
            onDispose { if (deletion === exits) deletion = null }
        }
        LaunchedEffect(adapter) {
            adapter.onPagesUpdatedFlow.collect { ids = adapter.snapshot().items.map { it.id } }
        }
        var empty by remember(adapter) { mutableStateOf(ClipboardManager.itemCount == 0) }
        LaunchedEffect(adapter, listening) {
            if (listening) {
                launch { adapter.loadStateFlow.collect { empty = adapter.itemCount == 0 } }
                Pager(PagingConfig(pageSize = 16, enablePlaceholders = false)) {
                    ClipboardManager.allEntries()
                }.flow.collectLatest { adapter.submitData(it) }
            }
        }
        val message = when {
            !listening -> R.string.instruction_enable_clipboard_listening
            empty -> R.string.instruction_copy
            else -> null
        }
        SideEffect { deleteAll.visibility = if (message == null) View.VISIBLE else View.INVISIBLE }
        val dock = windows.dockInsetPx
        val showUndo = pending.isNotEmpty()
        var undoHeight by remember { mutableIntStateOf(0) }
        val footer = dock + if (showUndo) undoHeight else 0
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.matchParentSize().deleteViewport(exits)) {
                key(adapter) {
                    TextPanelBody(adapter, theme, message, R.drawable.ic_ms_assignment, titleInsetPx, footer, exits,
                        onGrid = { allowSwipe(it, adapter) }, action = if (listening) null else R.string.clipboard_enable
                    ) { prefs.clipboardListening.setValue(true) }
                }
            }
            if (showUndo) Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(bottom = with(LocalDensity.current) { dock.toDp() })
                    .onSizeChanged { undoHeight = it.height }
                    // The card floats over the list. Swipes in its margins must not delete another entry.
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            ) { UndoBar() }
        }
    }

    private fun allowSwipe(grid: RecyclerView, adapter: ClipboardAdapter) {
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun onMove(view: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = false
            override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {
                val index = holder.bindingAdapterPosition
                if (attached && index != RecyclerView.NO_POSITION) adapter.peek(index)?.let { delete(it.id) }
            }
        }).attachToRecyclerView(grid)
    }

    private fun paste(entry: ClipboardEntry) {
        if (!service.pasteClipboardText(entry.text)) return
        if (prefs.clipboardReturnAfterPaste.getValue()) windows.attachWindow(KeyboardWindow)
    }

    private fun togglePin(entry: ClipboardEntry) {
        service.lifecycleScope.launch {
            if (entry.pinned) ClipboardManager.unpin(entry.id) else ClipboardManager.pin(entry.id)
        }
    }

    private fun showClipboardDialog(content: @Composable (close: () -> Unit) -> Unit) {
        if (!attached) return
        val host = context.keyboardDialog(title, content)
        dialog = host
        service.showDialog(host)
    }

    private fun showMenu(target: View, entry: ClipboardEntry) {
        val actions = buildList {
            add(if (entry.pinned) R.string.unpin else R.string.pin)
            if (!entry.sensitive) {
                if (prefs.clipboardSegmentation.getValue()) add(R.string.clipboard_split)
                add(R.string.phrase_add)
            }
            add(R.string.edit)
            add(R.string.share)
            add(R.string.delete)
        }
        host.cardMenu.show(target, actions) { action ->
            service.lifecycleScope.launch {
                // The history can change while the menu is open.
                if (ClipboardManager.get(entry.id) != entry || !attached || !prefs.clipboardListening.getValue()) return@launch
                when (action) {
                    R.string.pin, R.string.unpin -> togglePin(entry)
                    R.string.phrase_add -> if (!entry.sensitive) service.toast(SavedPhrases.update(null, entry.text))
                    R.string.clipboard_split -> if (!entry.sensitive && prefs.clipboardSegmentation.getValue()) {
                        windows.attachWindow(ClipboardPartsWindow(entry))
                    }
                    R.string.edit -> AppUtil.launchClipboardEdit(context, entry.id)
                    R.string.share -> service.sharePanelText(entry.text)
                    R.string.delete -> {
                        val editor = service.currentInputEditorInfo
                        target.captureCard(entry.id, entry.sensitive || editor == null ||
                            protectedEditor(editor.inputType, editor.imeOptions))
                        delete(entry.id)
                    }
                }
            }
        }
    }

    private fun promptDeleteAll(skipPinned: Boolean) {
        val summary = if (skipPinned) R.string.delete_all_except_pinned else R.string.delete_all_pinned_items
        showClipboardDialog { close ->
            FuyaoText(stringResource(summary), color = AppUiTheme.palette.surfaceContent)
            DeleteActions(R.string.delete_all, close) {
                close()
                service.lifecycleScope.launch { offerUndo(ClipboardManager.deleteAll(skipPinned)) }
            }
        }
    }

    private fun delete(id: Int) {
        service.lifecycleScope.launch {
            ClipboardManager.delete(id)
            offerUndo(intArrayOf(id))
        }
    }

    private suspend fun offerUndo(ids: IntArray) {
        if (attached) pending = pending + ids.toList()
        else if (ids.isNotEmpty()) ClipboardManager.finishDelete(*ids)
    }

    private fun finishDeletion(undo: Boolean) {
        if (pending.isEmpty()) return
        val ids = pending.toIntArray()
        if (undo) ids.forEach { deletion?.cancel(it) }
        pending = emptyList()
        service.lifecycleScope.launch {
            if (undo) ClipboardManager.undoDelete(*ids) else ClipboardManager.finishDelete(*ids)
        }
    }

    @Composable
    private fun UndoBar() {
        val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
            4000L, containsText = true, containsControls = true
        ) ?: 4000L
        LaunchedEffect(pending) {
            delay(timeout)
            finishDeletion(false)
        }
        FuyaoCard(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                FuyaoText(stringResource(R.string.num_items_deleted, pending.size),
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                FuyaoTextButton(stringResource(R.string.undo), onClick = { finishDeletion(true) })
            }
        }
    }

    override fun onAttached() { attached = true }

    override fun onDetached() {
        attached = false
        host.cardMenu.dismiss(immediate = true)
        dialog?.dismiss()
        dialog = null
        finishDeletion(false)
    }
}
