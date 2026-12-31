// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.editing

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlags
import ing.fuyaoskyrocket.keyboard.core.ConversionInput
import ing.fuyaoskyrocket.keyboard.core.SmartConversion
import ing.fuyaoskyrocket.keyboard.input.KeyboardService
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcastReceiver
import ing.fuyaoskyrocket.keyboard.input.clipboard.textPanel
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.GlassRole
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.keyboard.frostedSurface
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import org.mechdancer.dependency.manager.must

private enum class Pad(val label: Int) {
    Numbers(R.string.convert_numbers), Units(R.string.convert_units), Date(R.string.convert_date),
    Text(R.string.convert_text), Code(R.string.convert_code), Radicals(R.string.convert_radicals)
}

private val units = listOf(
    "×" to "倍速", "km" to "公里", "m" to "米", "cm" to "厘米", "mm" to "毫米",
    "m²" to "平方米", "m³" to "立方米", "kg" to "千克", "g" to "克", "mL" to "毫升",
    "℃" to "摄氏度", "km/h" to "公里每小时", "kV" to "千伏", "V" to "伏", "mA" to "毫安",
    "kW" to "千瓦", "kWh" to "千瓦时", "MPa" to "兆帕", "dB" to "分贝", "Hz" to "赫兹",
    "kHz" to "千赫兹", "MHz" to "兆赫兹", "GHz" to "吉赫兹", "μs" to "微秒",
    "GB" to "吉字节", "Mbps" to "兆比特每秒"
)

/** The editable buffer lives only in this panel. It never requests focus from the host editor. */
internal class ConversionWindow private constructor(
    private val source: ConversionInput,
    initial: String,
    private val current: () -> Boolean
) : InputWindow.ExtendedInputWindow<ConversionWindow>(), InputBroadcastReceiver {
    private val service by manager.inputMethodService()
    private val windows: InputWindowManager by manager.must()
    private val theme by manager.theme()
    private var text by mutableStateOf(initial)
    private var pad by mutableStateOf(if (initial.any(Char::isLetter)) Pad.Text else Pad.Numbers)
    private var pending by mutableStateOf(false)
    private var lookup: Job? = null

    companion object {
        fun open(service: KeyboardService, windows: InputWindowManager): Boolean {
            if (!service.canConvert()) return false
            val editor = service.currentInputEditorInfo ?: return false
            val connection = service.currentInputConnection ?: return false
            val (start, end) = service.currentInputSelection
            fun selection() = runCatching { connection.getSelectedText(0)?.toString() }.getOrNull()
            val selected = when {
                start == end -> ""
                end - start in 1..192 -> selection()?.takeIf { it.length == end - start }
                else -> null
            }
            if (selected == null || selected.any(Char::isISOControl)) {
                service.toast(R.string.convert_invalid)
                return true
            }
            fun sameEditor() = service.canConvert() && editor === service.currentInputEditorInfo &&
                connection === service.currentInputConnection &&
                service.currentInputSelection.rangeEquals(start, end) &&
                (selected.isEmpty() || selected == selection())
            service.freezeModelOrder()
            service.postRimeJob {
                val input = conversionInput()
                withContext(Dispatchers.Main.immediate) {
                    if (!sameEditor()) return@withContext
                    if (input == null || selected.isNotEmpty() && input.text.isNotEmpty()) {
                        service.toast(R.string.convert_invalid)
                    } else {
                        windows.attachWindow(ConversionWindow(input, selected.ifEmpty { input.text }, ::sameEditor))
                    }
                }
            }
            return true
        }
    }

    private fun close() {
        if (windows.isAttached(this)) windows.attachWindow(KeyboardWindow)
    }

    private fun choose(result: String) {
        if (pending || !windows.isAttached(this)) return
        if (!current()) return close()
        pending = true
        service.postRimeJob {
            val accepted = consumeConversion(source)
            withContext(Dispatchers.Main.immediate) {
                if (!windows.isAttached(this@ConversionWindow)) return@withContext
                if (accepted && current()) service.commitText(result, selectedSuggestion = true)
                close()
            }
        }
    }

    private fun append(value: String) {
        if (!pending && text.length + value.length <= 192) text += value
    }

    override val showTitle = false
    override fun onCreateBarExtension() = context.textPanel {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Control(R.drawable.ic_ms_arrow_back, R.string.back_to_keyboard, ::close)
            val position = rememberScrollState()
            LaunchedEffect(text) { position.scrollTo(position.maxValue) }
            FuyaoText(text.ifEmpty { stringResource(R.string.convert_title) },
                Modifier.weight(1f).horizontalScroll(position), maxLines = 1, color = Color(theme.keyTextColor))
            Control(R.drawable.ic_ms_close, R.string.clear) { text = "" }
            Control(R.drawable.ic_ms_backspace, R.string.backspace) {
                if (text.isNotEmpty()) text = text.substring(0, text.offsetByCodePoints(text.length, -1))
            }
        }
    }

    @Composable
    private fun Control(icon: Int, label: Int, click: () -> Unit) {
        FuyaoIconButton(onClick = { if (!pending) click() }, modifier = Modifier.size(44.dp)) {
            FuyaoIcon(ImageVector.vectorResource(icon), stringResource(label),
                modifier = Modifier.size(20.dp), tint = Color(theme.keyTextColor))
        }
    }

    override fun onCreateView() = context.textPanel {
        Column(Modifier.fillMaxSize().padding(horizontal = 6.dp)) {
            key(text, pad) { Results(text, pad) }
            val scroll = rememberScrollState()
            val dock = windows.dockInsetPx
            Column(Modifier.weight(1f).keyboardScrollEdge(scroll, footerPx = dock)
                .verticalScroll(scroll, overscrollEffect = null)
                .padding(bottom = with(LocalDensity.current) { dock.toDp() }),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(Pad.entries) { page ->
                        Key(stringResource(page.label), active = page == pad, tab = true) { pad = page }
                    }
                }
                key(pad) { Keypad(pad) }
                Spacer(Modifier.height(4.dp))
            }
        }
    }

    @Composable
    private fun Results(query: String, mode: Pad) {
        var result by remember { mutableStateOf(emptyList<String>()) }
        DisposableEffect(query, mode) {
            if (query.isNotEmpty()) {
                lookup = service.postRimeJob {
                    val variants = when (mode) {
                        Pad.Radicals -> radicalCandidates(query.lowercase().replace("'", ""))
                        Pad.Text -> chineseVariants(query)
                        else -> emptyList()
                    }
                    val words = if (mode == Pad.Radicals) variants else withContext(Dispatchers.Default) {
                        (variants + SmartConversion.results(query, manual = true)).distinct()
                    }
                    withContext(Dispatchers.Main.immediate) { result = words }
                }
            }
            onDispose { lookup?.cancel() }
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
            if (result.isEmpty()) {
                FuyaoText(stringResource(if (mode == Pad.Radicals) R.string.convert_components else R.string.convert_hint),
                    Modifier.padding(horizontal = 8.dp), color = Color(theme.keyTextColor), maxLines = 2)
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(result) { word ->
                        Key(word, active = true) { if (text == query && pad == mode) choose(word) }
                    }
                }
            }
        }
    }

    @Composable
    private fun Keypad(page: Pad) {
        when (page) {
            Pad.Units -> LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                items(units) { (label, unit) ->
                    Key(label) {
                        val previous = units.map { it.second }.filter { text.endsWith(it) }
                            .maxByOrNull(String::length).orEmpty()
                        text = text.removeSuffix(previous)
                        append(unit)
                    }
                }
            }
            Pad.Date -> {
                val commands = listOf(
                    stringResource(R.string.convert_today) to "今天",
                    stringResource(R.string.convert_time) to "现在",
                    stringResource(R.string.convert_lunar) to "农历",
                    stringResource(R.string.convert_unix) to "时间戳",
                    "UUID" to "uuid"
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(commands) { (label, value) -> Key(label) { text = value } }
                }
            }
            else -> Unit
        }
        val rows = when (page) {
            Pad.Text, Pad.Radicals -> "abcdefghijklmnopqrstuvwxyz".map(Char::toString).chunked(7)
            Pad.Code -> listOf("U+", "0x", "0b", "0o", "0", "1", "2", "3", "4", "5",
                "6", "7", "8", "9", "A", "B", "C", "D", "E", "F").chunked(5)
            else -> "789÷(456×)123-^0.√+元".map(Char::toString).chunked(5)
        }
        for (keys in rows) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (value in keys) {
                    Key(value, Modifier.weight(1f)) {
                        if (value.length > 1) text = value else append(value)
                    }
                }
            }
        }
    }

    @Composable
    private fun Key(label: String, modifier: Modifier = Modifier, active: Boolean = false,
                    tab: Boolean = false, click: () -> Unit) {
        val ink = Color(if (active) theme.genericActiveForegroundColor else theme.keyTextColor)
        val fill = Color(if (active) theme.genericActiveBackgroundColor
            else theme.frostedSurface(theme.clipboardEntryColor, GlassRole.Letter))
        AppPanel(modifier, cornerRadius = 10.dp, color = fill, contentColor = ink) {
            val semantics = if (tab) Modifier.semantics { selected = active } else Modifier
            Box(semantics.fillMaxWidth().sizeIn(minWidth = 42.dp, minHeight = 44.dp)
                .clickable(enabled = !pending, role = if (tab) Role.Tab else Role.Button, onClick = click)
                .padding(horizontal = if (label.length == 1) 4.dp else 10.dp),
                contentAlignment = Alignment.Center) {
                FuyaoText(label, maxLines = 1, color = ink)
            }
        }
    }

    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {
        // A restart can keep the previous keyboard layout alive, never the selected text.
        text = ""
        pending = true
        windows.view.post { close() }
    }

    override fun onAttached() = Unit
    override fun onDetached() {
        lookup?.cancel()
        text = ""
    }
}
