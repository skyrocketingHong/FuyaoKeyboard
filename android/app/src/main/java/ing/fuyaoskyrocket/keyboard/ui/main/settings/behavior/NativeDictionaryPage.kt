// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.lm.HistoryImports
import ing.fuyaoskyrocket.keyboard.lm.ImportedHistory
import ing.fuyaoskyrocket.keyboard.lm.ModelPolicy
import ing.fuyaoskyrocket.keyboard.lm.TextModels
import ing.fuyaoskyrocket.keyboard.nativeime.NativeLexicons
import ing.fuyaoskyrocket.keyboard.profiles.DictionaryImport
import ing.fuyaoskyrocket.keyboard.profiles.DictionaryImportGroup
import ing.fuyaoskyrocket.keyboard.rime.update.RimeUpdateService
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private enum class DictionaryLanguage(val method: String, val title: Int) {
    Mandarin("pinyin", R.string.native_dictionary_mandarin),
    Cantonese("jyutping", R.string.native_dictionary_cantonese),
    Japanese("romaji", R.string.native_dictionary_japanese),
    English("english", R.string.native_dictionary_english)
}

private enum class Source(val title: Int, val empty: Int) {
    Base(R.string.native_dictionary_base, R.string.native_dictionary_no_base),
    Imported(R.string.dictionary_source_imported, R.string.dictionary_import_empty),
    Dynamic(R.string.native_dictionary_dynamic, R.string.native_dictionary_no_dynamic)
}

// Keep the original snapshot alive and decode only visible rows. No word or query becomes a navigation key.
private class WordList(val size: Int, val row: @Composable (Int) -> Unit)

private suspend fun dictionaryWords(
    source: Source, method: String, query: String, history: ImportedHistory?
): WordList? = when (source) {
    Source.Base -> NativeLexicons.browse(method, query)?.let { words ->
        WordList(words.size) { index ->
            val word = words[index]
            WordRow(word.text, stringResource(R.string.native_dictionary_weight, word.reading, word.weight))
        }
    }
    Source.Imported -> history?.takeIf { it.size > 0 }?.browse(query)?.let { words ->
        WordList(words.size) { index ->
            val word = words[index]
            WordRow(word.word, stringResource(R.string.dictionary_import_frequency, word.count))
        }
    }
    Source.Dynamic -> TextModels.loadKnowledge()?.browse(query)?.let { words ->
        WordList(words.size) { index ->
            val word = words[index]
            WordRow(word.text, stringResource(R.string.native_dictionary_reading, word.reading, word.weight))
        }
    }
}

@Composable
private fun WordRow(word: String, detail: String) {
    SettingsGroup { FuyaoPreference(word, summary = detail) }
}

@Composable
internal fun KeyboardPage.NativeDictionaryPage() {
    val args = route<SettingsRoute.NativeDictionary>()
    val restoring by ModelPolicy.restoration.collectAsStateWithLifecycle()
    val locked = restoring || KeyboardApplication.getInstance().isDirectBootMode
    val snapshot by HistoryImports.snapshot.collectAsStateWithLifecycle()
    var language by rememberSaveable {
        mutableStateOf(DictionaryLanguage.entries.firstOrNull { it.method == args.method } ?: DictionaryLanguage.Mandarin)
    }
    var selected by rememberSaveable {
        mutableStateOf(if (args.imported) Source.Imported else null)
    }
    val mandarin = language == DictionaryLanguage.Mandarin
    val method = if (mandarin && args.method == "flypy") "flypy" else language.method
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(locked, mandarin, selected, retry) {
        if (!locked && mandarin && (selected == null || selected == Source.Imported)) {
            HistoryImports.inspect()
            if (selected == null) {
                val loaded = HistoryImports.snapshot.value
                selected = if (loaded.failed || (loaded.history?.size ?: 0) > 0) Source.Imported else Source.Base
            }
        }
    }
    WithHeader(R.string.native_dictionary_title) {
        if (locked) {
            SettingsScreen(privateContent = true) { PageNote(stringResource(R.string.dictionary_import_locked)) }
            return@WithHeader
        }
        val source = if (mandarin) selected else Source.Base
        val baseRevision by NativeLexicons.revision.collectAsStateWithLifecycle()
        val dynamic by TextModels.knowledgeStatus.collectAsStateWithLifecycle()
        val version = when (source) {
            Source.Base -> baseRevision
            Source.Imported -> snapshot
            Source.Dynamic -> dynamic
            null -> null
        }
        var query by remember(language, source) { mutableStateOf("") }
        var manage by rememberSaveable(language, source) { mutableStateOf(false) }
        val list = rememberLazyListState()
        var words by remember(method, source, query, version, retry) { mutableStateOf<WordList?>(null) }
        var message by remember(method, source, query, version, retry) { mutableIntStateOf(0) }
        LaunchedEffect(method, source, query, version, retry) {
            if (source == null) return@LaunchedEffect
            if (source == Source.Imported && snapshot.history == null) {
                if (snapshot.failed) message = R.string.dictionary_import_failed
                return@LaunchedEffect
            }
            if (query.isNotBlank()) delay(160)
            try {
                val result = dictionaryWords(source, method, query, snapshot.history)
                if (query.isNotBlank()) list.requestScrollToItem(if (source == Source.Imported && manage) 2 else 1)
                when {
                    result == null -> message = source.empty
                    result.size == 0 -> message = R.string.native_dictionary_no_match
                    else -> words = result
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message = R.string.native_dictionary_failure
            }
        }
        SettingsScaffold(scrollState = list, allowSampling = false) { padding ->
            FuyaoLazyPage(state = list, padding = padding, safe = false) {
                item {
                    SettingsGroup {
                        FuyaoChoicePreference(title = stringResource(R.string.native_dictionary_language),
                            items = DictionaryLanguage.entries.map { stringResource(it.title) },
                            selectedIndex = language.ordinal, onSelectedIndexChange = { language = DictionaryLanguage.entries[it] })
                        if (mandarin && source != null) {
                            FuyaoChoicePreference(title = stringResource(R.string.native_dictionary_source),
                                items = Source.entries.map { stringResource(it.title) },
                                selectedIndex = source.ordinal, onSelectedIndexChange = { selected = Source.entries[it] })
                        }
                        if (source == Source.Imported) {
                            val prefs = AppPrefs.getInstance().keyboard
                            rememberPreferenceRevision(prefs)
                            FuyaoSwitchPreference(stringResource(R.string.native_dictionary_use),
                                prefs.useImported.getValue(), prefs.useImported::setValue,
                                summary = stringResource(R.string.native_dictionary_use_hint))
                            FuyaoPreference(stringResource(R.string.dictionary_import_manage),
                                trailing = { DisclosureArrow(manage) }, onClick = { manage = !manage })
                        }
                    }
                }
                if (source == Source.Imported && manage) item { RimeHistoryImport() }
                if (source != null) item(key = "search") {
                    val spacing = AppUiTheme.spacing
                    val gutter = spacing.paneOuterInset.takeIf { it > 0.dp } ?: spacing.contentInset
                    val label = if (source == Source.Imported) R.string.dictionary_import_search
                        else R.string.native_dictionary_base_search
                    FuyaoFormField(query, { query = it.take(128) },
                        Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 8.dp),
                        label = stringResource(label),
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search))
                }
                val results = words
                when {
                    results != null -> {
                        item {
                            PageNote(stringResource(if (query.isBlank()) R.string.native_dictionary_base_count
                                else R.string.dictionary_import_matches, results.size))
                        }
                        items(results.size) { results.row(it) }
                    }
                    message == 0 -> item { PageProgress(stringResource(R.string.loading)) }
                    else -> item {
                        PageNote(stringResource(message))
                        when (message) {
                            R.string.native_dictionary_no_base -> {
                                val update by RimeUpdateService.manager.state.collectAsStateWithLifecycle()
                                DictionaryImportGroup(viewModel<DictionaryImport>(), enabled = !update.isInProgress)
                            }
                            R.string.dictionary_import_failed, R.string.native_dictionary_failure -> SettingsGroup {
                                SettingsAction(R.string.rime_retry) { retry++ }
                            }
                        }
                    }
                }
            }
        }
    }
}
