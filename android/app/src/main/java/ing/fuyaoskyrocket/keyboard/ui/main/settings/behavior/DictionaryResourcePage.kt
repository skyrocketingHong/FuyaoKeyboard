// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.lm.LocalLearning
import ing.fuyaoskyrocket.keyboard.lm.ModelPolicy
import ing.fuyaoskyrocket.keyboard.lm.PersonalWords
import ing.fuyaoskyrocket.keyboard.nativeime.*
import ing.fuyaoskyrocket.keyboard.profiles.DictionaryFeedback
import ing.fuyaoskyrocket.keyboard.profiles.DictionaryImport
import ing.fuyaoskyrocket.keyboard.profiles.DictionarySourcePicker
import ing.fuyaoskyrocket.keyboard.profiles.DictionaryNameField
import ing.fuyaoskyrocket.keyboard.profiles.kindNames
import ing.fuyaoskyrocket.keyboard.rime.update.RimeUpdateService
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
private fun dictionaries(): List<Lexicon>? {
    val revision by NativeLexicons.revision.collectAsStateWithLifecycle()
    val books by produceState<List<Lexicon>?>(null, revision) {
        value = withContext(Dispatchers.IO) { NativeLexicons.library.list() }
    }
    return books
}

@Composable
internal fun DictionaryCatalog(
    language: DictionaryLanguage, list: LazyListState, padding: PaddingValues,
    languagePicker: @Composable () -> Unit, tools: DictionaryTools, migrationFailed: Boolean,
    showWords: () -> Unit, openScheme: () -> Unit, open: (Lexicon) -> Unit
) {
    val revision by LocalLearning.revision.collectAsStateWithLifecycle()
    var count by remember(language) { mutableStateOf<Int?>(null) }
    LaunchedEffect(language, revision) {
        count = try {
            PersonalWords.count(language.method)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            -1
        }
    }
    val books = dictionaries()?.filter { it.method == language.method }
    val importer = viewModel<DictionaryImport>()
    val update by RimeUpdateService.manager.state.collectAsStateWithLifecycle()
    var automatic by remember { mutableStateOf(DictionaryUpdates.automatic) }
    FuyaoLazyPage(state = list, padding = padding) {
        item { languagePicker() }
        if (migrationFailed && language == DictionaryLanguage.Mandarin) item { MigrationRetry(tools) }
        item {
            SettingsGroup {
                val amount = count
                FuyaoPreference(stringResource(R.string.dictionary_my_terms),
                    summary = when (amount) {
                        null -> stringResource(R.string.loading)
                        -1 -> stringResource(R.string.native_dictionary_failure)
                        else -> stringResource(R.string.lm_term_count, amount)
                    }, onClick = showWords)
                FuyaoSwitchPreference(stringResource(R.string.lexicon_auto), automatic, { on ->
                    importer.run {
                        DictionaryUpdates.schedule(on)
                        automatic = on
                    }
                }, enabled = !importer.busy)
            }
        }
        item {
            DictionarySourcePicker(importer, !update.isInProgress, language) {
                SettingsGroup {
                    SettingsDestination(R.string.profiles_install_rime, enabled = !importer.busy && !update.isInProgress,
                        onClick = openScheme)
                }
            }
        }
        if (books == null) item { PageProgress(stringResource(R.string.loading)) }
        else items(books.size, key = { books[it].id }) { i ->
            val book = books[i]
            SettingsGroup {
                val kind = stringResource(kindNames[dictionaryKinds.indexOf(book.category)])
                val status = stringResource(if (book.enabled) R.string.enabled else R.string.disabled)
                FuyaoNavigationPreference(book.displayName, { open(book) },
                    "$kind  $status\n" + stringResource(R.string.native_dictionary_base_count, book.active.count))
            }
        }
    }
}

@Composable
internal fun KeyboardPage.DictionaryResourcePage() = DictionaryInput {
    val args = route<SettingsRoute.DictionaryResource>()
    val language = DictionaryLanguage.forMethod(args.method)
    val tools = viewModel<DictionaryTools>(entry)
    val restoring by ModelPolicy.restoration.collectAsStateWithLifecycle()
    val locked = restoring || KeyboardApplication.getInstance().isDirectBootMode
    val books = if (locked) null else dictionaries()
    val resource = books?.find { it.id == args.id && args.method in it.methods }
    WithHeader(resource?.displayName ?: stringResource(R.string.native_dictionary_title)) {
        if (locked) {
            LaunchedEffect(Unit) { tools.forgetPrivateState() }
            SettingsScreen(privateContent = true) { PageNote(stringResource(R.string.dictionary_import_locked)) }
        } else if (books == null) {
            SettingsScreen { PageProgress(stringResource(R.string.loading)) }
        } else if (language == null || resource == null) {
            LaunchedEffect(Unit) { pop() }
        } else {
            val query = tools.query(language, resource.id)
            val list = remember { LazyListState() }
            FuyaoBackHandler(query.text.isNotEmpty()) { query.text = "" }
            SettingsScaffold(scrollState = list, allowSampling = false) { padding ->
                ResourceWords(resource, args.method, query, list, padding, viewModel<DictionaryImport>(entry))
            }
        }
    }
}

@Composable
private fun ResourceWords(
    resource: Lexicon, method: String, query: WordQuery,
    list: LazyListState, padding: PaddingValues, importer: DictionaryImport
) {
    var retry by remember { mutableIntStateOf(0) }
    val text = query.text
    val version = resource.active.sha256
    var words by remember(text, version, retry) { mutableStateOf<NativeWordList?>(null) }
    var failed by remember(text, version, retry) { mutableStateOf(false) }
    LaunchedEffect(text, version, retry) {
        if (text.isNotBlank()) delay(160)
        try {
            words = checkNotNull(NativeLexicons.browse(resource.id, method, text))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        }
    }
    RememberWordPosition(query, list, words != null || failed)
    FuyaoLazyPage(state = list, padding = padding) {
        item { DictionaryActions(resource, importer) }
        item { WordSearch(query, R.string.native_dictionary_base_search) }
        val results = words
        when {
            failed -> item {
                PageNote(stringResource(R.string.native_dictionary_failure))
                SettingsGroup { SettingsAction(R.string.rime_retry) { retry++ } }
            }
            results == null -> item { PageProgress(stringResource(R.string.loading)) }
            results.isEmpty() -> item { PageNote(stringResource(R.string.native_dictionary_no_match)) }
            else -> {
                item { PageNote(stringResource(if (text.isBlank()) R.string.native_dictionary_base_count
                    else R.string.dictionary_import_matches, results.size)) }
                items(results.size) {
                    val word = results[it]
                    SettingsGroup {
                        FuyaoPreference(word.text, summary = stringResource(R.string.native_dictionary_weight, word.reading, word.weight))
                    }
                }
            }
        }
    }
}

@Composable
private fun DictionaryActions(book: Lexicon, importer: DictionaryImport) {
    var deleting by rememberSaveable { mutableStateOf(false) }
    val idle = !importer.busy
    fun change(next: Lexicon?) = importer.run { NativeLexicons.change(book, next) }
    SettingsGroup {
        SettingsAction(R.string.profiles_rename, idle) { importer.renameDraft = book.customName }
        FuyaoSwitchPreference(stringResource(R.string.enabled), book.enabled,
            { change(book.copy(enabled = it)) }, enabled = idle)
        FuyaoChoicePreference(stringResource(R.string.lexicon_priority),
            listOf(R.string.lexicon_low, R.string.lexicon_standard, R.string.lexicon_high).map { stringResource(it) },
            book.priority, { change(book.copy(priority = it)) }, enabled = idle)
        InfoRow(stringResource(R.string.word_dictionary_format), "Rime (.dict.yaml)", monospace = true)
        DictionaryUpdates.host(book)?.let { InfoRow("HTTPS", it, monospace = true) }
        InfoRow("SHA-256", book.active.sourceHash, monospace = true, selectable = true)
        if (DictionaryUpdates.subscribed(book)) {
            if (DictionaryUpdates.fixedVersion(book)) {
                NoteText(stringResource(R.string.lexicon_fixed))
            } else {
                FuyaoSwitchPreference(stringResource(R.string.lexicon_auto_item), book.autoUpdate,
                    { change(book.copy(autoUpdate = it)) }, enabled = idle)
                if (book.autoUpdate && !DictionaryUpdates.automatic) NoteText(stringResource(R.string.lexicon_auto_off))
            }
            if (book.paused) NoteText(stringResource(R.string.lexicon_paused))
            SettingsAction(R.string.lexicon_update, idle) {
                importer.run(R.string.lexicon_checked) { DictionaryUpdates.refresh(book, progress = it) }
            }
        }
        book.previous?.let { previous ->
            SettingsAction(R.string.lexicon_rollback, idle) {
                change(book.copy(active = previous, previous = book.active, paused = DictionaryUpdates.subscribed(book) && !book.paused))
            }
        }
        SettingsAction(R.string.delete, idle, destructive = true) { deleting = true }
        DictionaryFeedback(importer)
    }
    val draft = importer.renameDraft
    val close = { importer.renameDraft = null }
    FuyaoDialog(show = draft != null, title = stringResource(R.string.profiles_rename), onDismissRequest = close) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())) {
            DictionaryNameField(draft.orEmpty()) { importer.renameDraft = it }
            DialogButtons(stringResource(R.string.save), idle && draft != null && validDictionaryName(draft), close) {
                change(book.copy(customName = draft.orEmpty().trim()))
                close()
            }
        }
    }
    FuyaoConfirmDialog(deleting, stringResource(R.string.delete), stringResource(R.string.lexicon_remove, book.displayName),
        stringResource(R.string.delete), stringResource(android.R.string.cancel),
        { deleting = false; change(null) }, { deleting = false })
}
