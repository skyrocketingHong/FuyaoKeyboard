// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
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
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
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
internal fun LearningSettings(local: Boolean, openBackup: () -> Unit) {
    val prefs = AppPrefs.getInstance().keyboard
    val revision by LocalLearning.revision.collectAsState()
    val training by PersonalTraining.state.collectAsState()
    val prefRevision = rememberPreferenceRevision(prefs)
    val learning = remember(prefRevision) { prefs.lmLearning.getValue() }
    val useHistory = remember(prefRevision) { prefs.lmHistory.getValue() }
    val auto = remember(prefRevision) { prefs.lmTrain.getValue() }
    val enabled = local && learning
    var panel by rememberSaveable { mutableIntStateOf(0) }
    var error by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val view by produceState<LearningView?>(null,revision) {
        value = withContext(Dispatchers.IO) { runCatching { LocalLearning.view() }.getOrNull() }
        if (value == null) error = true
    }
    fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = false
        scope.launch {
            try { withContext(Dispatchers.IO) { action() } }
            catch (_: Exception) { error = true }
            finally { busy = false }
        }
    }
    SettingsGroup {
        FuyaoSwitchPreference(stringResource(R.string.lm_learning),learning,prefs.lmLearning::setValue,
            summary=stringResource(R.string.lm_learning_note),enabled=local)
        FuyaoSwitchPreference(stringResource(R.string.lm_history),useHistory,prefs.lmHistory::setValue,enabled=enabled)
        if (useHistory) SettingsAction(R.string.lm_refresh, enabled && !busy) {
            perform { RimeRepository.refreshLearningHistory() }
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
            "RETAINED" -> R.string.lm_retained
            "ACTIVE" -> R.string.lm_done
            "STOPPED" -> R.string.lm_personal_stopped
            else -> R.string.lm_personal_failed
        }))
        if (error) NoteText(stringResource(R.string.lm_personal_failed))
    }
    SettingsGroup {
        val available = view != null && !busy
        for ((id, icon) in listOf(
            R.string.lm_overview to R.drawable.ic_ms_info,
            R.string.lm_records to R.drawable.ic_ms_history,
            R.string.lm_terms to R.drawable.ic_ms_format_list_bulleted,
            R.string.lm_versions to R.drawable.ic_ms_deployed_code
        )) {
            ModelAction(id, icon, available) { panel = id }
        }
        FuyaoNavigationPreference(stringResource(R.string.rime_backup_title), openBackup,
            materialIcon = ImageVector.vectorResource(R.drawable.ic_ms_sync))
    }
    val snapshot = view ?: return
    if (panel == 0) return
    val rows = remember(snapshot) { snapshot.receipts.filterNot { it.undo } }
    val title = stringResource(panel)
    fun dismiss() { panel = 0 }
    when (panel) {
        R.string.lm_terms -> Terms(snapshot, title, busy, ::dismiss) { id, choice ->
            perform { LocalLearning.choose(id,choice) }
        }
        R.string.lm_records -> {
            val days = remember(rows) { rows.groupingBy { it.date() }.eachCount().toSortedMap(reverseOrder()) }
            FuyaoValueSheet(true,::dismiss,title,days.map { ValueItem(it.key.toString(),it.value.toString()) }
                .ifEmpty { listOf(ValueItem(title,"0")) })
        }
        R.string.lm_versions -> {
            FuyaoDialog(show=true,onDismissRequest=::dismiss,title=title) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    val models = (listOfNotNull(training.result) + snapshot.versions).distinctBy { it.version }
                    if (models.isEmpty()) NoteText(stringResource(R.string.none))
                    models.forEach { model ->
                        if (model == snapshot.versions.firstOrNull()) NoteText(stringResource(R.string.lm_local))
                        if (!model.passed) NoteText(stringResource(R.string.lm_retained))
                        FuyaoValueTable(personalMetrics(model))
                    }
                    if (snapshot.versions.size > 1) SettingsAction(R.string.lm_personal_rollback,!busy && !training.running) {
                        perform { LocalLearning.rollback() }
                    }
                    FuyaoButton(stringResource(android.R.string.ok), ::dismiss, Modifier.fillMaxWidth())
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

@Composable
private fun Terms(view: LearningView, title: String, busy: Boolean, dismiss: () -> Unit, change: (String,Choice) -> Unit) {
    var selected by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    val words = remember(view) { view.terms.keys.sortedByDescending { view.counts[it] ?: 0 } }
    val pages = maxOf(1,(words.size + 19) / 20)
    val current = page.coerceAtMost(pages-1)
    val id = selected
    FuyaoDialog(show=true,onDismissRequest=dismiss,title=title) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            if (words.isEmpty()) NoteText(stringResource(R.string.none))
            for (word in words.drop(current*20).take(20)) {
                val mode = view.decisions[word]?.choice
                val status = when (mode) {
                    Choice.Pin -> stringResource(R.string.lm_pin)
                    Choice.Ignore -> stringResource(R.string.lm_ignore)
                    else -> ""
                }
                FuyaoPreference(view.terms.getValue(word),summary="${view.counts[word]}  $status",
                    onClick={ selected = if (id == word) null else word })
                if (id == word) {
                    for ((choice,label) in listOf(Choice.Pin to R.string.lm_pin,Choice.Ignore to R.string.lm_ignore)) {
                        FuyaoChoiceRow(title=stringResource(label),subtitle=null,selected=mode==choice,onSelect={
                            if (!busy) change(word,if (mode == choice) Choice.Normal else choice)
                        })
                    }
                    SettingsAction(R.string.delete, !busy, destructive = true) { confirm = true }
                }
            }
            if (pages>1) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                FuyaoTextButton(stringResource(R.string.lm_prev_page), { page = current-1 }, enabled=current>0)
                FuyaoText("${current+1} / $pages",Modifier.padding(AppUiTheme.spacing.contentInset))
                FuyaoTextButton(stringResource(R.string.lm_next_page), { page = current+1 }, enabled=current+1<pages)
            }
            FuyaoButton(stringResource(android.R.string.ok), dismiss, Modifier.fillMaxWidth())
        }
    }
    if (confirm && id != null) FuyaoConfirmDialog(true,title,view.terms[id].orEmpty(),stringResource(R.string.delete),
        stringResource(android.R.string.cancel),{ confirm=false; selected=null; change(id,Choice.Delete) },{ confirm=false })
}
