// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.clipboard

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.data.clipboard.*
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardEntry
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.GlassRole
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.keyboard.frostedSurface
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
) : InputWindow.ExtendedInputWindow<ClipboardPartsWindow>(scrollsUnderTitle = true, scrollsUnderDock = true) {
    private val theme by manager.theme()
    private val service by manager.inputMethodService()
    private val windows: InputWindowManager by manager.must()
    override val title get() = context.getString(R.string.clipboard_split)

    override fun onCreateView() = context.textPanel {
        val parts by produceState<List<ClipboardPart>?>(null) {
            value = withContext(Dispatchers.Default) { splitClipboard(entry.text, entry.sensitive) }
        }
        val ready = parts
        if (ready == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                FuyaoText(stringResource(R.string.loading), color = Color(theme.keyTextColor))
            }
        } else {
            Picker(ready)
        }
    }

    @Composable
    private fun Picker(parts: List<ClipboardPart>) {
        var selection by remember { mutableStateOf(BitSet()) }
        val result = remember(selection) { selectedText(entry.text, parts, selection) }
        Box(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val inset = with(density) { titleInsetPx.toDp() }
            val dock = with(density) { windows.dockInsetPx.toDp() }
            var controlsPx by remember { mutableIntStateOf(with(density) { 56.dp.roundToPx() }) }
            val footerPx = windows.dockInsetPx + controlsPx
            val footer = with(density) { footerPx.toDp() }
            val list = rememberLazyListState()
            val drag = remember { WordSelection() }
            LazyColumn(
                modifier = Modifier.fillMaxSize()
                    .then(drag.gestures(list, titleInsetPx, footerPx, { selection }) { selection = it })
                    .keyboardScrollEdge(list, titleInsetPx, footerPx),
                state = list, overscrollEffect = null,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = inset + 8.dp, bottom = footer + 8.dp)
            ) {
                // Bound the amount of layout work even for a long paragraph without line breaks.
                items((parts.size + 23) / 24) { group ->
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (index in group * 24 until minOf(group * 24 + 24, parts.size)) {
                            DisposableEffect(index) { onDispose { drag.cells.remove(index) } }
                            val cell = Modifier.onGloballyPositioned { drag.cells[index] = it }
                            Word(parts[index].text, selection[index], cell) {
                                selection = (selection.clone() as BitSet).apply { flip(index) }
                            }
                        }
                    }
                }
            }
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = dock)
                    .onSizeChanged { controlsPx = it.height }
                    // Keep taps between the two controls off the words scrolling behind them.
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                    .padding(start = 8.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val all = selection.cardinality() == parts.size
                FuyaoTonalButton(stringResource(if (all) R.string.clear else android.R.string.selectAll),
                    onClick = { selection = BitSet().apply { if (!all) set(0, parts.size) } })
                FuyaoText(result.take(256), Modifier.weight(1f).padding(horizontal = 8.dp),
                    color = Color(theme.keyTextColor), maxLines = 1, overflow = TextOverflow.Ellipsis)
                FuyaoButton(stringResource(android.R.string.paste), enabled = result.isNotEmpty(), onClick = {
                    if (windows.isAttached(this@ClipboardPartsWindow) && !entry.sensitive && service.pasteClipboardText(result)) {
                        consumed()
                        windows.attachWindow(KeyboardWindow)
                    }
                })
            }
        }
    }

    @Composable
    private fun Word(text: String, checked: Boolean, modifier: Modifier, toggle: () -> Unit) {
        val ink = Color(if (checked) theme.genericActiveForegroundColor else theme.keyTextColor)
        // Unselected words share the frosted fill of the other clipboard entries.
        val fill = Color(if (checked) theme.genericActiveBackgroundColor
            else theme.frostedSurface(theme.clipboardEntryColor, GlassRole.Letter))
        AppPanel(modifier, cornerRadius = 12.dp, color = fill, contentColor = ink) {
            Box(Modifier.sizeIn(minWidth = 40.dp, minHeight = 40.dp)
                .toggleable(checked, role = Role.Checkbox) { toggle() }, contentAlignment = Alignment.Center) {
                FuyaoText(
                    if (text.length <= 80) text else text.take(77) + "…",
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = AppUiTheme.textStyles.body.copy(fontSize = 15.sp, lineHeight = 20.sp),
                    color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                // Overlay the tick so selection never changes wrapping or moves adjacent words.
                if (checked) FuyaoIcon(ImageVector.vectorResource(R.drawable.ic_ms_check), null,
                    Modifier.align(Alignment.BottomEnd).padding(2.dp).size(11.dp), ink)
            }
        }
    }

    override fun onAttached() = Unit
    override fun onDetached() = Unit
}
