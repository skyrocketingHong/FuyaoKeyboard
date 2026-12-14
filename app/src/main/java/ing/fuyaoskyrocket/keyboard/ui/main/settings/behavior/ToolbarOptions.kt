// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import ing.fuyaoskyrocket.keyboard.rime.RimeMenuSwitch

import ing.fuyaoskyrocket.keyboard.ui.compose.ReorderRows
import androidx.compose.foundation.ScrollState

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.NumberSetting
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardSizeDraft
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ToolbarOptions(preview: (KeyboardSizeDraft?) -> Unit) = with(AppPrefs.getInstance().keyboard) {
    rememberPreferenceRevision(this)
    val size = toolbarIconSize.getValue()
    val range = ToolbarAction.iconSizeRange
    SettingsGroup {
        NumberSetting(
            stringResource(R.string.toolbar_icon_size), size, toolbarIconSize.defaultValue, range.first, range.last, "dp",
            onPreview = { preview(if (it == size) null else KeyboardSizeDraft(toolbarIconSize, it)) }
        ) {
            toolbarIconSize.setValue(it)
            preview(null)
        }
    }
    Group(null, toolbarInset, toolbarSlotWidth, barHeight, preview = preview)
}

@Composable
internal fun ToolbarButtons(scroll: ScrollState, switches: List<RimeMenuSwitch>) = with(AppPrefs.getInstance().keyboard) {
    rememberPreferenceRevision(this)
    val actions = toolbarActions.getValue()
    val variants = toolbarAlternateIcons.getValue()
    SectionHeader(stringResource(R.string.toolbar_icons)) {
        if (actions != ToolbarAction.defaults || variants.isNotEmpty()) {
            IconButton(onClick = {
                toolbarActions.setValue(ToolbarAction.defaults)
                toolbarAlternateIcons.setValue(emptyList())
            }) {
                Icon(painterResource(R.drawable.gb_key_undo), stringResource(R.string.reset), Modifier.size(20.dp))
            }
        }
    }
    val options = switches.associateBy { ToolbarAction.option(it.name) }
    val available = (ToolbarAction.entries + options.keys).distinct().filterNot {
        it in actions || (it == ToolbarAction.Inspector && !AppPrefs.getInstance().internal.editorInfoInspector.getValue())
    }
    @Composable
    fun title(item: ToolbarAction): String = item.option?.let { name ->
        options[item]?.states?.joinToString(" / ") ?: name
    } ?: stringResource(item.label)
    if (actions.isNotEmpty()) SettingsGroup {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) {
            val compact = maxWidth < 296.dp || LocalDensity.current.fontScale > 1.25f
            ReorderRows(actions, scroll, true, { title(it) }, { item, step ->
                val index = actions.indexOf(item)
                toolbarActions.setValue(actions.toMutableList().apply { add(index + step, removeAt(index)) })
            }) { item ->
                Column(Modifier.weight(1f)) {
                    ToolbarRow(item, title(item), options[item]?.icon, compact, actions, variants)
                }
            }
        }
    }
    if (available.isNotEmpty()) {
        SectionHeader(stringResource(R.string.toolbar_available))
        SettingsGroup {
            available.forEach { item -> key(item) {
                ToolbarRow(item, title(item), options[item]?.icon, false, actions, variants)
            } }
        }
    }
}

@Composable
private fun AppPrefs.Keyboard.ToolbarRow(
    item: ToolbarAction, label: String, symbol: String?, compact: Boolean, actions: List<ToolbarAction>, variants: List<ToolbarAction>
) {
    val index = actions.indexOf(item)
    val visible = index >= 0
    @Composable
    fun choices() {
        IconChoices(item, label, symbol, item in variants) { alternate ->
            toolbarAlternateIcons.setValue(if (alternate) variants + item else variants - item)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).toggleable(visible, role = Role.Checkbox) { checked ->
                toolbarActions.setValue(if (checked) actions + item else actions - item)
            },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(state = ToggleableState(visible), onClick = null, modifier = Modifier.padding(12.dp))
            Text(label, Modifier.weight(1f).padding(vertical = 10.dp), style = MiuixTheme.textStyles.body1)
        }
        if (visible && !compact) choices()
        if (!visible) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            if (symbol != null && item !in variants) Text(symbol)
            else Icon(painterResource(if (item in variants) item.alternate else item.icon), null, Modifier.size(22.dp))
        }
    }
    if (visible && compact) Row(Modifier.fillMaxWidth()) {
        Spacer(Modifier.weight(1f))
        choices()
    }
}

@Composable
private fun IconChoices(item: ToolbarAction, label: String, symbol: String?, alternate: Boolean, choose: (Boolean) -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.selectableGroup()) {
        listOf(item.icon, item.alternate).forEachIndexed { index, icon ->
            val selected = (index == 1) == alternate
            Box(Modifier.size(44.dp).selectable(selected, role = Role.RadioButton) { choose(index == 1) },
                contentAlignment = Alignment.Center) {
                if (index == 0 && symbol != null) {
                    Box(Modifier.size(34.dp).then(if (selected) Modifier.background(colors.primary, CircleShape) else Modifier),
                        contentAlignment = Alignment.Center) {
                        Text(symbol, color = if (selected) colors.onPrimary else colors.onSurface, maxLines = 1)
                    }
                } else Icon(painterResource(icon), stringResource(R.string.toolbar_icon_choice, label, index + 1),
                    Modifier.size(34.dp).then(if (selected) Modifier.background(colors.primary, CircleShape) else Modifier)
                        .padding(6.dp),
                    tint = if (selected) colors.onPrimary else colors.onSurface)
            }
        }
    }
}
