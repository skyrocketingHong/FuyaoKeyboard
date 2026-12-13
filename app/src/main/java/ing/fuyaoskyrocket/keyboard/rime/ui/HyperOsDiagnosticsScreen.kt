/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.ui

import android.content.ClipData
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge.MaterialLevel
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.InfoRow
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.ProgressRow
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.settingsScroll
import ing.fuyaoskyrocket.keyboard.utils.clipboardManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.glass.GlassIconButton

/** What the bridge reports about HyperOS: the material level and every diagnostic line. */
private sealed interface DiagnosticsState {
    data object Loading : DiagnosticsState
    data class Ready(val appliedLabel: String, val items: List<Pair<String, String>>) : DiagnosticsState
    data class Failed(val message: String) : DiagnosticsState
}

@StringRes
private fun materialLevelLabel(level: MaterialLevel): Int = when (level) {
    MaterialLevel.AndroidGlass -> R.string.hyperos_diag_miuix_combined
    MaterialLevel.GlassOnly -> R.string.hyperos_diag_miuix_local
    MaterialLevel.None -> R.string.rime_material_none
}

/**
 * The HyperOS capabilities that [HyperOsImeBridge] detects, with a refresh button and one that
 * copies every line.
 */
@Composable
fun HyperOsDiagnosticsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var refresh by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<DiagnosticsState>(DiagnosticsState.Loading) }

    // reading the system takes reflection, so it runs away from the main thread; a refresh
    // keeps the previous result on screen until the new one has been read
    LaunchedEffect(refresh) {
        state = withContext(Dispatchers.Default) {
            try {
                val applied = HyperOsImeBridge.lastAppliedMaterial
                val items = HyperOsImeBridge.diagnostics(context).map {
                    context.getString(it.labelRes) to it.value
                }
                val reason = applied?.fallbackReason?.let {
                    listOf(context.getString(R.string.hyperos_diag_material_reason) to context.getString(it))
                }.orEmpty()
                DiagnosticsState.Ready(
                    appliedLabel = context.getString(
                        applied?.let { materialLevelLabel(it.level) } ?: R.string.hyperos_diag_material_unused
                    ),
                    items = reason + items,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e)
                DiagnosticsState.Failed(failureReason(e))
            }
        }
    }

    fun copyAll(ready: DiagnosticsState.Ready) {
        val lines = listOf(
            context.getString(R.string.hyperos_diag_material_applied) + ": " + ready.appliedLabel
        ) + ready.items.map { (label, value) -> "$label: $value" }
        context.clipboardManager.setPrimaryClip(
            ClipData.newPlainText(context.getString(R.string.rime_copy_all), lines.joinToString("\n"))
        )
        scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.rime_copied)) }
    }

    val ready = state as? DiagnosticsState.Ready
    val scroll = rememberScrollState()
    FuyaoScreen(scrollState = scroll, snackbarHostState = snackbarHostState, actions = {
        GlassIconButton(onClick = { refresh++ }) {
            Icon(Icons.Default.Refresh, stringResource(R.string.rime_refresh))
        }
        if (ready != null) GlassIconButton(onClick = { copyAll(ready) }) {
            Icon(painterResource(R.drawable.gb_key_copy), stringResource(R.string.rime_copy_all))
        }
    }) { insets ->
        Column(Modifier.fillMaxSize().settingsScroll()
            .verticalScroll(scroll, overscrollEffect = null).padding(insets)) {
            when (val current = state) {
                DiagnosticsState.Loading -> ProgressRow(stringResource(R.string.rime_loading))
                is DiagnosticsState.Failed -> NoteText(stringResource(R.string.rime_diagnostics_failed, current.message))
                is DiagnosticsState.Ready -> {
                    SettingsGroup {
                        BasicComponent(title = current.appliedLabel,
                            summary = stringResource(R.string.hyperos_diag_material_applied))
                    }
                    val systemLabels = setOf(R.string.hyperos_diag_hyperos_version, R.string.hyperos_diag_android_version,
                        R.string.hyperos_diag_package_name).map { context.getString(it) }
                    val groups = current.items.partition { it.first in systemLabels }
                    listOf(R.string.diagnostics_system to groups.first, R.string.diagnostics_panel to groups.second)
                        .forEach { (title, items) ->
                            SectionHeader(stringResource(title))
                            SettingsGroup {
                                items.forEach { (label, value) -> InfoRow(label, value, monospace = true, selectable = true) }
                            }
                        }
                }
            }
        }
    }
}
