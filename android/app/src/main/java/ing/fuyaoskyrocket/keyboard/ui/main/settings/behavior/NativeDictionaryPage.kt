// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.foundation.layout.*
import android.view.inputmethod.EditorInfo
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.lm.Choice
import ing.fuyaoskyrocket.keyboard.lm.PersonalWords
import ing.fuyaoskyrocket.keyboard.lm.HistoryImports
import ing.fuyaoskyrocket.keyboard.lm.ImportedHistory
import ing.fuyaoskyrocket.keyboard.lm.ModelPolicy
import ing.fuyaoskyrocket.keyboard.lm.TextModels
import ing.fuyaoskyrocket.keyboard.nativeime.NativeLexicons
import ing.fuyaoskyrocket.keyboard.nativeime.Dictionary
import ing.fuyaoskyrocket.keyboard.profiles.DictionaryImport
import ing.fuyaoskyrocket.keyboard.profiles.DictionaryImportGroup
import ing.fuyaoskyrocket.keyboard.rime.update.RimeUpdateService
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.FuyaoTabs
import ing.fuyaoskyrocket.ui.app.rememberTabSelection
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class DictionaryLanguage(val method: String, val title: Int, val reading: Int) {
    Mandarin("pinyin", R.string.native_dictionary_mandarin, R.string.word_mandarin),
    Cantonese("jyutping", R.string.native_dictionary_cantonese, R.string.word_cantonese),
    Japanese("romaji", R.string.native_dictionary_japanese, R.string.word_japanese),
    English("english", R.string.native_dictionary_english, R.string.word_english)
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

internal fun dictionaryImeOptions(options: Int) = options or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING

/** Typing a search or editing a term must not teach it back to the dictionary. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun KeyboardPage.NativeDictionaryPage() {
    InterceptPlatformTextInput(interceptor = { request, next ->
        next.startInputMethod { info ->
            request.createInputConnection(info).also { info.imeOptions = dictionaryImeOptions(info.imeOptions) }
        }
    }) { NativeDictionaryContent() }
}

@Composable
private fun KeyboardPage.NativeDictionaryContent() {
    val args = route<SettingsRoute.NativeDictionary>()
    val tools = viewModel<DictionaryTools>(entry)
    val restoring by ModelPolicy.restoration.collectAsStateWithLifecycle()
    if (restoring || KeyboardApplication.getInstance().isDirectBootMode) {
        LaunchedEffect(Unit) { tools.forgetPrivateState() }
        WithHeader(R.string.native_dictionary_title) {
            SettingsScreen(privateContent = true) { PageNote(stringResource(R.string.dictionary_import_locked)) }
        }
        return
    }
    var language by rememberSaveable {
        mutableStateOf(DictionaryLanguage.entries.firstOrNull { it.method == args.method } ?: DictionaryLanguage.Mandarin)
    }
    var group by rememberSaveable { mutableStateOf<Source?>(null) }
    var learning by rememberSaveable { mutableStateOf(false) }
    val pager = rememberPagerState { 2 }
    val personal = pager.currentPage == 1
    val scope = rememberCoroutineScope()
    val selected = tools.selected
    val pending by PersonalWords.pendingEdit.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val adding by PersonalWords.pendingNew.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    LaunchedEffect(pending, adding, tools.draft, tools.busy) {
        val target = adding ?: pending ?: return@LaunchedEffect
        if (tools.draft != null || tools.busy) return@LaunchedEffect
        language = DictionaryLanguage.entries.firstOrNull { it.method == target.first } ?: return@LaunchedEffect
        learning = false
        tools.selected = null
        pager.scrollToPage(1)
        if (adding != null && PersonalWords.pendingNew.compareAndSet(target, null)) {
            tools.error = 0
            tools.draft = WordDraft(language, null).also { it.word = target.second }
        }
    }
    val mandarin = language == DictionaryLanguage.Mandarin
    val source = if (mandarin) group else Source.Base
    val lookup = tools.query(language, source?.name.orEmpty())
    val personalQuery = tools.query(language, "personal")
    val lookupScroll = remember(lookup) { LazyListState() }
    val personalScroll = remember(personalQuery) { LazyListState() }
    val viewport = if (personal) personalScroll else lookupScroll
    val picker: @Composable () -> Unit = {
        SettingsGroup {
            FuyaoChoicePreference(title = stringResource(R.string.native_dictionary_language),
                items = DictionaryLanguage.entries.map { stringResource(it.title) },
                selectedIndex = language.ordinal, enabled = selected == null && !tools.busy,
                onSelectedIndexChange = { language = DictionaryLanguage.entries[it] })
        }
    }
    val query = if (personal) personalQuery else lookup
    FuyaoBackHandler(selected != null || query.text.isNotEmpty()) {
        if (selected != null) tools.selected = null else query.text = ""
    }
    WithHeader(if (selected == null) stringResource(R.string.native_dictionary_title)
        else stringResource(R.string.word_selected, selected.size)) {
        SettingsScaffold(scrollState = viewport, allowSampling = false, actions = {
            var menu by remember { mutableStateOf(false) }
            if (selected == null) {
                FuyaoToolbarAction(AppSymbol.Add, stringResource(R.string.add), {
                    tools.error = 0
                    tools.draft = WordDraft(language, null)
                    scope.launch { pager.scrollToPage(1) }
                }, enabled = !tools.busy)
            } else {
                FuyaoToolbarAction(AppSymbol.Close, stringResource(android.R.string.cancel),
                    { tools.selected = null }, enabled = !tools.busy)
            }
            Box {
                FuyaoToolbarAction(AppSymbol.Menu, stringResource(R.string.word_actions), { menu = true },
                    enabled = !tools.busy)
                val items = if (selected == null) listOfNotNull(
                    if (personal) AppDropdownItem(stringResource(R.string.select)) {
                        menu = false
                        tools.selected = emptySet()
                    } else null,
                    AppDropdownItem(stringResource(R.string.lm_privacy)) { menu = false; learning = true },
                    AppDropdownItem(stringResource(R.string.portable_title)) {
                        menu = false
                        navigate(SettingsRoute.Backup(SettingsRoute.BackupSource.Native))
                    }
                ) else listOf(Choice.Normal to R.string.automatic, Choice.Pin to R.string.lm_pin,
                    Choice.Ignore to R.string.lm_ignore, Choice.Delete to R.string.delete).map { (choice, title) ->
                    AppDropdownItem(stringResource(title), enabled = selected.isNotEmpty()) {
                        menu = false
                        if (choice == Choice.Delete) tools.deleting = selected
                        else tools.perform { PersonalWords.choose(selected, choice) }
                    }
                }
                FuyaoDropdownMenu(menu, { menu = false }, items)
            }
        }, tabs = {
            FuyaoTabs(listOf(stringResource(R.string.word_library), stringResource(R.string.lm_terms)),
                pager.currentPage, rememberTabSelection(pager),
                Modifier.pageDrag(viewport).padding(horizontal = AppUiTheme.spacing.paneOuterInset))
        }) { padding ->
            FuyaoPager(pager, onSettled = { if (it == 0) tools.selected = null }) { tab ->
                if (tab == 0) {
                    val method = if (mandarin && args.method == "flypy") "flypy" else language.method
                    ResourceWords(method, mandarin, source, { group = it }, lookup, lookupScroll, padding, picker, tools)
                } else {
                    PersonalWordList(language, tools, personalQuery, personalScroll, padding, picker,
                        pending?.takeIf { personal && adding == null && tools.draft == null && it.first == language.method })
                }
            }
        }
        if (learning) LearningSheet(language, tools) { learning = false }
        tools.draft?.let { WordEditor(tools, it) }
        if (!learning && tools.draft == null && tools.error != 0) {
            FuyaoDialog(true, stringResource(R.string.native_dictionary_title), stringResource(tools.error),
                stringResource(android.R.string.ok), { tools.error = 0 }, null, { tools.error = 0 })
        }
    }
}

@Composable
internal fun WordSearch(query: WordQuery, label: Int) {
    val spacing = AppUiTheme.spacing
    val gutter = spacing.paneOuterInset.takeIf { it > 0.dp } ?: spacing.contentInset
    FuyaoFormField(query.text, { query.text = it.take(128) },
        Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 8.dp), label = stringResource(label),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search))
}

@Composable
internal fun RememberWordPosition(query: WordQuery, list: LazyListState, ready: Boolean) {
    var restored by remember(query) { mutableStateOf(false) }
    LaunchedEffect(query, ready) {
        if (!restored && ready) {
            list.requestScrollToItem(query.index, query.offset)
            restored = true
        }
    }
    DisposableEffect(query, list) {
        onDispose {
            if (restored) {
                query.index = list.firstVisibleItemIndex
                query.offset = list.firstVisibleItemScrollOffset
            }
        }
    }
}

@Composable
private fun ResourceWords(
    method: String, mandarin: Boolean, source: Source?, select: (Source) -> Unit,
    query: WordQuery, list: LazyListState, padding: PaddingValues, languagePicker: @Composable () -> Unit,
    tools: DictionaryTools
) {
    val snapshot by HistoryImports.snapshot.collectAsStateWithLifecycle()
    val baseRevision by NativeLexicons.revision.collectAsStateWithLifecycle()
    val dynamic by TextModels.knowledgeStatus.collectAsStateWithLifecycle()
    val version = when (source) {
        Source.Base -> baseRevision
        Source.Imported -> snapshot
        Source.Dynamic -> dynamic
        null -> null
    }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(mandarin, source, retry) {
        if (mandarin && (source == null || source == Source.Imported)) {
            HistoryImports.inspect()
            if (source == null) {
                val loaded = HistoryImports.snapshot.value
                select(if (loaded.failed || (loaded.history?.size ?: 0) > 0) Source.Imported else Source.Base)
            }
        }
    }
    var manage by rememberSaveable(method, source) { mutableStateOf(false) }
    var words by remember(method, source) { mutableStateOf<WordList?>(null) }
    var message by remember(method, source) { mutableIntStateOf(0) }
    val text = query.text
    LaunchedEffect(method, source, text, version, retry) {
        if (source == null) return@LaunchedEffect
        if (source == Source.Imported && snapshot.history == null) {
            words = null
            if (snapshot.failed) message = R.string.dictionary_import_failed
            return@LaunchedEffect
        }
        if (text.isNotBlank()) delay(160)
        try {
            val result = dictionaryWords(source, method, text, snapshot.history)
            when {
                result == null -> message = source.empty
                result.size == 0 -> message = R.string.native_dictionary_no_match
                else -> message = 0
            }
            if (message == source.empty) manage = true
            words = result?.takeIf { it.size > 0 }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            words = null
            message = R.string.native_dictionary_failure
        }
    }
    RememberWordPosition(query, list, words != null || message != 0)
    FuyaoLazyPage(state = list, padding = padding, safe = false) {
        item { languagePicker() }
        if (source != null) item {
            SettingsGroup {
                if (mandarin) {
                    FuyaoChoicePreference(title = stringResource(R.string.native_dictionary_source),
                        items = Source.entries.map { stringResource(it.title) },
                        selectedIndex = source.ordinal, onSelectedIndexChange = { select(Source.entries[it]) })
                }
                if (source == Source.Imported) {
                    val prefs = AppPrefs.getInstance().keyboard
                    rememberPreferenceRevision(prefs)
                    FuyaoSwitchPreference(stringResource(R.string.native_dictionary_use),
                        prefs.useImported.getValue(), prefs.useImported::setValue,
                        summary = stringResource(R.string.native_dictionary_use_hint))
                }
                FuyaoPreference(stringResource(R.string.dictionary_import_manage),
                    trailing = { DisclosureArrow(manage) }, onClick = { manage = !manage })
            }
        }
        if (source != null && manage) item(key = source.name) {
            when (source) {
                Source.Base -> {
                    val update by RimeUpdateService.manager.state.collectAsStateWithLifecycle()
                    val checksum by produceState<String?>(null,baseRevision) {
                        value = null
                        value = NativeLexicons.baseChecksum()
                    }
                    checksum?.let {
                        SettingsGroup {
                            InfoRow(stringResource(R.string.word_dictionary_format), Dictionary.FORMAT, monospace = true)
                            InfoRow("SHA-256", it, monospace = true, selectable = true)
                        }
                    }
                    DictionaryImportGroup(viewModel<DictionaryImport>(), enabled = !update.isInProgress)
                }
                Source.Imported -> RimeHistoryImport()
                Source.Dynamic -> DynamicDictionary(tools)
            }
        }
        if (source != null) item(key = "search") {
            WordSearch(query, if (source == Source.Imported) R.string.dictionary_import_search
                else R.string.native_dictionary_base_search)
        }
        val results = words
        when {
            results != null -> {
                item {
                    PageNote(stringResource(if (text.isBlank()) R.string.native_dictionary_base_count
                        else R.string.dictionary_import_matches, results.size))
                }
                items(results.size) { results.row(it) }
            }
            message == 0 -> item { PageProgress(stringResource(R.string.loading)) }
            else -> item {
                PageNote(stringResource(message))
                if (message == R.string.dictionary_import_failed || message == R.string.native_dictionary_failure)
                    SettingsGroup { SettingsAction(R.string.rime_retry) { retry++ } }
            }
        }
    }
}

@Composable
private fun DynamicDictionary(tools: DictionaryTools) {
    var network by rememberSaveable { mutableStateOf(false) }
    val state by TextModels.knowledgeStatus.collectAsStateWithLifecycle()
    val archive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) tools.perform { TextModels.importFrom(uri, tree = false, dynamic = true) }
    }
    FuyaoSettingsGroup(stringResource(R.string.native_dictionary_dynamic)) {
        state?.let {
            NoteText(stringResource(R.string.lm_knowledge_version, it.lexicon.version))
            if (it.rollback) SettingsAction(R.string.lm_knowledge_restore, !tools.busy) {
                tools.perform { TextModels.rollbackKnowledge() }
            }
        }
        SettingsAction(R.string.word_import_dynamic, !tools.busy) {
            runCatching { archive.launch(arrayOf("application/zip", "application/octet-stream")) }
                .onFailure { tools.error = R.string.rime_backup_picker_failed }
        }
        SettingsAction(R.string.lm_network, !tools.busy) { network = true }
        if (tools.busy) ProgressRow(stringResource(R.string.lm_busy))
    }
    DownloadModelDialog(network, { network = false }) { url, hash ->
        network = false
        tools.perform { TextModels.download(url, hash, dynamic = true) }
    }
}
