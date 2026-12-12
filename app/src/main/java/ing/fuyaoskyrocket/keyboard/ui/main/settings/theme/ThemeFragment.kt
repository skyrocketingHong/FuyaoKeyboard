/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.theme

import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceProvider
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedSettings
import ing.fuyaoskyrocket.keyboard.data.theme.GboardPalette
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.ui.compose.ContinuousCornerShape
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim

class ThemeFragment : ComposeFragment() {
    private val prefs = ThemeManager.prefs

    @Composable
    override fun Content() {
        var revision by remember { mutableIntStateOf(0) }
        DisposableEffect(prefs) {
            val listener = ManagedPreferenceProvider.OnChangeListener { revision++ }
            prefs.registerOnChangeListener(listener)
            onDispose { prefs.unregisterOnChangeListener(listener) }
        }
        val skin = remember(revision) { prefs.skin.getValue() }
        val selectedPalette = remember(revision) { prefs.materialPalette.getValue() }
        val options = remember(revision) {
            prefs.managedPreferencesUi.filter {
                it.key != prefs.skin.key && it.key != prefs.materialPalette.key &&
                    it.key != prefs.navbarBackground.key && it.isEnabled() &&
                    (skin == KeyboardSkin.Classic || it.key !in classicOnly)
            }
        }
        FuyaoScreen {
            Column(
                modifier = Modifier.align(Alignment.CenterHorizontally)
                    .widthIn(max = 700.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                key(revision) { KeyboardPreview() }
                Surface(shape = ContinuousCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.selectableGroup()) {
                        KeyboardSkin.entries.forEach { value ->
                            Row(
                                modifier = Modifier.fillMaxWidth().selectable(
                                    selected = value == skin, role = Role.RadioButton,
                                    onClick = { prefs.skin.setValue(value) }
                                ).padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                RadioButton(selected = value == skin, onClick = null)
                                Text(stringResource(value.stringRes), style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
                when (skin) {
                    KeyboardSkin.Classic -> ThemeAction(R.string.keyboard_skin_classic_themes, SettingsRoute.ClassicThemes)
                    KeyboardSkin.Material -> PaletteOptions(selectedPalette)
                    KeyboardSkin.Hyper -> ThemeAction(R.string.rime_hyperos_diagnostics, SettingsRoute.HyperOsDiagnostics)
                }
                ManagedSettings(prefs, entries = options)
            }
        }
    }

    private val classicOnly = setOf(
        prefs.keyHorizontalMargin.key, prefs.keyVerticalMargin.key,
        prefs.textEditingButtonRadius.key, prefs.clipboardEntryRadius.key
    )

    @Composable
    private fun ThemeAction(title: Int, route: SettingsRoute) {
        Surface(shape = ContinuousCornerShape(20.dp)) {
            ListItem(
                headlineContent = { Text(stringResource(title)) },
                trailingContent = { Icon(painterResource(R.drawable.ic_baseline_keyboard_arrow_right_24), null) },
                modifier = Modifier.clickable(role = Role.Button) { navigateWithAnim(route) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            )
        }
    }

    @Composable
    private fun PaletteOptions(current: GboardPalette) {
        SectionHeader(stringResource(R.string.material_palette)) {
            Text(stringResource(current.stringRes), style = MaterialTheme.typography.bodyMedium)
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.Center
        ) {
            GboardPalette.entries.forEach { item ->
                val label = stringResource(item.stringRes)
                val chosen = current == item
                val fill = item.swatchColor?.let { Color(it) } ?: MaterialTheme.colorScheme.primary
                Box(
                    modifier = Modifier.size(52.dp)
                        .selectable(chosen, role = Role.RadioButton, onClick = { prefs.materialPalette.setValue(item) })
                        .semantics { contentDescription = label }.padding(4.dp)
                        .then(if (chosen) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
                        .padding(5.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                        .background(fill, CircleShape)
                )
            }
        }
    }

    @Composable
    private fun KeyboardPreview() {
        AndroidView(
            modifier = Modifier.fillMaxWidth().height(164.dp),
            factory = { context ->
                val preview = KeyboardPreviewUi(context, ThemeManager.keyboardTheme)
                FrameLayout(context).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    addView(preview.root)
                    addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                        val w = preview.intrinsicWidth
                        val h = preview.intrinsicHeight
                        if (w > 0 && h > 0) {
                            val scale = minOf(width.toFloat() / w, height.toFloat() / h)
                            preview.root.pivotX = 0f
                            preview.root.pivotY = 0f
                            preview.root.scaleX = scale
                            preview.root.scaleY = scale
                            preview.root.translationX = (width - w * scale) / 2
                            preview.root.translationY = (height - h * scale) / 2
                        }
                    }
                    preview.onSizeMeasured = { w, h ->
                        preview.root.layoutParams = FrameLayout.LayoutParams(w, h)
                    }
                }
            }
        )
    }

    override fun onStop() {
        ThemeManager.syncToDeviceEncryptedStorage()
        super.onStop()
    }
}
