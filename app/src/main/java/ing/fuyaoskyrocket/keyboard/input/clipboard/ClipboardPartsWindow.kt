// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.clipboard

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.clipboard.*
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardEntry
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mechdancer.dependency.manager.must
import java.util.BitSet
import ing.fuyaoskyrocket.keyboard.input.keyboard.pasteClipboardText

/** Only the current panel owns the text and selection. Never save either to instance state. */
internal class ClipboardPartsWindow(
    private val entry: ClipboardEntry, private val consumed: () -> Unit = {}
) : InputWindow.ExtendedInputWindow<ClipboardPartsWindow>(scrollsUnderTitle = true) {
    private val service by manager.inputMethodService()
    private val windows: InputWindowManager by manager.must()
    override val title get() = context.getString(R.string.clipboard_split)

    override fun onCreateView() = context.textPanel {
        val parts by produceState<List<ClipboardPart>?>(null) {
            value = withContext(Dispatchers.Default) { splitClipboard(entry.text, entry.sensitive) }
        }
        Box(Modifier.fillMaxSize()) {
            val ready = parts
            if (ready == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { FuyaoText(stringResource(R.string.loading)) }
            } else {
                Picker(ready)
            }
        }
    }

    @Composable
    private fun Picker(parts: List<ClipboardPart>) {
        var selection by remember { mutableStateOf(BitSet()) }
        val result = remember(selection) { selectedText(entry.text, parts, selection) }
        Column(Modifier.fillMaxSize()) {
            val inset = with(LocalDensity.current) { titleInsetPx.toDp() }
            val list = rememberLazyListState()
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().FuyaoScrollEdge(inset, list),
                state = list, overscrollEffect = null,
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = inset + 6.dp, bottom = 6.dp)
            ) {
                // Bound the amount of layout work even for a long paragraph without line breaks.
                items((parts.size + 23) / 24) { group ->
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (index in group * 24 until minOf(group * 24 + 24, parts.size)) {
                            val checked = selection[index]
                            FuyaoFilterChip(
                                selected = checked,
                                onClick = { selection = (selection.clone() as BitSet).apply { flip(index) } },
                                label = parts[index].text.let { if (it.length <= 80) it else it.take(77) + "…" },
                                modifier = Modifier.semantics { selected = checked },
                                leadingIcon = ImageVector.vectorResource(R.drawable.ic_ms_check)
                            )
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val all = selection.cardinality() == parts.size
                FuyaoTextButton(stringResource(if (all) R.string.clear else android.R.string.selectAll),
                    onClick = { selection = BitSet().apply { if (!all) set(0, parts.size) } })
                FuyaoText(result.take(256), Modifier.weight(1f).padding(horizontal = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                FuyaoButton(stringResource(android.R.string.paste), enabled = result.isNotEmpty(), onClick = {
                    if (windows.isAttached(this@ClipboardPartsWindow) && !entry.sensitive && service.pasteClipboardText(result)) {
                        consumed()
                        windows.attachWindow(KeyboardWindow)
                    }
                })
            }
        }
    }

    override fun onAttached() = Unit
    override fun onDetached() = Unit
}
