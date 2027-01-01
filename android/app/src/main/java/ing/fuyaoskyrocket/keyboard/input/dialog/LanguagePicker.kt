// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.dialog

import java.util.Locale
import android.view.View
import android.widget.PopupWindow
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.input.InputView
import ing.fuyaoskyrocket.keyboard.input.bar.toolbarContext
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import splitties.dimensions.dp

private fun InputMethodEntry.matches(current: InputMethodEntry) =
    if (ascii) current.ascii else !current.ascii &&
        (if (profileId.isEmpty()) schemaId == current.schemaId else profileId == current.profileId)

internal fun nextKeyboard(entries: List<InputMethodEntry>, current: InputMethodEntry): InputMethodEntry? {
    if (entries.isEmpty()) return null
    return entries[(entries.indexOfFirst { it.matches(current) } + 1) % entries.size]
}

internal fun InputView.languagePicker(
    entries: List<InputMethodEntry>, current: InputMethodEntry, anchor: View?,
    onDismiss: (PopupWindow) -> Unit, choose: (InputMethodEntry) -> Unit
): PopupWindow? {
    val labels = context.toolbarContext()
    val items = buildList {
        add(KeyboardMenuItem(labels.getString(R.string.dock_manage)) { AppUtil.launchMainToInputMethodList(context) })
        for (entry in entries) {
            val selected = entry.matches(current)
            val title = if (entry.ascii) labels.getString(R.string.rime_ascii_mode)
                else entry.schemaName.ifBlank { entry.schemaId }
            val detail = if (entry.ascii) null else listOfNotNull(
                labels.getString(if (entry.schemaId.startsWith("native:")) R.string.profiles_native else R.string.rime_title),
                entry.language.takeIf { it.isNotBlank() && it != "und" }?.let {
                    Locale.forLanguageTag(it).getDisplayName(labels.resources.configuration.locales[0])
                }?.takeUnless { it == title },
                labels.getString(if (entry.layout == "nine") R.string.binding_nine else R.string.profile_qwerty)
            ).joinToString(" / ")
            val tag = if (entry.ascii) "en-US" else entry.language.takeIf { it.isNotBlank() }
            add(KeyboardMenuItem(title, selected, detail, languageTag = tag) { choose(entry) })
        }
    }
    return service.showKeyboardMenu(anchor ?: keyboardView, items,
        dockHeight = if (anchor == null) navigationInset + dp(48) else null, onDismiss = onDismiss)
}
