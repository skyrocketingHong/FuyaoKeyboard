// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal enum class WordOrder(val label: Int) {
    Count(R.string.word_count), Recent(R.string.word_recent)
}

private fun PersonalWord.supplemental(history: Boolean) = if (history) preferenceOnly else review

/** Sort once per snapshot and ordering, then search in that order without copying the unfiltered list. */
internal class OrderedWords(entries: List<PersonalWord>, order: WordOrder, history: Boolean = true) {
    private val byUsage = when (order) {
        WordOrder.Recent -> compareByDescending<PersonalWord> { it.lastUsed }.thenByDescending { it.count }
        WordOrder.Count -> compareByDescending<PersonalWord> { it.count }.thenByDescending { it.lastUsed }
    }.thenBy { it.text }
    private val rows = entries.sortedWith(compareBy<PersonalWord> { it.supplemental(history) }.then(byUsage))

    fun matchingWords(query: String, checkActive: () -> Unit = {}): List<PersonalWord> {
        val search = query.trim().takeIf { it.isNotEmpty() }?.let(::PersonalWordQuery) ?: return rows
        return rows.filterIndexed { index, word ->
            if (index % 128 == 0) checkActive()
            word.matches(search)
        }
    }
}

internal fun readingList(text: String) = text.split(',', '，', '\n').map { it.trim() }
    .filter(String::isNotEmpty).distinct()

internal class WordQuery {
    var text by mutableStateOf("")
    var order by mutableStateOf(WordOrder.Count)
    var showMerged by mutableStateOf(false)
    var index = 0
    var offset = 0
}

internal class WordDraft(val language: DictionaryLanguage, val original: PersonalWord?) {
    private val initial = original?.text.orEmpty()
    private val sounds = original?.readings.orEmpty().joinToString(", ")
    var word by mutableStateOf(initial)
    var reading by mutableStateOf(sounds)
    val previous get() = original?.takeIf { it.manual || it.review }?.id
    val changed get() = word != initial || reading != sounds
}

/** Per navigation entry. Search text and drafts never enter saved state or route arguments. */
internal class DictionaryTools : ViewModel() {
    private val queries = mutableMapOf<Pair<DictionaryLanguage, String>, WordQuery>()
    fun query(language: DictionaryLanguage, source: String) = queries.getOrPut(language to source) { WordQuery() }
    var draft by mutableStateOf<WordDraft?>(null)
    var selected by mutableStateOf<Set<String>?>(null)
    var deleting by mutableStateOf<Set<String>?>(null)
    var error by mutableIntStateOf(0)
    val importer = RimeImportState(viewModelScope)
    private var editing by mutableStateOf(false)
    var selecting by mutableStateOf(false)
    val busy get() = editing || importer.busy || selecting

    fun forgetPrivateState() {
        queries.clear()
        importer.resetResult()
        selected = null
        deleting = null
        draft = null
        error = 0
    }

    fun perform(action: suspend () -> Unit) {
        if (busy || ModelPolicy.restoring) return
        editing = true
        importer.resetResult()
        error = 0
        viewModelScope.launch {
            try {
                action()
                selected = null
                draft = null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                error = when {
                    failure is ModelImportFailure -> R.string.lm_import_dictionary
                    failure is IllegalArgumentException && draft != null -> R.string.word_invalid
                    else -> R.string.lm_personal_failed
                }
            } finally {
                editing = false
            }
        }
    }
}

@Composable
internal fun WordEditor(tools: DictionaryTools, draft: WordDraft) {
    var discard by remember(draft) { mutableStateOf(false) }
    fun close() {
        if (tools.busy) return
        if (draft.changed) discard = true else tools.draft = null
    }
    val language = draft.language
    val title = stringResource(when {
        draft.original == null -> R.string.add
        draft.original.manual -> R.string.edit
        else -> R.string.candidate_save_word
    })
    FuyaoDialog(show = true, title = "$title  " + stringResource(language.title), onDismissRequest = ::close) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FuyaoFormField(draft.word, { draft.word = it; tools.error = 0 }, Modifier.fillMaxWidth(),
                label = stringResource(R.string.word_text), enabled = !tools.busy,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next))
            FuyaoFormField(draft.reading, { draft.reading = it; tools.error = 0 }, Modifier.fillMaxWidth(),
                label = stringResource(language.reading), enabled = !tools.busy, maxLines = 4,
                supportingText = stringResource(R.string.word_reading_hint),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done))
            if (tools.error != 0) FuyaoText(stringResource(tools.error), color = AppUiTheme.errorText)
            val readable = language == DictionaryLanguage.English || readingList(draft.reading).isNotEmpty() ||
                (draft.previous != null && draft.original != null && draft.original.text == draft.word.trim() && draft.original.readings.isEmpty())
            DialogButtons(stringResource(R.string.save), !tools.busy && draft.word.isNotBlank() && readable, ::close) {
                tools.perform {
                    PersonalWords.save(language.method, draft.word, readingList(draft.reading), draft.previous)
                }
            }
        }
    }
    if (discard) FuyaoConfirmDialog(true, title, stringResource(R.string.word_discard),
        stringResource(android.R.string.ok), stringResource(android.R.string.cancel),
        { discard = false; tools.draft = null; tools.error = 0 }, { discard = false })
}

@Composable
internal fun LearningSheet(language: DictionaryLanguage, tools: DictionaryTools, close: () -> Unit) {
    var confirm by rememberSaveable { mutableIntStateOf(0) }
    FuyaoScrollableSheet(true, close, stringResource(R.string.lm_privacy)) { padding ->
        val scroll = rememberScrollState()
        Column(Modifier.fillMaxWidth().FuyaoScrollEdge(padding.calculateTopPadding(), scroll, false)
            .verticalScroll(scroll).padding(padding).padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LearningSettings()
            FuyaoSettingsGroup(stringResource(language.title)) {
                for (action in listOf(R.string.word_reset_usage, R.string.word_reset_auto, R.string.word_clear)) {
                    SettingsAction(action, !tools.busy, destructive = true) { confirm = action }
                }
            }
            SettingsGroup {
                SettingsAction(R.string.word_clear_all, !tools.busy, destructive = true) {
                    confirm = R.string.word_clear_all
                }
                if (tools.busy) NoteText(stringResource(R.string.lm_busy))
                if (tools.error != 0) NoteText(stringResource(tools.error))
            }
        }
    }
    if (confirm == 0) return
    val all = confirm == R.string.word_clear_all
    val scope = if (all) stringResource(R.string.word_all_languages) else stringResource(language.title)
    val message = when (confirm) {
        R.string.word_reset_usage -> R.string.word_reset_usage_hint
        R.string.word_reset_auto -> R.string.word_reset_auto_hint
        else -> R.string.word_clear_hint
    }
    FuyaoConfirmDialog(true, stringResource(confirm), stringResource(message, scope),
        stringResource(android.R.string.ok), stringResource(android.R.string.cancel), {
            val mode = when (confirm) {
                R.string.word_reset_usage -> WordClear.Usage
                R.string.word_reset_auto -> WordClear.Automatic
                else -> WordClear.All
            }
            confirm = 0
            tools.perform { PersonalWords.clear(if (all) null else language.method, mode) }
        }, { confirm = 0 })
}

@Composable
private fun PersonalRow(
    word: PersonalWord, language: DictionaryLanguage, tools: DictionaryTools, exits: DeleteEffects,
    date: DateFormat, history: Boolean, open: Boolean, expand: () -> Unit
) {
    val selected = tools.selected
    val checked = selected?.contains(word.id) == true
    val summary = listOfNotNull(
        (if (history) word.historyReadings else word.readings).joinToString(", ").ifBlank { null },
        if (history && word.review) stringResource(R.string.word_review) else null,
        if (history && word.imported) stringResource(R.string.word_rime_source) else null,
        if (history && word.derived) stringResource(R.string.word_create) else null,
        if (history && word.manual) stringResource(R.string.dictionary_my_terms) else null,
        stringResource(R.string.word_times, word.count),
        word.lastUsed.takeIf { it > 0L }?.let { date.format(Date(it)) },
        when (word.choice) {
            Choice.Pin -> stringResource(R.string.lm_pin)
            Choice.Ignore -> stringResource(R.string.lm_ignore)
            else -> null
        }
    ).joinToString("   ")
    FuyaoSettingsGroup("", Modifier.deleteRow(exits, word.id, privateContent = true)) {
        FuyaoPreference(word.text, summary = summary,
            modifier = if (selected == null) Modifier else Modifier.semantics {
                role = Role.Checkbox
                toggleableState = ToggleableState(checked)
            },
            trailing = {
                if (selected == null) DisclosureArrow(open) else FuyaoCheckbox(checked, null)
            }, onClick = {
                if (selected == null) expand()
                else if (!tools.busy) tools.selected = if (checked) selected - word.id else selected + word.id
            })
        DisclosureContent(open && selected == null) {
            Column(Modifier.selectableGroup()) {
                for ((mode, label) in listOf(Choice.Normal to R.string.automatic,
                    Choice.Pin to R.string.lm_pin, Choice.Ignore to R.string.lm_ignore)) {
                    FuyaoChoiceRow(stringResource(label), null, word.choice == mode, {
                        if (word.choice != mode) tools.perform { PersonalWords.choose(setOf(word.id), mode) }
                    })
                }
            }
            SettingsAction(if (word.manual) R.string.edit else R.string.candidate_save_word, !tools.busy) {
                tools.error = 0
                tools.draft = WordDraft(language, word)
            }
            SettingsAction(R.string.delete, !tools.busy, destructive = true) { tools.deleting = setOf(word.id) }
        }
    }
}

@Composable
internal fun PersonalWordList(
    language: DictionaryLanguage, tools: DictionaryTools, query: WordQuery, list: LazyListState,
    padding: PaddingValues, languagePicker: @Composable () -> Unit, pending: Pair<String, String>?,
    migrationFailed: Boolean, history: Boolean, active: Boolean
) {
    val version by LocalLearning.revision.collectAsStateWithLifecycle()
    var retry by remember { mutableIntStateOf(0) }
    val text = query.text
    val order = query.order
    val historyRows = remember(query, text, order, version, retry) { mutableStateListOf<PersonalWord>() }
    var more by remember(query, version, text, order, retry) { mutableStateOf(history) }
    var failed by remember(query, version, order, text, retry) { mutableStateOf(false) }
    var source by remember(query, version, retry) { mutableStateOf<List<PersonalWord>?>(null) }
    var manualResults by remember(query, version, text, order, retry) {
        mutableStateOf<List<PersonalWord>?>(null, referentialEqualityPolicy())
    }
    var selectedCount by remember(query, version, text, order) { mutableStateOf<Int?>(null) }
    var selecting by remember(query, version, text, order) { mutableStateOf(false) }
    val hasSelection = tools.selected != null
    if (history) {
        val recent = order == WordOrder.Recent
        val scope = remember(query, version, text, order, retry) { Any() }
        val visible by rememberUpdatedState(active)
        LaunchedEffect(scope) {
            snapshotFlow { visible }.first { it }
            if (text.isNotBlank()) delay(200)
            try {
                val pages = LocalLearning.historyPages(language.method, text, recent, version)
                do {
                    val loaded = historyRows.size
                    // Only one request can run at a time. A retained adjacent tab resumes its own
                    // reader when it becomes visible instead of reloading all preceding pages.
                    snapshotFlow {
                        visible && (loaded == 0 || loaded <= query.index ||
                            (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= loaded - 10)
                    }.first { it }
                    val page = withContext(Dispatchers.IO) { pages.next() }
                    ensureActive()
                    historyRows.addAll(page.items)
                    more = page.more
                } while (page.more)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            }
        }
        LaunchedEffect(scope, active, selecting, hasSelection) {
            if (!active || !selecting || !hasSelection) return@LaunchedEffect
            tools.selecting = true
            try {
                val pages = LocalLearning.historyPages(language.method, text, recent, version)
                val ids = withContext(Dispatchers.IO) { pages.matchingIds() }
                if (tools.selected != null && version == LocalLearning.revision.value) {
                    tools.selected = ids
                    selectedCount = ids.size
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                tools.error = R.string.lm_personal_failed
            } finally {
                tools.selecting = false
                selecting = false
            }
        }
    } else {
        var ordered by remember(query, version, order, retry) { mutableStateOf<OrderedWords?>(null) }
        LaunchedEffect(query, version, retry) {
            try {
                source = PersonalWords.list(language.method)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            }
        }
        LaunchedEffect(source, order) {
            ordered = source?.let { withContext(Dispatchers.Default) { OrderedWords(it, order, history = false) } }
        }
        LaunchedEffect(ordered, text) {
            val words = ordered ?: return@LaunchedEffect
            if (text.isNotBlank()) delay(160)
            manualResults = withContext(Dispatchers.Default) { words.matchingWords(text) { ensureActive() } }
        }
    }
    val found = if (history) historyRows.toList().takeIf { it.isNotEmpty() || !more } else manualResults
    LaunchedEffect(query, query.showMerged) {
        if (query.showMerged) {
            list.requestScrollToItem(0)
            query.showMerged = false
        }
    }
    LaunchedEffect(pending, source) {
        val request = pending ?: return@LaunchedEffect
        val words = source ?: return@LaunchedEffect
        if (PersonalWords.pendingEdit.compareAndSet(request, null)) {
            tools.error = 0
            val word = words.find { it.id == request.second }
            if (word == null) tools.error = R.string.native_dictionary_no_match
            else tools.draft = WordDraft(language, word)
        }
    }
    RememberWordPosition(query, list, failed || found != null && (!more || found.size > query.index))
    val results = found.orEmpty()
    val confirmed = remember(found) {
        // Supplementary rows are sorted last. A binary search avoids scanning a large history on the UI thread.
        results.binarySearch { if (it.supplemental(history)) 1 else -1 }.inv()
    }
    val keys = remember(found) {
        object : AbstractList<String>() {
            override val size get() = results.size
            override fun get(index: Int) = results[index].id
        }
    }
    val exits = rememberDeleteEffects(keys)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val date = remember(locale) { DateFormat.getDateInstance(DateFormat.MEDIUM, locale) }
    var expanded by remember(language, text, order, tools.selected != null) { mutableStateOf<String?>(null) }
    FuyaoBackHandler(active && expanded != null) { expanded = null }
    val prefs = AppPrefs.getInstance().keyboard
    rememberPreferenceRevision(prefs)
    FuyaoLazyPage(Modifier.deleteViewport(exits), state = list, padding = padding) {
        item { languagePicker() }
        if (tools.selected == null) {
            if (history && language == DictionaryLanguage.Mandarin) item {
                if (migrationFailed) MigrationRetry(tools)
                else SettingsGroup {
                    NoteText(stringResource(R.string.history_import_note))
                    SettingsAction(R.string.history_import_title, !tools.busy) {
                        expanded = null
                        tools.importer.start(null, query)
                    }
                    ImportResult(tools.importer)
                }
            }
            item { WordSearch(query, R.string.word_search) }
        } else if (results.isNotEmpty()) item {
            val all = tools.selected.orEmpty().size == (if (more) selectedCount else results.size)
            SettingsGroup {
                SettingsAction(if (all) R.string.backup_clear else R.string.schema_select_all, !tools.busy) {
                    when {
                        all -> tools.selected = emptySet()
                        history -> selecting = true
                        else -> tools.selected = results.mapTo(mutableSetOf()) { it.id }
                    }
                }
            }
        }
        if (history && !prefs.lmLearning.getValue()) item { PageNote(stringResource(R.string.dictionary_learning_off)) }
        when {
            failed -> item {
                SettingsGroup {
                    NoteText(stringResource(R.string.native_dictionary_failure))
                    SettingsAction(R.string.rime_retry) { retry++ }
                }
            }
            found == null -> item {
                PageProgress(stringResource(if (history && text.isNotBlank()) R.string.word_searching else R.string.loading))
            }
            results.isEmpty() -> item {
                PageNote(stringResource(if (text.isBlank()) R.string.lm_dictionary_empty
                    else R.string.native_dictionary_no_match))
            }
            else -> {
                item {
                    if (selecting) PageProgress(stringResource(R.string.word_selecting))
                    else PageNote(stringResource(if (more) R.string.word_loaded else R.string.lm_term_count, confirmed))
                }
                val row: @Composable (PersonalWord) -> Unit = { word ->
                    PersonalRow(word, language, tools, exits, date, history, expanded == word.id) {
                        expanded = if (expanded == word.id) null else word.id
                    }
                }
                items(results.subList(0,confirmed), key = { it.id }) { row(it) }
                if (confirmed < results.size) {
                    item { PageNote(stringResource(if (history) R.string.word_preferences else R.string.word_review)) }
                    items(results.subList(confirmed,results.size), key = { it.id }) { row(it) }
                }
                if (more) item { PageProgress(stringResource(R.string.loading)) }
            }
        }
    }
    if (!active) return
    val ids = tools.deleting ?: return
    val caption = if (ids.size == 1) results.find { it.id in ids }?.text else null
    FuyaoConfirmDialog(true, stringResource(R.string.delete),
        listOfNotNull(caption, stringResource(if (history) R.string.word_delete else R.string.word_remove_personal, ids.size)).joinToString("\n"),
        stringResource(R.string.delete), stringResource(android.R.string.cancel), {
            tools.deleting = null
            expanded = null
            if (ids.size == 1) exits.capture(ids.first())
            tools.perform {
                try {
                    PersonalWords.delete(ids,history)
                } catch (failure: Exception) {
                    if (ids.size == 1) exits.cancel(ids.first())
                    throw failure
                }
            }
        }, { tools.deleting = null })
}
