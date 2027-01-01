// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.profiles

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDestination
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.nativeime.NativeLexicons
import ing.fuyaoskyrocket.keyboard.rime.update.RimeUpdateService
import ing.fuyaoskyrocket.keyboard.ui.compose.PageNote
import ing.fuyaoskyrocket.keyboard.ui.compose.ReorderRows
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScaffold
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScreen
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.ui.component.*

@Composable
internal fun profileState(active: Boolean, default: Boolean): String {
    val current = stringResource(R.string.profiles_current)
    val preferred = stringResource(R.string.profiles_default_note)
    return listOfNotNull(current.takeIf { active }, preferred.takeIf { default }).joinToString(" / ")
}

@Composable
internal fun profileSummary(): String {
    profileSnapshot()
    val current = Profiles.current() ?: return stringResource(R.string.profiles_no_items)
    return stringResource(R.string.profiles_summary, current.name, current.engineLabel(), Profiles.enabled().size)
}

@Composable
private fun KeyboardProfile.description(): String {
    val label = when {
        native -> methodLabel(method)
        schemaId == "fuyao_rime" -> R.string.profiles_pinyin
        schemaId == "fuyao_jyutping" -> R.string.profiles_jyutping
        schemaId == "double_pinyin_flypy" -> R.string.profiles_flypy
        schemaId == "t9" -> R.string.profiles_t9
        method == "t9" -> R.string.profile_number
        else -> R.string.profile_qwerty
    }
    val details = listOf(stringResource(label), languageName(language)).filterNot { it == name }
    return (listOf(engineLabel()) + details).distinct().joinToString(" / ")
}

/** This is the same ordered set the keyboard cycles through, independent of deployment order. */
@Composable
internal fun KeyboardPage.ProfilesPage() {
    val all = profileSnapshot()
    val visible = Profiles.enabled()
    val current = Profiles.current()?.id
    val default = Profiles.default()?.id
    val importer = viewModel<DictionaryImport>(activity)
    val update by RimeUpdateService.manager.state.collectAsStateWithLifecycle()
    val ready = !update.isInProgress && !importer.busy
    WithHeader(R.string.profiles_title) {
        val scroll = rememberScrollState()
        SettingsScaffold(scrollState = scroll) { insets ->
            FuyaoPage(state = scroll, padding = insets) {
                if (visible.isEmpty()) PageNote(stringResource(R.string.profiles_no_items))
                else FuyaoSettingsGroup(stringResource(R.string.profiles_order)) {
                    ReorderRows(visible, scroll, ready && visible.size > 1, { it.name },
                        { item, by -> Profiles.move(item.id, by) }) { item ->
                        val state = profileState(current == item.id, default == item.id)
                        val summary = listOf(item.description(), state).filter(String::isNotEmpty).joinToString("\n")
                        Box(Modifier.weight(1f)) {
                            FuyaoNavigationPreference(title = item.name, summary = summary,
                                onOpen = { navigate(SettingsRoute.Profile(item.id)) })
                        }
                    }
                }
                SettingsGroup {
                    FuyaoNavigationPreference(title = stringResource(R.string.profiles_add),
                        summary = if (visible.size < all.size) stringResource(R.string.profiles_add_saved)
                            else stringResource(R.string.profiles_add_sources),
                        materialIcon = ImageVector.vectorResource(R.drawable.ic_ms_add),
                        onOpen = { navigate(SettingsRoute.AddProfile) })
                    FuyaoNavigationPreference(title = stringResource(R.string.profiles_switching),
                        summary = stringResource(R.string.profiles_switching_summary),
                        materialIcon = ImageVector.vectorResource(R.drawable.ic_ms_tune),
                        onOpen = { navigate(SettingsRoute.Switching) })
                    FuyaoNavigationPreference(title = stringResource(R.string.rime_resources_title),
                        summary = stringResource(R.string.profiles_rime_resources_note),
                        materialIcon = ImageVector.vectorResource(R.drawable.ic_status_rime),
                        onOpen = { navigate(SettingsRoute.Rime) })
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
internal fun KeyboardPage.SwitchingPage() {
    profileSnapshot()
    val default = Profiles.default()
    val enabled = Profiles.enabled()
    val rememberLast = Profiles.rememberLast
    val rememberApps = Profiles.rememberApps
    val cycleEnglish = Profiles.cycleEnglish
    WithHeader(R.string.profiles_switching) {
        SettingsScreen {
            SettingsGroup {
                if (default != null) FuyaoChoicePreference(
                    title = stringResource(R.string.profiles_default), selected = default.id,
                    options = enabled.map { AppPreferenceOption(it.id, it.name, it.description()) },
                    onSelected = { id, _ -> Profiles.setDefault(id) }
                )
                FuyaoSwitchPreference(stringResource(R.string.profiles_last_selection),
                    checked = rememberLast, onChange = { Profiles.rememberLast = it },
                    summary = stringResource(R.string.profile_remember_last_hint))
                FuyaoSwitchPreference(stringResource(R.string.profiles_remember),
                    checked = rememberApps, onChange = { Profiles.rememberApps = it },
                    summary = stringResource(R.string.profiles_remember_note))
                FuyaoSwitchPreference(stringResource(R.string.profiles_cycle_english),
                    checked = cycleEnglish, onChange = { Profiles.cycleEnglish = it },
                    summary = stringResource(R.string.profiles_cycle_note))
            }
        }
    }
}

@Composable
internal fun KeyboardPage.AddProfilePage() {
    val all = profileSnapshot()
    val context = LocalContext.current
    val importer = viewModel<DictionaryImport>(activity)
    val update by RimeUpdateService.manager.state.collectAsStateWithLifecycle()
    val available = all.filter { Profiles.available(it) }
    val inactive = available.filterNot { it.enabled }
    val missing = all.filterNot { Profiles.available(it) }
    val methods = nativeMethods.filter { method ->
        NativeLexicons.available(method) && available.none { it.native && it.method == method && !it.isCopy }
    }
    val idle = !importer.busy && !update.isInProgress
    fun add(item: KeyboardProfile) {
        if (!idle) {
            context.toast(R.string.profile_add_busy)
            return
        }
        if (Profiles.update(item.id) { it.copy(enabled = true) }) openCreatedProfile(item.id)
        else context.toast(R.string.profile_add_failed)
    }
    WithHeader(R.string.profiles_add) {
        SettingsScreen {
            val native = inactive.filter { it.native }
            if (native.isNotEmpty() || methods.isNotEmpty()) {
                FuyaoSettingsGroup(stringResource(R.string.profiles_add_native)) {
                    for (item in native) FuyaoNavigationPreference(title = item.name,
                        summary = item.description(), onOpen = { add(item) })
                    for (method in methods) SettingsDestination(methodLabel(method), enabled = idle) {
                        Profiles.addNative(method)?.let(::openCreatedProfile) ?: context.toast(R.string.profile_add_failed)
                    }
                }
            }
            val rime = inactive.filterNot { it.native }
            if (rime.isNotEmpty()) FuyaoSettingsGroup(stringResource(R.string.profiles_add_rime)) {
                for (item in rime) FuyaoNavigationPreference(title = item.name,
                    summary = item.description(), onOpen = { add(item) })
            }
            if (missing.isNotEmpty()) FuyaoSettingsGroup(stringResource(R.string.profiles_missing)) {
                for (item in missing) FuyaoNavigationPreference(title = item.name,
                    summary = stringResource(if (item.native) R.string.profiles_native_missing else R.string.profiles_rime_missing),
                    onOpen = { openCreatedProfile(item.id) })
            }
            DictionaryImportGroup(importer, enabled = !update.isInProgress)
            FuyaoSettingsGroup(stringResource(R.string.rime_title)) {
                SettingsDestination(R.string.profiles_install_rime, enabled = !importer.busy) {
                    navigate(SettingsRoute.RimeUpdate)
                }
                SettingsDestination(R.string.rime_resources_title,
                    stringResource(R.string.profiles_rime_resources_note), enabled = !importer.busy) {
                    navigate(SettingsRoute.Rime)
                }
            }
        }
    }
}
