// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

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
    val actions = toolbarActions.getValue()
    val variants = toolbarAlternateIcons.getValue()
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
    SettingsGroup {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            val compact = maxWidth < 296.dp || LocalDensity.current.fontScale > 1.25f
            Column {
                val hidden = ToolbarAction.entries.filterNot { it in actions }
                (actions + hidden).forEach { item ->
                    key(item) {
                        ToolbarRow(item, compact, actions, variants)
                    }
                }
            }
        }
    }
    Group(null, expandToolbarByDefault, toolbarNumRowOnPassword)
}

@Composable
private fun AppPrefs.Keyboard.ToolbarRow(
    item: ToolbarAction, compact: Boolean, actions: List<ToolbarAction>, variants: List<ToolbarAction>
) {
    val index = actions.indexOf(item)
    val visible = index >= 0
    val label = stringResource(item.label)
    @Composable
    fun choices() {
        IconChoices(item, label, item in variants) { alternate ->
            toolbarAlternateIcons.setValue(if (alternate) variants + item else variants - item)
        }
        for (offset in listOf(-1, 1)) {
            val up = offset < 0
            IconButton(
                modifier = Modifier.size(44.dp),
                enabled = index + offset in actions.indices,
                onClick = {
                    val moved = actions.toMutableList()
                    moved.add(index + offset, moved.removeAt(index))
                    toolbarActions.setValue(moved)
                }
            ) {
                Icon(painterResource(if (up) R.drawable.gb_key_up else R.drawable.gb_key_down),
                    stringResource(if (up) R.string.rime_move_up else R.string.rime_move_down, label))
            }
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
    }
    if (visible && compact) Row(Modifier.fillMaxWidth()) {
        Spacer(Modifier.weight(1f))
        choices()
    }
}

@Composable
private fun IconChoices(item: ToolbarAction, label: String, alternate: Boolean, choose: (Boolean) -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.selectableGroup()) {
        listOf(item.icon, item.alternate).forEachIndexed { index, icon ->
            val selected = (index == 1) == alternate
            Box(Modifier.size(44.dp).selectable(selected, role = Role.RadioButton) { choose(index == 1) },
                contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), stringResource(R.string.toolbar_icon_choice, label, index + 1),
                    Modifier.size(34.dp).then(if (selected) Modifier.background(colors.primary, CircleShape) else Modifier)
                        .padding(6.dp),
                    tint = if (selected) colors.onPrimary else colors.onSurface)
            }
        }
    }
}
