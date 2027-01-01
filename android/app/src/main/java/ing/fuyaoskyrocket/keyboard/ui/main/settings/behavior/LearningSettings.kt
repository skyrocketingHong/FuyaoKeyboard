// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.PageNote
import ing.fuyaoskyrocket.keyboard.ui.compose.PageProgress
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScaffold
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private fun Double.pretty() = "%.3f".format(this)
private fun ratio(a: Int, b: Int) = if (b == 0) "—" else "%.1f%%".format(100.0 * a / b)
private fun Receipt.date() = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()

@Composable
private fun personalMetrics(model: PersonalModel) = listOf(
    ValueItem(DateFormat.getDateTimeInstance().format(Date(model.version)), model.version.toString()),
    ValueItem(stringResource(R.string.lm_metrics), "${model.samples} / ${model.validation} / ${model.millis} ms"),
    ValueItem(stringResource(R.string.learn_compare),if (model.correctAfter == null) "—" else
        "${model.correctBefore ?: 0} / ${model.correctAfter}"),
    ValueItem(stringResource(R.string.learn_features), model.features.toString()),
    ValueItem(stringResource(R.string.learn_model_hash), model.baseHash.take(16).ifEmpty { "—" }),
    ValueItem(stringResource(R.string.learn_vocab_hash), model.vocabularyHash.take(16).ifEmpty { "—" }),
    ValueItem(stringResource(R.string.lm_loss), "${model.before.pretty()} / ${model.after.pretty()}")
)

@Composable
internal fun LearningSettings(open: (SettingsRoute) -> Unit) {
    val prefs = AppPrefs.getInstance().keyboard
    val training by PersonalTraining.state.collectAsState()
    val prefRevision = rememberPreferenceRevision(prefs)
    val learning = remember(prefRevision) { prefs.lmLearning.getValue() }
    val useHistory = remember(prefRevision) { prefs.lmHistory.getValue() }
    val auto = remember(prefRevision) { prefs.lmTrain.getValue() }
    val enabled = learning
    var panel by rememberSaveable { mutableIntStateOf(0) }
    val state = rememberLearningState()
    val busy = state.busy
    var confirm by rememberSaveable { mutableIntStateOf(0) }
    var restore by rememberSaveable { mutableLongStateOf(0L) }
    if (confirm != 0) FuyaoConfirmDialog(true, stringResource(confirm),
        stringResource(if (restore != 0L) R.string.learn_switch_note else R.string.lm_confirm),
        stringResource(android.R.string.ok), stringResource(android.R.string.cancel), {
            val action = confirm
            val version = restore
            confirm = 0
            restore = 0
            state.perform {
                when (action) {
                    R.string.learn_reset_keys -> KeyLearning.clear()
                    R.string.learn_reset_links -> LocalLearning.clearAssociations()
                    R.string.learn_reset_model -> LocalLearning.resetModels()
                    R.string.learn_switch_version -> LocalLearning.selectVersion(version)
                }
            }
        }, { confirm = 0; restore = 0 })
    SettingsGroup {
        FuyaoSwitchPreference(stringResource(R.string.lm_learning),learning,prefs.lmLearning::setValue,
            summary=stringResource(R.string.lm_learning_note))
        for ((title, pref) in listOf(R.string.learn_memory to prefs.lmMemory,
            R.string.learn_association to prefs.lmAssociation, R.string.learn_recall to prefs.lmRecall,
            R.string.learn_keys to prefs.lmKeyLearning)) {
            val on = remember(prefRevision, title) { pref.getValue() }
            FuyaoSwitchPreference(stringResource(title), on, pref::setValue,
                summary = if (title == R.string.learn_keys) stringResource(R.string.learn_keys_note) else null,
                enabled = enabled && (pref != prefs.lmAssociation || prefs.lmMemory.getValue()))
        }
        FuyaoSwitchPreference(stringResource(R.string.learn_sentence),prefs.lmSentenceLearning.getValue(),
            prefs.lmSentenceLearning::setValue,summary=stringResource(R.string.learn_sentence_note),
            enabled=enabled && ModelPolicy.associations)
        FuyaoSwitchPreference(stringResource(R.string.learn_special),prefs.lmSpecial.getValue(),prefs.lmSpecial::setValue,
            summary = stringResource(R.string.learn_special_note),enabled = enabled && prefs.lmMemory.getValue())
        FuyaoSwitchPreference(stringResource(R.string.lm_history),useHistory,prefs.lmHistory::setValue,enabled=enabled)
        if (useHistory) SettingsAction(R.string.lm_refresh, enabled && !busy) {
            state.perform { RimeRepository.refreshLearningHistory() }
        }
        FuyaoSwitchPreference(stringResource(R.string.lm_incremental),auto,prefs.lmTrain::setValue,enabled=enabled)
        val running = training.running
        if (running) {
            FuyaoLinearProgress(Modifier.fillMaxWidth())
            NoteText("${training.progress}%")
        }
        SettingsAction(
            if (running) R.string.lm_stop_test else R.string.lm_train,
            enabled = running || (enabled && !busy)
        ) {
            if (running) PersonalTraining.stop() else PersonalTraining.start()
        }
        if (training.message.isNotEmpty()) NoteText(stringResource(when (training.message) {
            "INSUFFICIENT" -> R.string.lm_insufficient
            "ROLLED_BACK" -> R.string.lm_auto_rollback
            "RETAINED" -> R.string.lm_retained
            "ACTIVE" -> R.string.lm_done
            "STOPPED" -> R.string.lm_personal_stopped
            else -> R.string.lm_personal_failed
        }))
        if (state.error) NoteText(stringResource(R.string.lm_personal_failed))
    }
    RimeHistoryImport { open(SettingsRoute.NativeDictionary(imported = true)) }
    SettingsGroup {
        val available = state.view != null && !busy
        for ((id, icon) in listOf(
            R.string.lm_overview to R.drawable.ic_ms_info,
            R.string.lm_records to R.drawable.ic_ms_history,
            R.string.lm_versions to R.drawable.ic_ms_deployed_code
        )) {
            ModelAction(id, icon, available) { panel = id }
        }
        FuyaoNavigationPreference(stringResource(R.string.lm_terms), { open(SettingsRoute.PersonalDictionary) },
            summary = state.view?.let { stringResource(R.string.lm_term_count, it.termCount) },
            materialIcon = ImageVector.vectorResource(R.drawable.ic_ms_format_list_bulleted))
    }
    SettingsGroup {
        for (label in listOf(R.string.learn_reset_links, R.string.learn_reset_keys, R.string.learn_reset_model)) {
            SettingsAction(label, !busy && !training.running, destructive = true) { confirm = label }
        }
    }
    val snapshot = state.view ?: return
    if (panel == 0) return
    val rows = remember(snapshot) { effectiveReceipts(snapshot.receipts) }
    val title = stringResource(panel)
    fun dismiss() { panel = 0 }
    when (panel) {
        R.string.lm_records -> {
            val days = remember(rows) { rows.groupingBy { it.date() }.eachCount().toSortedMap(reverseOrder()) }
            FuyaoValueSheet(true,::dismiss,title,days.map { ValueItem(it.key.toString(),it.value.toString()) }
                .ifEmpty { listOf(ValueItem(title,"0")) })
        }
        R.string.lm_versions -> {
            FuyaoScrollableSheet(true, ::dismiss, title) { padding ->
                val scroll = rememberScrollState()
                Column(Modifier.fillMaxWidth().FuyaoScrollEdge(padding.calculateTopPadding(), scroll)
                    .verticalScroll(scroll).padding(padding)
                    .padding(horizontal = AppUiTheme.spacing.contentInset, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val models = (listOfNotNull(training.result) + snapshot.versions).distinctBy { it.version }
                    if (models.isEmpty()) NoteText(stringResource(R.string.none))
                    models.forEach { model ->
                        if (model.version == snapshot.versions.firstOrNull()?.version) NoteText(stringResource(R.string.lm_local))
                        if (!model.passed) NoteText(stringResource(R.string.lm_retained))
                        FuyaoValueTable(personalMetrics(model))
                        if (snapshot.versions.drop(1).any { it.version == model.version }) {
                            SettingsAction(R.string.learn_switch_version, !busy && !training.running) {
                                restore = model.version
                                panel = 0
                                confirm = R.string.learn_switch_version
                            }
                        }
                    }
                }
            }
        }
        else -> {
            val today = LocalDate.now()
            val raw = snapshot.receipts.count { !it.undo && !it.derived && it.retained == null }
            val recalled = rows.filter { it.personalOffered }
            val sent = snapshot.receipts.count { it.retained != null }
            val selected = rows.filter { it.position > 0 }
            val offered = rows.filter { it.offered }
            fun date(time: Long) = if (time <= 0) "—" else DateFormat.getDateTimeInstance().format(Date(time))
            val now = System.currentTimeMillis()
            val wait = trainingDelay(snapshot.lastRun,now)
            val next = when {
                !auto || !enabled -> "—"
                !snapshot.hasCoverage -> stringResource(R.string.lm_insufficient)
                snapshot.unchanged -> stringResource(R.string.learn_fresh)
                wait > 0 -> date(now+wait)
                else -> stringResource(R.string.learn_wait)
            }
            val days = listOf(1L,7L,30L).joinToString(" / ") { n ->
                rows.count { it.date() > today.minusDays(n) && it.date() <= today }.toString()
            }
            FuyaoValueSheet(true,::dismiss,title,listOf(
                ValueItem(stringResource(R.string.lm_days),days),
                ValueItem(stringResource(R.string.learn_counts), listOf(raw,rows.size,snapshot.lifetime).joinToString(" / ")),
                ValueItem(stringResource(R.string.learn_pairs),snapshot.pairs.toString()),
                ValueItem(stringResource(R.string.learn_positive), listOf(selected.count { it.position == 1 },sent).joinToString(" / ")),
                ValueItem(stringResource(R.string.learn_new),snapshot.added.toString()),
                ValueItem(stringResource(R.string.learn_recalled),recalled.size.toString() + " / " +
                    ratio(recalled.count { it.personalPicked },recalled.size)),
                ValueItem(stringResource(R.string.learn_last),date(snapshot.lastRun)),
                ValueItem(stringResource(R.string.learn_next),next),
                ValueItem(stringResource(R.string.lm_terms),snapshot.termCount.toString()),
                ValueItem(stringResource(R.string.lm_history),snapshot.history.toString()),
                ValueItem(stringResource(R.string.learn_links),snapshot.links.toString()),
                ValueItem(stringResource(R.string.lm_hits),ratio(rows.count { it.hit },rows.size)),
                ValueItem(stringResource(R.string.lm_first),ratio(selected.count { it.position==1 },selected.size)),
                ValueItem(stringResource(R.string.lm_position),if (selected.isEmpty()) "—" else selected.map { it.position }.average().pretty()),
                ValueItem(stringResource(R.string.lm_corrections),ratio(offered.count { it.accepted },offered.size)),
                ValueItem(stringResource(R.string.lm_undo),snapshot.receipts.count { it.undo }.toString()),
                ValueItem(stringResource(R.string.lm_learning),Formatter.formatFileSize(LocalContext.current,snapshot.bytes))
            ))
        }
    }
}
private class LearningState(private val scope: CoroutineScope) {
    var view by mutableStateOf<LearningView?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf(false)
        private set

    suspend fun refresh() {
        error = false
        try {
            view = withContext(Dispatchers.IO) { LocalLearning.view() }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            error = true
        }
    }

    fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                error = true
            } finally {
                busy = false
            }
        }
    }
}

@Composable
private fun rememberLearningState(): LearningState {
    val scope = rememberCoroutineScope()
    val state = remember(scope) { LearningState(scope) }
    val revision by LocalLearning.revision.collectAsState()
    LaunchedEffect(revision) { state.refresh() }
    return state
}

/** The storage cursor advances over every row, including rows hidden by the search filter.
 * A full but nonmatching batch must not be mistaken for an empty dictionary. */
internal suspend fun dictionaryPage(
    after: String, query: String, read: (String) -> List<Triple<String, String, Long>>
): Triple<List<Triple<String, String, Long>>, String, Boolean> {
    val found = mutableListOf<Triple<String, String, Long>>()
    val filter = query.trim()
    var cursor = after
    var more: Boolean
    do {
        currentCoroutineContext().ensureActive()
        val rows = read(cursor)
        if (rows.isEmpty()) return Triple(found, cursor, false)
        val next = rows.last().first
        check(next > cursor) { "Personal dictionary cursor did not advance" }
        found += rows.filter { it.second.contains(filter, ignoreCase = true) }
        cursor = next
        more = rows.size == 64
    } while (more && found.size < 48)
    return Triple(found, cursor, more)
}

@Composable
internal fun KeyboardPage.PersonalDictionaryPage() {
    WithHeader(R.string.lm_terms) {
        val state = rememberLearningState()
        val prefs = AppPrefs.getInstance().keyboard
        val settingsRevision = rememberPreferenceRevision(prefs)
        val learning = remember(settingsRevision) { prefs.lmLearning.getValue() }
        val scope = rememberCoroutineScope()
        val view = state.view
        var query by remember { mutableStateOf("") }
        val words = remember(view, query) { mutableStateListOf<Triple<String,String,Long>>() }
        var after by remember(view,query) { mutableStateOf("") }
        var more by remember(view,query) { mutableStateOf(true) }
        var failed by remember(view,query) { mutableStateOf(false) }
        var requested by remember(view,query) { mutableIntStateOf(1) }
        LaunchedEffect(view, query, requested) {
            if (view == null || !more) return@LaunchedEffect
            if (query.isNotBlank() && after.isEmpty()) delay(160)
            try {
                val start = after
                val (results, cursor, again) = withContext(Dispatchers.IO) {
                    dictionaryPage(start, query, LocalLearning::page)
                }
                after = cursor
                more = again
                words.addAll(results)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            }
        }
        val list = rememberLazyListState()
        LaunchedEffect(query) {
            if (query.isNotEmpty()) list.scrollToItem(0)
        }
        var expanded by rememberSaveable { mutableStateOf<String?>(null) }
        val exits = rememberDeleteEffects(words.map { it.first })
        var deleting by rememberSaveable { mutableStateOf<String?>(null) }
        FuyaoBackHandler(expanded != null && deleting == null) { expanded = null }
        SettingsScaffold(scrollState = list, allowSampling = false) { padding ->
            FuyaoLazyPage(Modifier.deleteViewport(exits), state = list, padding = padding, safe = false) {
                item {
                    val spacing = AppUiTheme.spacing
                    val gutter = spacing.paneOuterInset.takeIf { it > 0.dp } ?: spacing.contentInset
                    FuyaoFormField(query, { query = it.take(64) },
                        Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 8.dp),
                        label = stringResource(R.string.learn_search))
                }
                item {
                    RimeHistoryImport { navigate(SettingsRoute.NativeDictionary(imported = true)) }
                }
                if (!learning) item { PageNote(stringResource(R.string.dictionary_learning_off)) }
                if (state.error || failed) item {
                    SettingsGroup {
                        NoteText(stringResource(R.string.lm_personal_failed))
                        SettingsAction(R.string.rime_retry, !state.busy) {
                            if (failed) {
                                failed = false
                                requested++
                            }
                            if (state.error) scope.launch { state.refresh() }
                        }
                    }
                }
                if (words.isEmpty() && !state.error && !failed) item {
                    if (view == null || more) PageProgress(stringResource(R.string.loading))
                    else PageNote(stringResource(if (query.isBlank()) R.string.lm_dictionary_empty
                        else R.string.rime_config_no_match))
                }
                if (view != null) {
                    items(words, key = { it.first }) { (id, text, uses) ->
                        val choice = view.decisions[id]?.choice ?: Choice.Normal
                        val open = expanded == id
                        val score = stringResource(R.string.lm_term_score, uses)
                        val status = when (choice) {
                            Choice.Pin -> stringResource(R.string.lm_pin)
                            Choice.Ignore -> stringResource(R.string.lm_ignore)
                            else -> null
                        }
                        FuyaoSettingsGroup("", Modifier.deleteRow(exits, id, privateContent = true)) {
                            FuyaoPreference(text,
                                summary = listOfNotNull(score, status).joinToString("   "),
                                trailing = { DisclosureArrow(open) },
                                onClick = { expanded = if (open) null else id })
                            DisclosureContent(open) {
                                Column(Modifier.selectableGroup()) {
                                    for ((mode, label) in listOf(Choice.Normal to R.string.automatic,
                                        Choice.Pin to R.string.lm_pin, Choice.Ignore to R.string.lm_ignore)) {
                                        FuyaoChoiceRow(stringResource(label), null, choice == mode, {
                                            if (choice != mode) state.perform { LocalLearning.choose(id, mode) }
                                        })
                                    }
                                }
                                SettingsAction(R.string.delete, !state.busy, destructive = true) { deleting = id }
                            }
                        }
                    }
                }
                if (view != null && more && !failed && words.isNotEmpty()) item {
                    LaunchedEffect(view, query, words.size) { requested++ }
                    PageProgress(stringResource(R.string.loading))
                }
            }
        }
        val id = deleting ?: return@WithHeader
        val term = words.firstOrNull { it.first == id }?.second ?: return@WithHeader
        FuyaoConfirmDialog(true, stringResource(R.string.lm_terms), term, stringResource(R.string.delete),
            stringResource(android.R.string.cancel), {
                deleting = null
                expanded = null
                exits.capture(id)
                state.perform { LocalLearning.choose(id, Choice.Delete) }
            }, { deleting = null })
    }
}
