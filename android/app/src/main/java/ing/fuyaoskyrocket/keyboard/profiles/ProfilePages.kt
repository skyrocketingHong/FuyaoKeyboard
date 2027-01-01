// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.profiles

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.nativeime.NativeLexicons
import ing.fuyaoskyrocket.keyboard.rime.update.RimeUpdateService
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.ui.component.*
import java.util.Locale

@Composable
internal fun profileSnapshot(): List<KeyboardProfile> {
    val revision by Profiles.revision.collectAsStateWithLifecycle()
    return remember(revision) { Profiles.all() }
}

@Composable
private fun languageName(tag: String): String {
    val locale = LocalContext.current.resources.configuration.locales[0]
    return if (tag == "und") stringResource(R.string.profiles_other)
    else Locale.forLanguageTag(tag).getDisplayName(locale)
}

@Composable
private fun KeyboardProfile.engineLabel() =
    stringResource(if (native) R.string.profiles_native else R.string.rime_title)

@Composable
private fun KeyboardProfile.status(): String? = when {
    !Profiles.available(this) -> stringResource(if (native) R.string.profiles_native_missing else R.string.profiles_rime_missing)
    !enabled -> stringResource(R.string.disabled)
    else -> null
}

@Composable
internal fun KeyboardPage.ProfilesPage() {
    val profiles = profileSnapshot()
    val usable = profiles.filter { it.enabled && Profiles.available(it) }
    val default = Profiles.default()
    val active = Profiles.current()
    val rememberApps = Profiles.rememberApps
    val cycleEnglish = Profiles.cycleEnglish
    val importer = viewModel<DictionaryImport>(activity)
    val update by RimeUpdateService.manager.state.collectAsStateWithLifecycle()
    WithHeader(R.string.profiles_title) {
        val scroll = rememberScrollState()
        SettingsScaffold(scrollState = scroll) { insets ->
            FuyaoPage(state = scroll, padding = insets) {
                if (profiles.isEmpty()) PageNote(stringResource(R.string.profiles_no_items))
                else {
                    SettingsGroup {
                        if (default != null) FuyaoChoicePreference(
                            title = stringResource(R.string.profiles_default), selected = default.id,
                            options = usable.map { AppPreferenceOption(it.id, it.name, it.engineLabel()) },
                            onSelected = { id, _ -> Profiles.setDefault(id) }
                        )
                        FuyaoSwitchPreference(stringResource(R.string.profiles_last_selection),
                            checked = Profiles.rememberLast, onChange = { Profiles.rememberLast = it })
                        FuyaoSwitchPreference(stringResource(R.string.profiles_cycle_english),
                            checked = cycleEnglish,
                            onChange = { Profiles.cycleEnglish = it },
                            summary = stringResource(R.string.profiles_cycle_note))
                        FuyaoSwitchPreference(stringResource(R.string.profiles_remember),
                            checked = rememberApps,
                            onChange = { Profiles.rememberApps = it },
                            summary = stringResource(R.string.profiles_remember_note))
                    }
                    FuyaoSettingsGroup(stringResource(R.string.profiles_order)) {
                        ReorderRows(profiles, scroll, true, { it.name }, { item, by -> Profiles.move(item.id, by) }) { item ->
                            val status = listOfNotNull(item.status(),
                                stringResource(R.string.profiles_default_note).takeIf { item.id == default?.id },
                                stringResource(R.string.profiles_current).takeIf { item.id == active?.id })
                            val summary = listOf(item.engineLabel(), languageName(item.language)).joinToString(" / ") +
                                if (status.isEmpty()) "" else "\n" + status.joinToString(" / ")
                            Box(Modifier.weight(1f)) {
                                FuyaoNavigationPreference(title = item.name, summary = summary,
                                    onOpen = { navigate(SettingsRoute.Profile(item.id)) })
                            }
                        }
                    }
                }
                DictionaryImportGroup(importer, enabled = !update.isInProgress)
                FuyaoSettingsGroup(stringResource(R.string.rime_title)) {
                    SettingsDestination(R.string.rime_updates, enabled = !importer.busy) { navigate(SettingsRoute.RimeUpdate) }
                    SettingsDestination(R.string.profiles_open_schema, enabled = !importer.busy) { navigate(SettingsRoute.Rime) }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
internal fun KeyboardPage.ProfilePage() {
    val id = route<SettingsRoute.Profile>().id
    val item = profileSnapshot().firstOrNull { it.id == id }
    if (item == null) {
        WithHeader(R.string.profiles_title) { SettingsScreen { PageNote(stringResource(R.string.profiles_no_items)) } }
        return
    }
    val context = LocalContext.current
    var editName by rememberSaveable { mutableIntStateOf(0) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    fun change(edit: (KeyboardProfile) -> KeyboardProfile) {
        if (!Profiles.update(id, edit)) context.toast(R.string.profiles_last)
    }
    val available = Profiles.available(item)
    val active = Profiles.current()?.id == id
    val default = Profiles.default()?.id == id
    WithHeader(item.name) {
        SettingsScreen {
            SettingsGroup {
                InfoRow(stringResource(R.string.profiles_engine), item.engineLabel())
                FuyaoSwitchPreference(stringResource(R.string.profiles_enabled), item.enabled,
                    { on -> change { it.copy(enabled = on) } }, enabled = available || item.enabled)
                if (!available) item.status()?.let { NoteText(it) }
                if (available && item.enabled && (!active || !default)) SettingsActionRow {
                    if (!active) FuyaoTonalButton(
                        stringResource(R.string.profiles_activation), { Profiles.activate(id) }, Modifier.weight(1f))
                    if (!default) FuyaoTonalButton(
                        stringResource(R.string.profiles_set_default), { Profiles.setDefault(id) }, Modifier.weight(1f))
                }
                SettingsActionRow {
                    FuyaoTonalButton(stringResource(R.string.profiles_rename),
                        { editName = R.string.profiles_rename }, Modifier.weight(1f))
                    FuyaoTonalButton(stringResource(R.string.profiles_copy),
                        { editName = R.string.profiles_copy }, Modifier.weight(1f))
                }
            }
            if (item.native) NativeDetails(item, ::change)
            else RimeDetails(item, ::change)
            ProfileModel(item, ::change)
            if (item.isCopy) SettingsGroup {
                SettingsAction(R.string.profiles_remove, destructive = true) { deleting = true }
            }
        }
    }
    if (editName != 0) {
        val copy = editName == R.string.profiles_copy
        val field = rememberTextFieldState(if (copy) stringResource(R.string.profiles_copy_name, item.name) else item.name)
        val name = field.text.trim().toString()
        FuyaoDialog(show = true, onDismissRequest = { editName = 0 }, title = stringResource(editName)) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FuyaoTextField(state = field, label = stringResource(R.string.profiles_name),
                    modifier = Modifier.fillMaxWidth(), lineLimits = TextFieldLineLimits.SingleLine)
                DialogButtons(stringResource(if (copy) R.string.profiles_copy else R.string.save),
                    name.length in 1..80 && name.none(Char::isISOControl), { editName = 0 }) {
                    editName = 0
                    if (copy) Profiles.duplicate(id, name)?.let { navigate(SettingsRoute.Profile(it)) }
                    else change { it.copy(name = name) }
                }
            }
        }
    }
    FuyaoConfirmDialog(deleting, stringResource(R.string.profiles_remove), stringResource(R.string.profiles_remove_note),
        stringResource(R.string.delete), stringResource(android.R.string.cancel), {
            deleting = false
            if (Profiles.remove(id)) pop() else context.toast(R.string.profiles_last)
        }, { deleting = false })
}

private typealias Change = ((KeyboardProfile) -> KeyboardProfile) -> Unit

@Composable
private fun KeyboardPage.NativeDetails(item: KeyboardProfile, change: Change) {
    FuyaoSettingsGroup(stringResource(R.string.input_profiles)) {
        val methods = nativeMethods.filter { NativeLexicons.available(it) || it == item.method }
        val context = LocalContext.current
        val nativeNames = methods.associateWith { context.getString(methodLabel(it)) }
        FuyaoChoicePreference(title = stringResource(R.string.profiles_method), selected = item.method,
            options = methods.map { AppPreferenceOption(it, stringResource(methodLabel(it))) },
            onSelected = { method, _ ->
                val language = nativeLanguage(method)
                val contextName = nativeNames.getValue(method)
                change {
                    val initial = it.name == nativeNames[it.method]
                    val output = if (language == "zh-Hans" && it.language == "zh-Hant") "zh-Hant" else language
                    it.copy(method = method, language = output, name = if (initial) contextName else it.name)
                }
            })
        if (nativeLanguage(item.method) == "zh-Hans") {
            FuyaoChoicePreference(title = stringResource(R.string.profiles_output), selected = item.language,
                options = listOf("zh-Hans", "zh-Hant").map { AppPreferenceOption(it, languageName(it)) },
                onSelected = { language, _ -> change { it.copy(language = language) } })
        } else InfoRow(stringResource(R.string.profiles_language), languageName(item.language))
        InfoRow(stringResource(R.string.profiles_layout),
            stringResource(if (item.method == "t9") R.string.profile_number else R.string.profile_qwerty))
        if (item.method == "jyutping") NoteText(stringResource(R.string.profiles_tone))
        if (item.method != "english") {
            val punctuation = if (item.method == "romaji") R.string.profiles_ja_punctuation
                else R.string.profiles_zh_punctuation
            FuyaoSwitchPreference(stringResource(punctuation), item.localizedPunctuation,
                { on -> change { it.copy(localizedPunctuation = on) } })
        }
    }
    val abbreviations = item.method == "pinyin" || item.method == "jyutping"
    if (abbreviations || item.language == "zh-Hans") FuyaoSettingsGroup(stringResource(R.string.profiles_phonetic)) {
        if (abbreviations) {
            FuyaoSwitchPreference(stringResource(R.string.profiles_abbreviate), item.abbreviate,
                { on -> change { it.copy(abbreviate = on) } })
        }
        if (item.method == "pinyin") {
            FuyaoSwitchPreference(stringResource(R.string.profiles_mixed), item.mixed,
                { on -> change { it.copy(mixed = on) } })
            SettingsDestination(R.string.profiles_fuzzy, stringResource(R.string.profiles_fuzzy_count, item.fuzzy.size)) {
                navigate(SettingsRoute.Fuzzy(item.id))
            }
            FuyaoSwitchPreference(stringResource(R.string.lm_correction), item.correct,
                { on -> change { it.copy(correct = on) } })
        }
        if (item.language == "zh-Hans") FuyaoSwitchPreference(stringResource(R.string.convert_automatic), item.conversions,
            { on -> change { it.copy(conversions = on) } })
    }
}

@Composable
private fun KeyboardPage.RimeDetails(item: KeyboardProfile, change: Change) {
    FuyaoSettingsGroup(stringResource(R.string.input_profiles)) {
        InfoRow(stringResource(R.string.rime_schema_id), item.schemaId, monospace = true, selectable = true)
        val tags = listOf("zh-Hans", "zh-Hant", "yue", "ja", "en", "und")
        FuyaoChoicePreference(title = stringResource(R.string.profiles_language), selected = item.language,
            options = tags.map { AppPreferenceOption(it, languageName(it)) },
            onSelected = { tag, _ -> change { it.copy(language = tag, model = it.model && tag == "zh-Hans") } })
        FuyaoChoicePreference(title = stringResource(R.string.profiles_layout), selected = item.method,
            options = listOf(AppPreferenceOption("rime", stringResource(R.string.profile_qwerty)),
                AppPreferenceOption("t9", stringResource(R.string.profile_number))),
            onSelected = { method, _ -> change { it.copy(method = method) } })
        SettingsDestination(R.string.profiles_open_schema) {
            navigate(if (Profiles.available(item)) SettingsRoute.RimeSchema(item.schemaId) else SettingsRoute.Rime)
        }
    }
}

@Composable
private fun ProfileModel(item: KeyboardProfile, change: Change) {
    val supported = item.language == "zh-Hans"
    FuyaoSettingsGroup(stringResource(R.string.lm_mode)) {
        NoteText(stringResource(if (item.native) R.string.profiles_native_model else R.string.profiles_rime_model))
        if (!supported) return@FuyaoSettingsGroup
        if (item.native) {
            FuyaoSwitchPreference(stringResource(R.string.profiles_model), item.model,
                { on -> change { it.copy(model = on) } })
        }
        val effective = !item.native || item.model
        FuyaoSwitchPreference(stringResource(R.string.profiles_rank), item.rank && item.model,
            { on -> change { it.ranking(on) } }, enabled = effective)
        FuyaoSwitchPreference(stringResource(R.string.profiles_predict), item.predict && item.model,
            { on -> change { it.prediction(on) } }, enabled = effective)
        if (item.model) ProfileModelSelector(item.modelId) { key ->
            change { it.copy(modelId = key) }
        }
        if (item.native) FuyaoSwitchPreference(stringResource(R.string.profiles_learn), item.learn,
            { on -> change { it.copy(learn = on) } },
            summary = stringResource(R.string.profiles_learn_note))
    }
}

@Composable
internal fun KeyboardPage.FuzzyPage() {
    val id = route<SettingsRoute.Fuzzy>().id
    val item = profileSnapshot().firstOrNull { it.id == id }
    WithHeader(R.string.profiles_fuzzy) {
        SettingsScreen {
            if (item == null || !item.native || item.method != "pinyin") return@SettingsScreen
            SettingsGroup {
                FuyaoChoicePreference(title = stringResource(R.string.profiles_fuzzy_priority),
                    selected = item.fuzzyPriority,
                    options = listOf(
                        AppPreferenceOption("exact", stringResource(R.string.profiles_priority_exact)),
                        AppPreferenceOption("smart", stringResource(R.string.profiles_priority_smart)),
                        AppPreferenceOption("fuzzy", stringResource(R.string.profiles_priority_fuzzy))
                    ),
                    onSelected = { priority, _ -> Profiles.update(id) { it.copy(fuzzyPriority = priority) } })
                NoteText(stringResource(R.string.profiles_fuzzy_note))
            }
            FuzzyGroup(R.string.profiles_fuzzy_initials, item, listOf("z" to "zh", "c" to "ch", "s" to "sh",
                "n" to "l", "f" to "h", "r" to "l"))
            FuzzyGroup(R.string.profiles_fuzzy_finals, item, listOf("an" to "ang", "en" to "eng",
                "in" to "ing", "on" to "ong"))
        }
    }
}

@Composable
private fun FuzzyGroup(title: Int, profile: KeyboardProfile, pairs: List<Pair<String, String>>) {
    FuyaoSettingsGroup(stringResource(title)) {
        for ((left, right) in pairs) {
            val forward = "$left>$right"
            val reverse = "$right>$left"
            val selected = (if (forward in profile.fuzzy) 1 else 0) + (if (reverse in profile.fuzzy) 2 else 0)
            FuyaoChoicePreference(title = "$left / $right", selectedIndex = selected,
                items = listOf(stringResource(R.string.disabled), stringResource(R.string.profiles_forward, left, right),
                    stringResource(R.string.profiles_forward, right, left), stringResource(R.string.profiles_both)),
                onSelectedIndexChange = { direction ->
                    Profiles.update(profile.id) { current ->
                        val fuzzy = current.fuzzy.toMutableSet()
                        if (direction and 1 != 0) fuzzy.add(forward) else fuzzy.remove(forward)
                        if (direction and 2 != 0) fuzzy.add(reverse) else fuzzy.remove(reverse)
                        current.copy(fuzzy = fuzzy)
                    }
                })
        }
    }
}
