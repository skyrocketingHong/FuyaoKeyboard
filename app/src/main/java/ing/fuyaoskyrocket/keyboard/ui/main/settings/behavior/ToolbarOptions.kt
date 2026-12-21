// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import ing.fuyaoskyrocket.ui.component.FuyaoSettingsSurface
import ing.fuyaoskyrocket.ui.component.FuyaoText
import ing.fuyaoskyrocket.ui.component.FuyaoIconButton
import ing.fuyaoskyrocket.ui.component.FuyaoCheckbox
import ing.fuyaoskyrocket.ui.AppUiTheme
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import ing.fuyaoskyrocket.ui.component.FuyaoIcon
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.NumberSetting
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardSizeDraft
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader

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
            FuyaoIconButton(onClick = {
                toolbarActions.setValue(ToolbarAction.defaults)
                toolbarAlternateIcons.setValue(emptyList())
            }) {
                FuyaoIcon(ImageVector.vectorResource(R.drawable.ic_ms_restart_alt), stringResource(R.string.reset), Modifier.size(20.dp))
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
    Row(if (visible) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().FuyaoSettingsSurface(),
        verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).toggleable(visible, role = Role.Checkbox) { checked ->
                toolbarActions.setValue(if (checked) actions + item else actions - item)
            },
            verticalAlignment = Alignment.CenterVertically
        ) {
            FuyaoCheckbox(visible, null, Modifier.padding(horizontal = 12.dp))
            FuyaoText(label, Modifier.weight(1f).padding(vertical = 10.dp), style = AppUiTheme.textStyles.body)
        }
        if (visible && !compact) choices()
        if (!visible) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            if (symbol != null && item !in variants) FuyaoText(symbol)
            else FuyaoIcon(ImageVector.vectorResource(if (item in variants) item.alternate else item.icon), null, Modifier.size(22.dp))
        }
    }
    if (visible && compact) Row(Modifier.fillMaxWidth()) {
        Spacer(Modifier.weight(1f))
        choices()
    }
}

@Composable
private fun IconChoices(item: ToolbarAction, label: String, symbol: String?, alternate: Boolean, choose: (Boolean) -> Unit) {
    val colors = AppUiTheme.palette
    Row(Modifier.selectableGroup()) {
        listOf(item.icon, item.alternate).forEachIndexed { index, icon ->
            val selected = (index == 1) == alternate
            Box(Modifier.size(44.dp).selectable(selected, role = Role.RadioButton) { choose(index == 1) },
                contentAlignment = Alignment.Center) {
                if (index == 0 && symbol != null) {
                    Box(Modifier.size(34.dp).then(if (selected) Modifier.background(colors.accent, CircleShape) else Modifier),
                        contentAlignment = Alignment.Center) {
                        FuyaoText(symbol, color = if (selected) colors.onAccent else colors.foreground, maxLines = 1)
                    }
                } else FuyaoIcon(ImageVector.vectorResource(icon), stringResource(R.string.toolbar_icon_choice, label, index + 1),
                    Modifier.size(34.dp).then(if (selected) Modifier.background(colors.accent, CircleShape) else Modifier)
                        .padding(6.dp),
                    tint = if (selected) colors.onAccent else colors.foreground)
            }
        }
    }
}
