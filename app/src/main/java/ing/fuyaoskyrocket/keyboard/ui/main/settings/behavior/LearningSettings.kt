// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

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
import ing.fuyaoskyrocket.keyboard.input.privatePageEdge
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.ProgressRow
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
import kotlinx.coroutines.withContext

private fun Double.pretty() = "%.3f".format(this)
private fun ratio(a: Int, b: Int) = if (b == 0) "—" else "%.1f%%".format(100.0 * a / b)
private fun Receipt.date() = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()

@Composable
private fun personalMetrics(model: PersonalModel) = listOf(
    ValueItem(DateFormat.getDateTimeInstance().format(Date(model.version)), model.version.toString()),
    ValueItem(stringResource(R.string.lm_metrics), "${model.samples} / ${model.validation} / ${model.millis} ms"),
    ValueItem(stringResource(R.string.lm_loss), "${model.before.pretty()} / ${model.after.pretty()}")
)

@Composable
internal fun LearningSettings(local: Boolean, open: (SettingsRoute) -> Unit) {
    val prefs = AppPrefs.getInstance().keyboard
    val training by PersonalTraining.state.collectAsState()
    val prefRevision = rememberPreferenceRevision(prefs)
    val learning = remember(prefRevision) { prefs.lmLearning.getValue() }
    val useHistory = remember(prefRevision) { prefs.lmHistory.getValue() }
    val auto = remember(prefRevision) { prefs.lmTrain.getValue() }
    val enabled = local && learning
    var panel by rememberSaveable { mutableIntStateOf(0) }
    val state = rememberLearningState()
    val busy = state.busy
    SettingsGroup {
        FuyaoSwitchPreference(stringResource(R.string.lm_learning),learning,prefs.lmLearning::setValue,
            summary=stringResource(R.string.lm_learning_note),enabled=local)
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
            summary = state.view?.let { stringResource(R.string.lm_term_count, it.terms.size) },
            materialIcon = ImageVector.vectorResource(R.drawable.ic_ms_format_list_bulleted))
        FuyaoNavigationPreference(stringResource(R.string.rime_backup_title), { open(SettingsRoute.RimeBackup) },
            materialIcon = ImageVector.vectorResource(R.drawable.ic_ms_sync))
    }
    val snapshot = state.view ?: return
    if (panel == 0) return
    val rows = remember(snapshot) { snapshot.receipts.filterNot { it.undo } }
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
                    }
                    if (snapshot.versions.size > 1) SettingsAction(R.string.lm_personal_rollback,!busy && !training.running) {
                        state.perform { LocalLearning.rollback() }
                    }
                }
            }
        }
        else -> {
            val today = LocalDate.now()
            val selected = rows.filter { it.position > 0 }
            val offered = rows.filter { it.offered }
            val days = listOf(1L,7L,30L).joinToString(" / ") { n ->
                rows.count { it.date() > today.minusDays(n) && it.date() <= today }.toString()
            }
            FuyaoValueSheet(true,::dismiss,title,listOf(
                ValueItem(stringResource(R.string.lm_days),days),
                ValueItem(stringResource(R.string.lm_terms),snapshot.terms.size.toString()),
                ValueItem(stringResource(R.string.lm_history),snapshot.history.toString()),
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
        view = withContext(Dispatchers.IO) { runCatching { LocalLearning.view() }.getOrNull() }
        error = view == null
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

class PersonalDictionaryFragment : ComposeFragment(R.string.lm_terms) {
    @Composable override fun Content() {
        val state = rememberLearningState()
        val view = state.view
        val words = remember(view) {
            view?.terms?.keys?.sortedByDescending { view.counts[it] ?: 0 }.orEmpty()
        }
        val list = rememberLazyListState()
        var expanded by rememberSaveable { mutableStateOf<String?>(null) }
        var deleting by rememberSaveable { mutableStateOf<String?>(null) }
        FuyaoBackHandler(expanded != null && deleting == null) { expanded = null }
        SettingsScaffold(scrollState = list, allowSampling = false) { padding ->
            val edge = Modifier.privatePageEdge(padding.calculateTopPadding()) {
                if (list.firstVisibleItemIndex > 0) Float.MAX_VALUE else list.firstVisibleItemScrollOffset.toFloat()
            }
            FuyaoLazyPage(modifier = edge, state = list, padding = padding, safe = false) {
                if (state.error) item { NoteText(stringResource(R.string.lm_personal_failed)) }
                if (view == null) {
                    if (!state.error) item { ProgressRow(stringResource(R.string.loading)) }
                } else if (words.isEmpty()) {
                    item { NoteText(stringResource(R.string.lm_dictionary_empty)) }
                } else {
                    items(words, key = { it }) { id ->
                        val choice = view.decisions[id]?.choice ?: Choice.Normal
                        val open = expanded == id
                        val score = stringResource(R.string.lm_term_score, view.counts.getValue(id))
                        val status = when (choice) {
                            Choice.Pin -> stringResource(R.string.lm_pin)
                            Choice.Ignore -> stringResource(R.string.lm_ignore)
                            else -> null
                        }
                        SettingsGroup {
                            FuyaoPreference(view.terms.getValue(id),
                                summary = listOfNotNull(score, status).joinToString("   "),
                                trailing = {
                                    val icon = if (open) R.drawable.ic_ms_expand_less else R.drawable.ic_ms_expand_more
                                    FuyaoIcon(ImageVector.vectorResource(icon), null, Modifier.size(24.dp))
                                },
                                onClick = { expanded = if (open) null else id })
                            if (open) {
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
            }
        }
        val id = deleting ?: return
        val term = view?.terms?.get(id) ?: return
        FuyaoConfirmDialog(true, stringResource(R.string.lm_terms), term, stringResource(R.string.delete),
            stringResource(android.R.string.cancel), {
                deleting = null
                expanded = null
                state.perform { LocalLearning.choose(id, Choice.Delete) }
            }, { deleting = null })
    }
}
