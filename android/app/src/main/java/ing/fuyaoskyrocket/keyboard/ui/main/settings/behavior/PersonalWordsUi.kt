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
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import kotlinx.coroutines.*

internal enum class WordFilter(val label: Int) {
    All(R.string.filter_all), Dictionary(R.string.word_in_dictionary), Unlisted(R.string.word_outside_dictionary),
    Manual(R.string.word_manual), Learned(R.string.word_learned),
    Pinned(R.string.lm_pin), Ignored(R.string.lm_ignore)
}

internal enum class WordOrder(val label: Int) {
    Recent(R.string.word_recent), Count(R.string.word_count), Added(R.string.word_added),
    Text(R.string.word_text), Reading(R.string.word_reading)
}

/** Sort once per snapshot and ordering, then filter the same ordering as the user types. */
internal class OrderedWords(entries: List<PersonalWord>, order: WordOrder) {
    private val rows = entries.sortedWith(when (order) {
        WordOrder.Recent -> compareByDescending<PersonalWord> { it.lastUsed }
        WordOrder.Count -> compareByDescending<PersonalWord> { it.count }
        WordOrder.Added -> compareByDescending<PersonalWord> { it.added }
        WordOrder.Text -> compareBy<PersonalWord> { it.text }
        WordOrder.Reading -> compareBy<PersonalWord> { it.readings.firstOrNull() ?: it.text }
    }.thenBy { it.text })

    fun matchingWords(
        query: String, filter: WordFilter, since: Long = 0L, checkActive: () -> Unit = {}
    ): List<PersonalWord> {
        val search = query.trim().takeIf { it.isNotEmpty() }?.let(::PersonalWordQuery)
        if (search == null && filter == WordFilter.All && since == 0L) return rows
        return rows.filterIndexed { index, word ->
            if (index % 128 == 0) checkActive()
            word.lastUsed >= since && when (filter) {
                WordFilter.All -> true
                WordFilter.Dictionary -> word.inDictionary == true
                WordFilter.Unlisted -> word.inDictionary == false
                WordFilter.Manual -> word.manual
                WordFilter.Learned -> !word.manual
                WordFilter.Pinned -> word.choice == Choice.Pin
                WordFilter.Ignored -> word.choice == Choice.Ignore
            } && (search == null || word.matches(search))
        }
    }
}

internal fun readingList(text: String) = text.split(',', '，', '\n').map { it.trim() }
    .filter(String::isNotEmpty).distinct()

internal class WordQuery {
    var text by mutableStateOf("")
    var filter by mutableStateOf(WordFilter.All)
    var order by mutableStateOf(WordOrder.Recent)
    var period by mutableIntStateOf(0)
    var index = 0
    var offset = 0
}

internal class WordDraft(val language: DictionaryLanguage, val original: PersonalWord?) {
    private val initial = original?.text.orEmpty()
    private val sounds = original?.readings.orEmpty().joinToString(", ")
    var word by mutableStateOf(initial)
    var reading by mutableStateOf(sounds)
    val changed get() = word != initial || reading != sounds
}

/** Per navigation entry. Private text, filters and drafts never enter saved state or route arguments. */
internal class DictionaryTools : ViewModel() {
    private val queries = mutableMapOf<Pair<DictionaryLanguage, String>, WordQuery>()
    fun query(language: DictionaryLanguage, source: String) = queries.getOrPut(language to source) { WordQuery() }
    var draft by mutableStateOf<WordDraft?>(null)
    var selected by mutableStateOf<Set<String>?>(null)
    var deleting by mutableStateOf<Set<String>?>(null)
    var error by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
        private set

    fun forgetPrivateState() {
        queries.clear()
        selected = null
        deleting = null
        draft = null
        error = 0
    }

    fun perform(action: suspend () -> Unit) {
        if (busy || ModelPolicy.restoring) return
        busy = true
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
                busy = false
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
    val title = stringResource(if (draft.original == null) R.string.add else R.string.edit)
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
                (draft.original != null && draft.original.text == draft.word.trim() && draft.original.readings.isEmpty())
            DialogButtons(stringResource(R.string.save), !tools.busy && draft.word.isNotBlank() && readable, ::close) {
                tools.perform {
                    PersonalWords.save(language.method, draft.word, readingList(draft.reading), draft.original?.id)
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
private fun WordFilters(query: WordQuery) {
    SettingsGroup {
        FuyaoChoicePreference(stringResource(R.string.word_filter), WordFilter.entries.map { stringResource(it.label) },
            query.filter.ordinal, { query.filter = WordFilter.entries[it] })
        FuyaoChoicePreference(stringResource(R.string.word_order), WordOrder.entries.map { stringResource(it.label) },
            query.order.ordinal, { query.order = WordOrder.entries[it] })
        FuyaoChoicePreference(stringResource(R.string.word_period),
            listOf(stringResource(R.string.filter_all), stringResource(R.string.word_today),
                stringResource(R.string.word_days, 7), stringResource(R.string.word_days, 30)),
            query.period, { query.period = it })
    }
}

@Composable
private fun PersonalRow(
    word: PersonalWord, language: DictionaryLanguage, tools: DictionaryTools, exits: DeleteEffects,
    date: DateFormat, open: Boolean, expand: () -> Unit
) {
    val selected = tools.selected
    val checked = selected?.contains(word.id) == true
    val summary = listOfNotNull(
        word.readings.joinToString(", ").ifBlank { null },
        when (word.inDictionary) {
            true -> stringResource(R.string.word_in_dictionary)
            false -> stringResource(R.string.word_outside_dictionary)
            null -> null
        },
        when {
            word.manual -> stringResource(R.string.word_manual)
            word.derived -> stringResource(R.string.word_create)
            word.inDictionary == null -> stringResource(R.string.word_learned)
            else -> null
        },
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
            SettingsAction(R.string.edit, !tools.busy) { tools.error = 0; tools.draft = WordDraft(language, word) }
            SettingsAction(R.string.delete, !tools.busy, destructive = true) { tools.deleting = setOf(word.id) }
        }
    }
}

@Composable
internal fun PersonalWordList(
    language: DictionaryLanguage, tools: DictionaryTools, query: WordQuery, list: LazyListState,
    padding: PaddingValues, languagePicker: @Composable () -> Unit, pending: Pair<String, String>?,
    onImportHistory: () -> Unit
) {
    val version by LocalLearning.revision.collectAsStateWithLifecycle()
    var retry by remember { mutableIntStateOf(0) }
    var source by remember(language) { mutableStateOf<List<PersonalWord>?>(null) }
    var failed by remember(language, retry) { mutableStateOf(false) }
    LaunchedEffect(language, version, retry) {
        try {
            source = PersonalWords.list(language.method)
            failed = false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
            source = null
        }
    }
    var ordered by remember(language) { mutableStateOf<OrderedWords?>(null) }
    var found by remember(language) { mutableStateOf<List<PersonalWord>?>(null, referentialEqualityPolicy()) }
    val text = query.text
    val filter = query.filter
    val order = query.order
    val period = query.period
    LaunchedEffect(source, order) {
        ordered = source?.let { withContext(Dispatchers.Default) { OrderedWords(it, order) } }
    }
    LaunchedEffect(ordered, text, filter, period) {
        val words = ordered
        if (words == null) {
            found = null
            return@LaunchedEffect
        }
        if (text.isNotBlank()) delay(160)
        val days = listOf(0L, 1L, 7L, 30L)[period]
        val since = if (days == 0L) 0L else LocalDate.now().minusDays(days - 1)
            .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        found = withContext(Dispatchers.Default) { words.matchingWords(text, filter, since) { ensureActive() } }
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
    RememberWordPosition(query, list, found != null || failed)
    val results = found.orEmpty()
    val keys = remember(found) {
        object : AbstractList<String>() {
            override val size get() = results.size
            override fun get(index: Int) = results[index].id
        }
    }
    val exits = rememberDeleteEffects(keys)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val date = remember(locale) { DateFormat.getDateInstance(DateFormat.MEDIUM, locale) }
    var expanded by remember(language, text, filter, order, period, tools.selected != null) { mutableStateOf<String?>(null) }
    FuyaoBackHandler(expanded != null) { expanded = null }
    val prefs = AppPrefs.getInstance().keyboard
    rememberPreferenceRevision(prefs)
    FuyaoLazyPage(Modifier.deleteViewport(exits), state = list, padding = padding, safe = false) {
        item { languagePicker() }
        if (tools.selected == null) {
            if (language == DictionaryLanguage.Mandarin) item {
                SettingsGroup { SettingsAction(R.string.history_import_title, !tools.busy, onClick = onImportHistory) }
            }
            item { WordFilters(query) }
            item { WordSearch(query, R.string.word_search) }
        } else if (results.isNotEmpty()) item {
            val selected = tools.selected.orEmpty()
            val all = selected.size == results.size
            SettingsGroup {
                SettingsAction(if (all) R.string.backup_clear else R.string.schema_select_all, !tools.busy) {
                    tools.selected = if (all) emptySet() else results.mapTo(mutableSetOf()) { it.id }
                }
            }
        }
        if (!prefs.lmLearning.getValue()) item { PageNote(stringResource(R.string.dictionary_learning_off)) }
        when {
            failed -> item {
                SettingsGroup {
                    NoteText(stringResource(R.string.native_dictionary_failure))
                    SettingsAction(R.string.rime_retry) { retry++ }
                }
            }
            found == null -> item { PageProgress(stringResource(R.string.loading)) }
            results.isEmpty() -> item {
                PageNote(stringResource(if (source.isNullOrEmpty()) R.string.lm_dictionary_empty
                    else R.string.native_dictionary_no_match))
            }
            else -> {
                item { PageNote(stringResource(R.string.lm_term_count, results.size)) }
                items(results, key = { it.id }) { word ->
                    PersonalRow(word, language, tools, exits, date, expanded == word.id) {
                        expanded = if (expanded == word.id) null else word.id
                    }
                }
            }
        }
    }
    val ids = tools.deleting ?: return
    val caption = if (ids.size == 1) results.find { it.id in ids }?.text else null
    FuyaoConfirmDialog(true, stringResource(R.string.delete),
        listOfNotNull(caption, stringResource(R.string.word_delete, ids.size)).joinToString("\n"),
        stringResource(R.string.delete), stringResource(android.R.string.cancel), {
            tools.deleting = null
            expanded = null
            if (ids.size == 1) exits.capture(ids.first())
            tools.perform {
                try {
                    PersonalWords.choose(ids, Choice.Delete)
                } catch (failure: Exception) {
                    if (ids.size == 1) exits.cancel(ids.first())
                    throw failure
                }
            }
        }, { tools.deleting = null })
}
