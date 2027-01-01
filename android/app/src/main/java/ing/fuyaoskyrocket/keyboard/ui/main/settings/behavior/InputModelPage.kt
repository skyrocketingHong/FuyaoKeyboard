// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import android.text.format.Formatter
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.profiles.InstalledModelsNote
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal class InputModelTools : ViewModel() {
    var message by mutableIntStateOf(0)
        private set
    var imported by mutableStateOf<ModelImportReceipt?>(null)
        private set
    val results = MutableStateFlow<Benchmark?>(null)
    var testNotice by mutableIntStateOf(0)
        private set
    private var benchmarkJob by mutableStateOf<Job?>(null)
    val testing get() = benchmarkJob != null
    var stopping by mutableStateOf(false)
        private set
    val free get() = message != R.string.lm_busy && !testing

    init { run(false) { TextModels.inspect() } }

    fun test(model: ModelDetails) {
        if (testing) {
            stopping = true
            benchmarkJob?.cancel()
            return
        }
        if (!free) return
        message = 0
        testNotice = 0
        results.value = Benchmark(model)
        benchmarkJob = viewModelScope.launch {
            try {
                TextModels.benchmark(model) { results.value = it }
            } catch (cancel: CancellationException) {
                testNotice = R.string.lm_stopped
                throw cancel
            } catch (_: Exception) {
                testNotice = R.string.lm_test_failed
            } finally {
                results.value = results.value?.copy(current = null)
                stopping = false
                benchmarkJob = null
            }
        }
    }

    fun install(tune: Boolean = true, action: suspend () -> ModelImportReceipt?) {
        run(tune = tune) { imported = action() }
    }

    fun run(report: Boolean = true, tune: Boolean = false, action: suspend () -> Unit) {
        if (!free) return
        imported = null
        message = R.string.lm_busy
        viewModelScope.launch {
            val priorKnowledge = TextModels.knowledgeStatus.value
            message = try {
                action()
                if (report && imported == null) R.string.lm_done else 0
            } catch (cancel: CancellationException) {
                message = 0
                throw cancel
            } catch (error: ModelImportFailure) {
                when (error.problem) {
                    ImportProblem.BetaRequired -> R.string.lm_import_beta_required
                    ImportProblem.Incompatible -> R.string.lm_import_incompatible
                    ImportProblem.Damaged -> R.string.lm_import_damaged
                    ImportProblem.Access -> R.string.lm_import_access
                    ImportProblem.Trial -> R.string.lm_import_trial
                    ImportProblem.Dictionary -> R.string.lm_import_dictionary
                }
            } catch (_: Exception) {
                if (report) R.string.lm_error else R.string.lm_test_failed
            }
            val status = TextModels.status.value
            if (tune && imported?.selected != false && priorKnowledge === TextModels.knowledgeStatus.value &&
                message in listOf(0, R.string.lm_done) && status.fastest == null &&
                AppPrefs.getInstance().keyboard.lmDevice.getValue() == ModelDevice.Auto) {
                status.details?.takeIf { it.int8 }?.let(::test)
            }
        }
    }
}

/** Keep the import receipt visible while an automatic hardware benchmark runs. */
@Composable
internal fun ModelImportFeedback(tools: InputModelTools) {
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    val receipt = tools.imported
    if (receipt != null) {
        val choice = receipt.choice
        val version = choice.version.ifEmpty { choice.id.take(12) }
        val label = if (choice.debug) stringResource(R.string.lm_debug_step, version, choice.step) else version
        val success = stringResource(when {
            choice.preview -> R.string.lm_imported_preview
            choice.debug -> R.string.lm_imported_debug
            else -> R.string.lm_imported
        }, label)
        val usage = stringResource(if (receipt.enabled) R.string.lm_import_selected else R.string.lm_import_select)
        PageNote("$success\n$usage", live)
    } else if (tools.message != 0) {
        if (tools.free) PageNote(stringResource(tools.message), live)
        else PageProgress(stringResource(tools.message), live)
    }
}

@Composable
internal fun KeyboardPage.InputModelPage() {
    val tools = viewModel<InputModelTools>()

    WithHeader(R.string.lm_mode) {
        val prefs = AppPrefs.getInstance().keyboard
        val revision = rememberPreferenceRevision(prefs)
        val preferred = remember(revision) { prefs.lmDevice.getValue() }
        val status by TextModels.status.collectAsState()
        val knowledge by TextModels.knowledgeStatus.collectAsState()
        val lastAccess by lastModelAccess.collectAsState()
        var confirm by rememberSaveable { mutableIntStateOf(0) }
        var network by rememberSaveable { mutableStateOf(false) }
        var details by rememberSaveable { mutableStateOf(false) }
        val directory = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) tools.install { TextModels.importFrom(uri, true) }
        }
        val archive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) tools.install { TextModels.importFrom(uri, false) }
        }
        val info = status.details
        SettingsScreen {
            ProfileModelStatus()
            SectionHeader(stringResource(R.string.lm_files)) {
                if (info != null || status.failed) DeleteButton(R.string.lm_delete, tools.free) {
                    confirm = R.string.lm_delete
                }
            }
            SettingsGroup {
                InstalledModelsNote()
                if (info != null) {
                    FuyaoPreference(
                        title = info.displayName,
                        summary = "${Formatter.formatFileSize(LocalContext.current, info.bytes)}   ${info.sha256.take(12)}",
                        leading = { ModelIcon(R.drawable.ic_ms_deployed_code) },
                        trailing = { AppSymbolIcon(AppSymbol.Info, stringResource(R.string.lm_details)) },
                        onClick = { details = true }
                    )
                } else {
                    FuyaoPreference(stringResource(R.string.lm_absent), summary = stringResource(R.string.lm_note),
                        leading = { ModelIcon(R.drawable.ic_ms_deployed_code) })
                }
                if (info?.unified == true) {
                    NoteText(stringResource(R.string.lm_terms_version, info.resourceVersion))
                    if (info.priorResources) ModelAction(R.string.lm_terms_restore, R.drawable.ic_ms_undo, tools.free) {
                        tools.run { TextModels.rollbackTerms() }
                    }
                }
                knowledge?.let { snapshot ->
                    NoteText(stringResource(R.string.lm_knowledge_version, snapshot.lexicon.version))
                    if (snapshot.rollback) ModelAction(R.string.lm_knowledge_restore, R.drawable.ic_ms_undo, tools.free) {
                        tools.run { TextModels.rollbackKnowledge() }
                    }
                }
                if (info != null && !info.declaredHans) {
                    val key = "legacy:" + info.sha256
                    FuyaoSwitchPreference(stringResource(R.string.lm_bind_hans), TextModels.matchesLanguage(info), { on ->
                        val values = prefs.modelExclusions.getValue().toMutableMap()
                        if (on) values[key] = "zh-Hans" else values.remove(key)
                        prefs.modelExclusions.setValue(values)
                    })
                }
                if (status.failed) NoteText(stringResource(R.string.profiles_model_failed))
                if (status.previous) ModelAction(R.string.lm_rollback, R.drawable.ic_ms_history, tools.free) {
                    tools.run(tune = true) { TextModels.rollback() }
                }
                ModelAction(R.string.lm_folder, R.drawable.ic_ms_folder, tools.free) { directory.launch(null) }
                ModelAction(R.string.lm_network, R.drawable.ic_ms_link, tools.free) { network = true }
            }
            val inset = AppUiTheme.spacing.paneOuterInset.coerceAtLeast(12.dp)
            FuyaoButton(stringResource(R.string.lm_zip),
                { archive.launch(arrayOf("application/zip", "application/octet-stream")) },
                Modifier.fillMaxWidth().padding(horizontal = inset).padding(bottom = 8.dp), enabled = tools.free)
            ModelImportFeedback(tools)
            if (tools.imported?.enabled == false) SettingsGroup {
                SettingsDestination(R.string.profiles_title, enabled = tools.free) { navigate(SettingsRoute.Profiles) }
            }

            DeviceSettings(status, tools, preferred)
            if (info != null) HardwareTest(info, tools, status.fastest)
            with(prefs) {
                Group(R.string.lm_suggestions, lmContext, lmCursor, lmRight, lmSentences, lmPhrases)
                SectionHeader(stringResource(R.string.lm_privacy)) {
                    DeleteButton(R.string.lm_clear, tools.free) { confirm = R.string.lm_clear }
                }
                LearningSettings { navigate(it) }
            }
            SettingsGroup {
                SettingsDestination(R.string.export_user_data, enabled = tools.free) {
                    navigate(SettingsRoute.Backup(SettingsRoute.BackupSource.Input))
                }
            }
            lastAccess?.let { access ->
                val label = when (access) {
                    ModelAccess.Context -> R.string.lm_full_access
                    ModelAccess.CommitOnly -> R.string.lm_commit_access
                    ModelAccess.PredictionOnly -> R.string.lm_prediction_only
                    ModelAccess.Blocked -> R.string.lm_private_field
                }
                SettingsGroup {
                    FuyaoPreference(stringResource(R.string.lm_last_field), summary = stringResource(label),
                        leading = { AppSymbolIcon(AppSymbol.Info, null) })
                }
            }
        }
        if (details && info != null) ModelDetailsSheet(info) { details = false }
        DownloadModelDialog(network, { network = false }) { url, hash ->
            network = false
            tools.install { TextModels.download(url, hash) }
        }
        if (confirm != 0) FuyaoConfirmDialog(true, stringResource(confirm), stringResource(R.string.lm_confirm),
            stringResource(R.string.delete), stringResource(android.R.string.cancel), {
                val deleting = confirm == R.string.lm_delete
                confirm = 0
                tools.run {
                    if (deleting) {
                        TextModels.remove()
                    } else {
                        LocalLearning.clear()
                        KeyLearning.clear()
                    }
                }
            }, { confirm = 0 })
    }
}

@Composable
private fun ModelIcon(@DrawableRes id: Int, selected: Boolean = false) {
    FuyaoIcon(ImageVector.vectorResource(id), null, Modifier.size(24.dp),
        tint = if (selected) AppUiTheme.palette.onSelected else AppUiTheme.palette.foreground)
}

@Composable
internal fun ModelAction(label: Int, @DrawableRes icon: Int, enabled: Boolean, action: () -> Unit) {
    val color = if (enabled) AppUiTheme.palette.foreground else AppUiTheme.palette.muted
    FuyaoPreference(
        title = stringResource(label),
        modifier = Modifier.semantics {
            role = Role.Button
            if (!enabled) disabled()
        },
        titleColor = color,
        leading = { FuyaoIcon(ImageVector.vectorResource(icon), null, Modifier.size(24.dp), tint = color) },
        onClick = action.takeIf { enabled }
    )
}

@Composable
private fun ModelDetailsSheet(info: ModelDetails, dismiss: () -> Unit) {
    val context = LocalContext.current
    FuyaoValueSheet(true, dismiss, stringResource(R.string.lm_details), listOf(
        ValueItem("FuyaoKeyboardLM", info.displayName.removePrefix("FuyaoKeyboardLM ")),
        ValueItem(stringResource(R.string.lm_weights), Formatter.formatFileSize(LocalContext.current, info.bytes)),
        ValueItem(stringResource(R.string.lm_layers_width), "${info.layers} × ${info.width}"),
        ValueItem(stringResource(R.string.lm_vocab), info.vocabulary.toString()),
        ValueItem(stringResource(R.string.lm_length), info.length.toString()),
        ValueItem(if (info.specialized) "manifest.json SHA-256" else "SHA-256", info.sha256, fullWidth = true)
    ) + info.devices.map { (device, variant) ->
        val name = device.name.uppercase() + if (device == ModelDevice.Gpu) " FP16" else " INT8"
        ValueItem("$name   ${Formatter.formatFileSize(context, variant.bytes)}", variant.sha256, fullWidth = true)
    })
}

@Composable
private fun DeviceSettings(status: ModelStatus, tools: InputModelTools, preferred: ModelDevice) {
    val executed = status.execution?.takeIf { it.preferred == preferred }
    FuyaoSettingsGroup(stringResource(R.string.lm_inference)) {
        if (tools.free) {
            FuyaoChoicePreference(
                title = stringResource(R.string.lm_backend),
                selected = preferred,
                options = ModelDevice.entries.map { device ->
                    val hint = when (device) {
                        ModelDevice.Auto -> R.string.lm_auto_hint
                        ModelDevice.Gpu -> if (status.details?.specialized == true) R.string.lm_vulkan_model else R.string.lm_gpu_hint
                        ModelDevice.Npu -> if (status.details?.specialized == true) R.string.lm_htp_model else R.string.lm_npu_hint
                        ModelDevice.Cpu -> R.string.lm_cpu_hint
                    }
                    AppPreferenceOption(device, stringResource(device.stringRes), stringResource(hint))
                },
                onSelected = { device, _ ->
                    if (preferred != device) tools.run(false, tune = device == ModelDevice.Auto) { TextModels.verify(device) }
                },
                materialIcon = ImageVector.vectorResource(R.drawable.ic_ms_tune)
            )
        } else {
            FuyaoPreference(stringResource(R.string.lm_backend), summary = stringResource(preferred.stringRes),
                leading = { ModelIcon(R.drawable.ic_ms_tune) })
        }
        if (status.details != null) {
            val subtitle = buildList {
                if (executed == null) {
                    if (status.failures.isEmpty()) add(stringResource(R.string.lm_not_tested))
                    status.failures.forEach { add("${it.backend.display}  ${it.code}") }
                } else {
                    val actual = executed.backend.display
                    add("$actual  ${executed.driver}")
                    if (preferred != ModelDevice.Cpu && !status.details.int8) add(stringResource(R.string.lm_fp32))
                    else if (if (preferred == ModelDevice.Auto) executed.errors.isNotEmpty() else executed.actual != preferred) {
                        add(stringResource(R.string.lm_fallback, actual))
                    }
                    when (executed.graphStatus) {
                        "CACHE_HIT" -> add(stringResource(R.string.lm_cache_hit))
                        "CACHE_SAVED" -> add(stringResource(R.string.lm_cache_saved))
                        "CACHE_SKIPPED" -> add(stringResource(R.string.lm_cache_skipped))
                    }
                    executed.errors.forEach { add("${it.backend.display}  ${it.code}") }
                }
            }.joinToString("\n")
            FuyaoPreference(stringResource(R.string.lm_verified), summary = subtitle,
                leading = { ModelIcon(R.drawable.ic_ms_deployed_code_update) },
                trailing = {
                    FuyaoIconButton(onClick = { tools.run(false, tune = true) { TextModels.verify() } },
                        enabled = tools.free, modifier = Modifier.size(48.dp)) {
                        AppSymbolIcon(AppSymbol.Refresh, stringResource(R.string.lm_verify))
                    }
                })
            if (status.details.int8 && status.fastest == null && preferred == ModelDevice.Auto && !tools.testing) {
                NoteText(stringResource(R.string.lm_unmeasured))
            }
        }
    }
}

@Composable
private fun HardwareTest(info: ModelDetails, tools: InputModelTools, fastest: DeviceTiming?) {
    val latest by tools.results.collectAsState()
    val state = latest?.takeIf { it.model == info }
    val results = state?.results.orEmpty()
    val action = when {
        tools.stopping -> R.string.lm_stopping
        tools.testing -> R.string.lm_stop_test
        results.isNotEmpty() || fastest != null -> R.string.lm_test_again
        else -> R.string.lm_test_start
    }
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    FuyaoSettingsGroup(stringResource(R.string.lm_benchmark)) {
        Column(Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FuyaoText(stringResource(R.string.lm_test_hint, minOf(16, info.length), WARMUP_RUNS, TIMED_RUNS),
                style = AppUiTheme.textStyles.body, color = AppUiTheme.palette.muted)
            FuyaoTonalButton(stringResource(action), { tools.test(info) }, Modifier.fillMaxWidth(),
                enabled = (tools.free || tools.testing) && !tools.stopping)
            if (tools.testing && state != null) {
                val device = state.current?.name?.uppercase()
                val line = when {
                    tools.stopping -> stringResource(R.string.lm_stopping)
                    device == null -> stringResource(R.string.lm_busy)
                    state.completed == 0 -> stringResource(R.string.lm_test_preparing, device)
                    else -> "$device   ${state.completed} / ${state.total}"
                }
                FuyaoText(line, style = AppUiTheme.textStyles.itemTitle)
                val finished = results.size + state.completed.toFloat() / state.total
                TransferProgressBar(finished / Benchmark.devices.size)
            } else if (state != null && tools.testNotice != 0) {
                FuyaoText(stringResource(tools.testNotice), live)
            }
        }
        if (fastest != null && !tools.testing && (state == null || tools.testNotice == 0)) {
            val summary = if (state != null) null else listOf(
                stringResource(R.string.lm_median) + " / P95",
                stringResource(R.string.lm_test_predict) + "  " + fastest.next.display,
                stringResource(R.string.lm_test_rank) + "  " + fastest.rank.display
            ).joinToString("\n")
            FuyaoPreference(stringResource(R.string.lm_fastest, fastest.backend.display), live, summary,
                leading = { AppSymbolIcon(AppSymbol.Check, null) })
        }
        val measured = results.filterIsInstance<Measurement.Timed>()
        if (measured.isNotEmpty()) {
            LatencyChart(stringResource(R.string.lm_test_predict), measured) { it.next }
            LatencyChart(stringResource(R.string.lm_test_rank), measured) { it.rank }
        }
        for (result in results) {
            val label = result.device.name.uppercase() + when {
                !info.specialized -> ""
                result.device == ModelDevice.Gpu -> " FP16"
                else -> " INT8"
            }
            when (result) {
                is Measurement.Unavailable -> FuyaoInfoRow(
                    "$label   " + stringResource(R.string.lm_test_unavailable), result.reason)
                is Measurement.Timed -> {
                    val run = result.execution
                    val ready = stringResource(R.string.lm_test_ready, milliseconds(run.readyNanos))
                    val details = listOf(run.driver) + run.errors.map { "${it.backend.display}  ${it.code}" }
                    FuyaoInfoRow("$label   $ready", details.joinToString("\n"))
                }
            }
        }
    }
}

@Composable
private fun LatencyChart(title: String, results: List<Measurement.Timed>, latency: (Measurement.Timed) -> Latency) {
    val palette = AppUiTheme.palette
    val styles = AppUiTheme.textStyles
    val shape = AppUiTheme.shapes.row.roundedShape()
    val maximum = results.maxOf { latency(it).p95 }.coerceAtLeast(1L)
    val number = styles.metadata.copy(fontFamily = FontFamily.Monospace)
    SelectionContainer(Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                FuyaoText(title, Modifier.weight(1f), style = styles.itemTitle)
                FuyaoText(stringResource(R.string.lm_median), Modifier.weight(1f),
                    style = styles.label, color = palette.muted, textAlign = TextAlign.End)
                FuyaoText("P95", Modifier.weight(1f), style = styles.label, color = palette.muted, textAlign = TextAlign.End)
            }
            for (result in results) {
                val time = latency(result)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                        verticalAlignment = Alignment.CenterVertically) {
                        FuyaoText(result.device.name.uppercase(), Modifier.weight(1f), style = styles.body)
                        FuyaoText(milliseconds(time.median), Modifier.weight(1f), style = number, textAlign = TextAlign.End)
                        FuyaoText(milliseconds(time.p95), Modifier.weight(1f), style = number, textAlign = TextAlign.End)
                    }
                    Box(Modifier.fillMaxWidth().height(6.dp).background(palette.divider, shape)) {
                        Spacer(Modifier.fillMaxHeight().fillMaxWidth(time.p95.toFloat() / maximum)
                            .background(palette.accent.copy(alpha = .35f), shape))
                        Spacer(Modifier.fillMaxHeight().fillMaxWidth(time.median.toFloat() / maximum)
                            .background(palette.accent, shape))
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadModelDialog(show: Boolean, dismiss: () -> Unit, submit: (String, String) -> Unit) {
    var address by rememberSaveable { mutableStateOf("") }
    var checksum by rememberSaveable { mutableStateOf("") }
    FuyaoDialog(show = show, onDismissRequest = dismiss, title = stringResource(R.string.lm_network)) {
        val url = address.trim()
        val hash = checksum.trim()
        val validLink = validModelUrl(url)
        val validHash = modelChecksum.matches(hash)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FuyaoFormField(address, { address = it }, Modifier.fillMaxWidth(), label = "HTTPS",
                isError = url.isNotEmpty() && !validLink,
                supportingText = if (url.isNotEmpty() && !validLink) stringResource(R.string.lm_bad_url) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next,
                    autoCorrectEnabled = false))
            FuyaoFormField(checksum, { checksum = it }, Modifier.fillMaxWidth(), label = "ZIP SHA-256",
                isError = hash.isNotEmpty() && !validHash,
                supportingText = if (hash.isNotEmpty() && !validHash) stringResource(R.string.lm_bad_hash) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done,
                    autoCorrectEnabled = false))
            DialogButtons(stringResource(android.R.string.ok), validLink && validHash, dismiss) {
                if (show && validLink && validHash) submit(url, hash)
            }
        }
    }
}
