// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsActionRow
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.keyboard.utils.dateTimeText
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A transient fit can explain why training was declined. Only the database owns saved versions. */
internal fun versionRows(saved: List<PersonalModel>, latest: PersonalModel?): List<PersonalModel> =
    if (latest != null && !latest.passed && saved.none { it.version == latest.version }) saved + latest else saved

@Composable
internal fun KeyboardPage.PersonalModelsPage() {
    val restoring by ModelPolicy.restoration.collectAsStateWithLifecycle()
    WithHeader(R.string.lm_versions) {
        if (restoring || KeyboardApplication.getInstance().isDirectBootMode) {
            SettingsScreen(privateContent = true) { PageNote(stringResource(R.string.dictionary_import_locked)) }
        } else PersonalVersions()
    }
}

/** Activation is independent for ranking and frequency parameters. Never key rows by time alone. */
internal class ModelVersionRow(
    val time: Long, val active: Boolean, val ranking: PersonalModel? = null,
    val nativeTerms: Int = 0, val rimeTerms: Int = 0
) {
    val key = if (ranking == null) "frequency:$time" else "ranking:$time"
    val editable get() = !active && ranking?.passed != false
}

internal fun modelRows(saved: List<PersonalModel>, latest: PersonalModel?, frequencies: List<FrequencyModel>) =
    (versionRows(saved,latest).map { ModelVersionRow(it.version,it.version == saved.firstOrNull()?.version,it) } +
        frequencies.mapIndexed { index, model ->
            ModelVersionRow(model.updated,index == 0,nativeTerms = model.native.terms,rimeTerms = model.rime.terms)
        }).sortedWith(compareByDescending<ModelVersionRow> { it.active }.thenByDescending { it.time })

@Composable
private fun PersonalVersions() {
    val training by PersonalTraining.state.collectAsStateWithLifecycle()
    val revision by LocalLearning.revision.collectAsStateWithLifecycle()
    val frequencyRevision by FrequencyModelStore.revision.collectAsStateWithLifecycle()
    var loaded by remember { mutableLongStateOf(-1L) }
    var loadedFrequency by remember { mutableLongStateOf(-1L) }
    var rows by remember { mutableStateOf(emptyList<ModelVersionRow>()) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRevision by rememberSaveable { mutableLongStateOf(-1L) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(revision,frequencyRevision,retry,training.result?.version) {
        failed = false
        try {
            rows = withContext(Dispatchers.IO) {
                modelRows(LocalLearning.modelVersions(),training.result,FrequencyModelStore.versions())
            }
            loaded = revision
            loadedFrequency = frequencyRevision
            if (rows.none { it.key == expanded }) expanded = null
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        }
    }

    val exits = rememberDeleteEffects(rows.map { it.key })
    val canEdit = !training.running && !editing && loaded == revision && loadedFrequency == frequencyRevision && !failed
    fun versionOf(row: ModelVersionRow) = if (row.ranking == null) loadedFrequency else loaded
    val target = rows.firstOrNull { it.key == pending && it.editable && pendingRevision == versionOf(it) }
    fun confirm(row: ModelVersionRow, remove: Boolean) {
        deleting = remove
        pendingRevision = versionOf(row)
        pending = row.key
    }
    LaunchedEffect(training.running,loaded,loadedFrequency,failed) {
        if (training.running || failed || loaded >= 0L && target == null) pending = null
    }
    FuyaoBackHandler(expanded != null && pending == null) { expanded = null }
    SettingsScreen(privateContent = true, viewPort = Modifier.deleteViewport(exits), progressiveEdge = true) {
        if (training.running) PageProgress(stringResource(R.string.personal_model_training))
        if (editError) PageNote(stringResource(R.string.personal_version_failed))
        when {
            failed -> SettingsGroup {
                NoteText(stringResource(R.string.lm_personal_failed))
                SettingsAction(R.string.rime_retry) { retry++ }
            }
            loaded < 0L -> PageProgress(stringResource(R.string.loading))
            rows.isEmpty() -> PageNote(stringResource(R.string.personal_no_versions))
            else -> SettingsGroup {
                for (row in rows) key(row.key) {
                    val status = when {
                        row.active -> R.string.personal_model_active
                        row.ranking?.passed == false -> R.string.lm_retained
                        else -> R.string.personal_model_saved
                    }
                    val kind = if (row.ranking == null) R.string.personal_frequency_model else R.string.personal_ranking_model
                    Column(Modifier.fillMaxWidth().deleteRow(exits,row.key,privateContent = true)) {
                        FuyaoPreference(dateTimeText(row.time), summary = stringResource(kind) + "  /  " + stringResource(status),
                            trailing = { DisclosureArrow(expanded == row.key) },
                            onClick = { expanded = if (expanded == row.key) null else row.key })
                        DisclosureContent(expanded == row.key) {
                            if (row.editable) SettingsActionRow {
                                FuyaoTonalButton(stringResource(R.string.personal_activate),
                                    { confirm(row,remove = false) }, Modifier.weight(1f), enabled = canEdit)
                                FuyaoOutlinedButton(stringResource(R.string.delete),
                                    { confirm(row,remove = true) }, Modifier.weight(1f), enabled = canEdit)
                            }
                            if (row.ranking == null) {
                                NoteText(stringResource(R.string.word_training_counts,row.nativeTerms,row.rimeTerms))
                            } else FuyaoValueTable(personalMetrics(row.ranking), Modifier.padding(
                                horizontal = AppUiTheme.spacing.contentInset, vertical = 8.dp))
                        }
                    }
                }
            }
        }
    }
    if (!canEdit || target == null) return
    val title = stringResource(if (deleting) R.string.delete else R.string.personal_activate)
    val message = stringResource(if (deleting) R.string.personal_delete_note else R.string.learn_switch_note)
    val kind = if (target.ranking == null) R.string.personal_frequency_model else R.string.personal_ranking_model
    FuyaoConfirmDialog(true, title, stringResource(kind) + "  " + dateTimeText(target.time) + "\n" + message,
        title, stringResource(android.R.string.cancel), {
            val remove = deleting
            val expected = pendingRevision
            pending = null
            editError = false
            editing = true
            if (remove) exits.capture(target.key)
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        when {
                            target.ranking == null -> LocalLearning.editFrequencyVersion(target.time,expected,remove)
                            remove -> LocalLearning.deleteVersion(target.time,expected)
                            else -> LocalLearning.selectVersion(target.time,expected)
                        }
                    }
                    expanded = null
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    if (remove) exits.cancel(target.key)
                    editError = true
                    retry++
                } finally { editing = false }
            }
        }, { pending = null })
}
