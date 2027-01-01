// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.utils.dateTimeText
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun Double.pretty() = "%.3f".format(this)
private fun ratio(a: Int, b: Int) = if (b == 0) "—" else "%.1f%%".format(100.0 * a / b)

@Composable
private fun personalMetrics(model: PersonalModel) = listOf(
    ValueItem(dateTimeText(model.version), model.version.toString()),
    ValueItem(stringResource(R.string.lm_metrics), "${model.samples} / ${model.validation} / ${model.millis} ms"),
    ValueItem(stringResource(R.string.learn_compare),if (model.correctAfter == null) "—" else
        "${model.correctBefore ?: 0} / ${model.correctAfter}"),
    ValueItem(stringResource(R.string.learn_features), model.features.toString()),
    ValueItem(stringResource(R.string.learn_model_hash), model.baseHash.take(16).ifEmpty { "—" }),
    ValueItem(stringResource(R.string.learn_vocab_hash), model.vocabularyHash.take(16).ifEmpty { "—" }),
    ValueItem(stringResource(R.string.lm_loss), "${model.before.pretty()} / ${model.after.pretty()}")
)

@Composable
internal fun TrainingSettings() {
    val prefs = AppPrefs.getInstance().keyboard
    val training by PersonalTraining.state.collectAsStateWithLifecycle()
    val restoring by ModelPolicy.restoration.collectAsStateWithLifecycle()
    rememberPreferenceRevision(prefs)
    val enabled = !restoring && ModelPolicy.training()
    var versions by rememberSaveable { mutableStateOf(false) }
    val state = rememberLearningState(inspect = versions)
    val busy = state.busy || restoring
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
                    R.string.learn_reset_model -> LocalLearning.resetModels()
                    R.string.learn_switch_version -> LocalLearning.selectVersion(version)
                }
            }
        }, { confirm = 0; restore = 0 })
    FuyaoSettingsGroup(stringResource(R.string.word_training)) {
        NoteText(stringResource(if (enabled) R.string.word_training_sources else R.string.profiles_learn_note))
        FuyaoSwitchPreference(stringResource(R.string.lm_incremental), prefs.lmTrain.getValue(),
            prefs.lmTrain::setValue, enabled = enabled)
        if (training.lastRun > 0L) {
            FuyaoPreference(stringResource(R.string.learn_last),
                summary = dateTimeText(training.lastRun))
            NoteText(stringResource(R.string.word_training_counts, training.nativeTerms, training.rimeTerms))
        }
        val running = training.running
        if (running) {
            FuyaoLinearProgress(Modifier.fillMaxWidth())
            NoteText(when (training.stage) {
                TrainingStage.Dictionary -> stringResource(R.string.word_training_from_dictionary) +
                    if (training.progress in 1..99) " ${training.progress}%" else ""
                TrainingStage.WaitingForRime -> stringResource(R.string.word_training_waiting)
                TrainingStage.Rime -> stringResource(R.string.word_training_from_rime)
            })
        }
        SettingsAction(
            if (running) R.string.lm_stop_test else R.string.lm_train,
            enabled = running || (enabled && !busy)
        ) {
            if (running) PersonalTraining.stop() else PersonalTraining.start()
        }
        if (training.message.isNotEmpty()) NoteText(stringResource(when (training.message) {
            "INSUFFICIENT" -> R.string.word_training_empty
            "UNCHANGED" -> R.string.sync_no_changes
            "BUSY" -> R.string.word_training_busy
            "NATIVE_ONLY" -> R.string.word_training_native
            "RIME_ONLY" -> R.string.word_training_rime
            "MIGRATION_FAILED" -> R.string.word_training_migration_failed
            "RIME_UNAVAILABLE" -> R.string.word_training_unavailable
            "FREQUENCY" -> R.string.word_training_frequency
            "ROLLED_BACK" -> R.string.lm_auto_rollback
            "RETAINED" -> R.string.lm_retained
            "ACTIVE" -> R.string.lm_done
            "STOPPED" -> R.string.lm_personal_stopped
            else -> R.string.lm_personal_failed
        }))
        if (state.error) NoteText(stringResource(R.string.lm_personal_failed))
    }
    SettingsGroup {
        ModelAction(R.string.lm_versions, R.drawable.ic_ms_deployed_code, !busy) { versions = true }
        SettingsAction(R.string.learn_reset_model, !busy && !training.running, destructive = true) {
            confirm = R.string.learn_reset_model
        }
    }
    if (!versions) return
    val title = stringResource(R.string.lm_versions)
    fun dismiss() { versions = false }
    FuyaoScrollableSheet(true, ::dismiss, title) { padding ->
        val scroll = rememberScrollState()
        Column(Modifier.fillMaxWidth().FuyaoScrollEdge(padding.calculateTopPadding(), scroll)
            .verticalScroll(scroll).padding(padding)
            .padding(horizontal = AppUiTheme.spacing.contentInset, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val snapshot = state.view
            if (snapshot == null) {
                NoteText(stringResource(if (state.error) R.string.lm_personal_failed else R.string.loading))
                return@Column
            }
            val models = (listOfNotNull(training.result) + snapshot.versions).distinctBy { it.version }
            if (models.isEmpty()) NoteText(stringResource(R.string.none))
            models.forEach { model ->
                if (model.version == snapshot.versions.firstOrNull()?.version) NoteText(stringResource(R.string.lm_local))
                if (!model.passed) NoteText(stringResource(R.string.lm_retained))
                FuyaoValueTable(personalMetrics(model))
                if (snapshot.versions.drop(1).any { it.version == model.version }) {
                    SettingsAction(R.string.learn_switch_version, !busy && !training.running) {
                        restore = model.version
                        versions = false
                        confirm = R.string.learn_switch_version
                    }
                }
            }
        }
    }
}

@Composable
internal fun KeyLearningSettings() {
    val prefs = AppPrefs.getInstance().keyboard
    rememberPreferenceRevision(prefs)
    val state = rememberLearningState(inspect = false)
    var reset by rememberSaveable { mutableStateOf(false) }
    SettingsGroup {
        FuyaoSwitchPreference(stringResource(R.string.learn_keys), prefs.lmKeyLearning.getValue(),
            prefs.lmKeyLearning::setValue, summary = stringResource(R.string.learn_keys_note),
            enabled = prefs.lmLearning.getValue())
        SettingsAction(R.string.learn_reset_keys, !state.busy, destructive = true) { reset = true }
        if (state.error) NoteText(stringResource(R.string.lm_personal_failed))
    }
    if (reset) FuyaoConfirmDialog(true, stringResource(R.string.learn_reset_keys), stringResource(R.string.lm_confirm),
        stringResource(R.string.reset), stringResource(android.R.string.cancel), {
            reset = false
            state.perform { KeyLearning.clear() }
        }, { reset = false })
}

@Composable
internal fun LearningSettings() {
    val prefs = AppPrefs.getInstance().keyboard
    rememberPreferenceRevision(prefs)
    val enabled = prefs.lmLearning.getValue()
    val memory = enabled && prefs.lmMemory.getValue()
    val associations = memory && prefs.lmAssociation.getValue()
    var overview by rememberSaveable { mutableStateOf(false) }
    var clearLinks by rememberSaveable { mutableStateOf(false) }
    val state = rememberLearningState(inspect = overview)
    SettingsGroup {
        FuyaoSwitchPreference(stringResource(R.string.lm_learning), enabled, prefs.lmLearning::setValue,
            summary = stringResource(R.string.lm_learning_note))
        FuyaoSwitchPreference(stringResource(R.string.word_history), prefs.lmMemory.getValue(),
            prefs.lmMemory::setValue, enabled = enabled)
        FuyaoSwitchPreference(stringResource(R.string.learn_association), prefs.lmAssociation.getValue(),
            prefs.lmAssociation::setValue, enabled = memory)
        FuyaoSwitchPreference(stringResource(R.string.learn_sentence), prefs.lmSentenceLearning.getValue(),
            prefs.lmSentenceLearning::setValue, summary = stringResource(R.string.learn_sentence_note),
            enabled = associations)
        FuyaoSwitchPreference(stringResource(R.string.word_create), prefs.lmAutoWords.getValue(),
            prefs.lmAutoWords::setValue, enabled = associations && prefs.lmSentenceLearning.getValue())
        FuyaoSwitchPreference(stringResource(R.string.learn_special), prefs.lmSpecial.getValue(),
            prefs.lmSpecial::setValue, summary = stringResource(R.string.learn_special_note), enabled = memory)
        FuyaoSwitchPreference(stringResource(R.string.learn_recall), prefs.lmRecall.getValue(),
            prefs.lmRecall::setValue, enabled = enabled)
    }
    SettingsGroup {
        FuyaoPreference(stringResource(R.string.lm_overview),
            trailing = { DisclosureArrow(overview) }, onClick = { overview = !overview })
        if (overview) {
            val snapshot = state.view
            if (snapshot != null) LearningOverview(snapshot)
            else if (!state.error) NoteText(stringResource(R.string.loading))
        }
        SettingsAction(R.string.learn_reset_links, !state.busy, destructive = true) { clearLinks = true }
        if (state.error) NoteText(stringResource(R.string.lm_personal_failed))
    }
    if (clearLinks) FuyaoConfirmDialog(true, stringResource(R.string.learn_reset_links),
        stringResource(R.string.word_clear_links), stringResource(R.string.delete), stringResource(android.R.string.cancel),
        { clearLinks = false; state.perform { LocalLearning.clearAssociations() } }, { clearLinks = false })
}

@Composable
private fun LearningOverview(snapshot: LearningView) {
    val rows = remember(snapshot) { effectiveReceipts(snapshot.receipts) }
    val raw = remember(snapshot) { snapshot.receipts.count { !it.undo && !it.derived && it.retained == null } }
    val recalled = remember(rows) { rows.filter { it.personalOffered } }
    val sent = remember(snapshot) { snapshot.receipts.count { it.retained != null } }
    val selected = remember(rows) { rows.filter { it.position > 0 } }
    val offered = remember(rows) { rows.filter { it.offered } }
    val today = LocalDate.now()
    val days = remember(rows, today) {
        val zone = ZoneId.systemDefault()
        val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        listOf(1L, 7L, 30L).joinToString(" / ") { n ->
            val start = today.minusDays(n - 1L).atStartOfDay(zone).toInstant().toEpochMilli()
            rows.count { it.time in start until end }.toString()
        }
    }
    FuyaoValueTable(listOf(
        ValueItem(stringResource(R.string.lm_days),days),
        ValueItem(stringResource(R.string.learn_counts), listOf(raw,rows.size,snapshot.lifetime).joinToString(" / ")),
        ValueItem(stringResource(R.string.learn_pairs),snapshot.pairs.toString()),
        ValueItem(stringResource(R.string.learn_positive), listOf(selected.count { it.position == 1 },sent).joinToString(" / ")),
        ValueItem(stringResource(R.string.learn_new),snapshot.added.toString()),
        ValueItem(stringResource(R.string.learn_recalled),recalled.size.toString() + " / " +
            ratio(recalled.count { it.personalPicked },recalled.size)),
        ValueItem(stringResource(R.string.lm_terms),snapshot.termCount.toString()),
        ValueItem(stringResource(R.string.learn_links),snapshot.links.toString()),
        ValueItem(stringResource(R.string.lm_hits),ratio(rows.count { it.hit },rows.size)),
        ValueItem(stringResource(R.string.lm_first),ratio(selected.count { it.position==1 },selected.size)),
        ValueItem(stringResource(R.string.lm_position),if (selected.isEmpty()) "—" else selected.map { it.position }.average().pretty()),
        ValueItem(stringResource(R.string.lm_corrections),ratio(offered.count { it.accepted },offered.size)),
        ValueItem(stringResource(R.string.lm_undo),snapshot.receipts.count { it.undo }.toString()),
        ValueItem(stringResource(R.string.lm_learning),Formatter.formatFileSize(LocalContext.current,snapshot.bytes))
    ))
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
private fun rememberLearningState(inspect: Boolean): LearningState {
    val scope = rememberCoroutineScope()
    val state = remember(scope, inspect) { LearningState(scope) }
    if (inspect) {
        val revision by LocalLearning.revision.collectAsStateWithLifecycle()
        LaunchedEffect(revision) { state.refresh() }
    }
    return state
}
