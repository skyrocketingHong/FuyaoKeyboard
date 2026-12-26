// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.content.ClipData
import android.text.InputType
import android.view.inputmethod.EditorInfo
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.KeyboardService
import ing.fuyaoskyrocket.keyboard.utils.clipboardManager
import ing.fuyaoskyrocket.keyboard.utils.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun protectedEditor(inputType: Int, imeOptions: Int): Boolean =
    imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0 || passwordEditor(inputType)

internal fun passwordEditor(inputType: Int): Boolean {
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    return when (inputType and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        else -> false
    }
}

/** Do not deliver queued clipboard text to a different editor after a focus change. */
internal fun KeyboardService.pasteClipboardText(text: String): Boolean {
    val connection = currentInputConnection ?: return false
    val editor = currentInputEditorInfo ?: return false
    postRimeJob {
        val current = withContext(Dispatchers.Main.immediate) {
            currentInputConnection === connection && currentInputEditorInfo === editor && currentInputStarted
        }
        if (current) commitLiteral(text)
    }
    return true
}

internal enum class ClipboardRoute { SystemCopy, LiteralPaste, Editor, NoSelection, NoText, Restricted }

internal fun copyRoute(restricted: Boolean, selected: CharSequence?, hasSelection: Boolean) = when {
    restricted -> ClipboardRoute.Restricted
    !selected.isNullOrEmpty() -> ClipboardRoute.SystemCopy
    selected == null && hasSelection -> ClipboardRoute.Editor
    else -> ClipboardRoute.NoSelection
}

internal fun pasteRoute(restricted: Boolean, hasClip: Boolean, text: CharSequence?) = when {
    restricted -> ClipboardRoute.Editor
    !text.isNullOrEmpty() -> ClipboardRoute.LiteralPaste
    hasClip && text == null -> ClipboardRoute.Editor // let the editor handle non-text MIME types
    else -> ClipboardRoute.NoText
}

/**
 * Swipe and editing-panel shortcuts share this path. A context-menu return value only acknowledges
 * dispatch. Never retry it with a second paste, and never fall back to stale keyboard history.
 */
internal fun KeyboardService.transferClipboard(copy: Boolean) {
    val connection = currentInputConnection
    val editor = currentInputEditorInfo
    if (connection == null || editor == null) {
        toast(R.string.clip_action_unavailable)
        return
    }
    val restricted = protectedEditor(editor.inputType, editor.imeOptions)
    // The same queue as typing keeps an immediate V behind a C, even with a slow host.
    postRimeJob {
        try {
            // getSelectedText may wait on a Binder response. Do not block the UI or inspect passwords.
            val selected = if (copy && !restricted) {
                val stillFocused = withContext(Dispatchers.Main.immediate) {
                    currentInputConnection === connection && currentInputEditorInfo === editor
                }
                if (!stillFocused) return@postRimeJob
                connection.getSelectedText(0)
            } else null
            val literal = withContext(Dispatchers.Main.immediate) {
                if (currentInputConnection !== connection || currentInputEditorInfo !== editor) {
                    return@withContext null
                }
                val clip = if (!copy && !restricted) clipboardManager.primaryClip else null
                val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                val text = item?.text
                val route = if (copy) copyRoute(restricted, selected, currentInputSelection.isNotEmpty())
                    else pasteRoute(restricted, item != null, text)
                when (route) {
                    ClipboardRoute.SystemCopy -> clipboardManager.setPrimaryClip(
                        ClipData.newPlainText("", checkNotNull(selected).toString())
                    )
                    ClipboardRoute.LiteralPaste -> return@withContext checkNotNull(text).toString()
                    ClipboardRoute.Editor -> {
                        val id = if (copy) android.R.id.copy else android.R.id.paste
                        if (!connection.performContextMenuAction(id)) toast(R.string.clip_action_unavailable)
                    }
                    ClipboardRoute.NoSelection -> toast(R.string.clip_select_first)
                    ClipboardRoute.NoText -> toast(R.string.clip_no_text)
                    ClipboardRoute.Restricted -> toast(R.string.clip_protected)
                }
                null
            }
            if (literal != null) commitLiteral(literal)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            // No exception details in logs or UI: the clipboard may hold sensitive material.
            withContext(Dispatchers.Main.immediate) { toast(R.string.clip_action_unavailable) }
        }
    }
}
