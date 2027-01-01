// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.foundation.layout.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import ing.fuyaoskyrocket.keyboard.lm.TextModels
import ing.fuyaoskyrocket.keyboard.nativeime.NativeLexicons
import ing.fuyaoskyrocket.keyboard.nativeime.Dictionary
import ing.fuyaoskyrocket.keyboard.profiles.DictionaryImport
import ing.fuyaoskyrocket.keyboard.profiles.DictionaryImportGroup
import ing.fuyaoskyrocket.keyboard.rime.update.RimeUpdateService
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Stable keys identify the package on the details screen, independent of language and row order. */
internal enum class DictionaryResource(
    val id: String, val title: Int, val empty: Int, val languages: Set<DictionaryLanguage>
) {
    Base("base", R.string.native_dictionary_base, R.string.native_dictionary_no_base, DictionaryLanguage.entries.toSet()),
    Dynamic("dynamic", R.string.native_dictionary_dynamic, R.string.native_dictionary_no_dynamic,
        setOf(DictionaryLanguage.Mandarin));

    companion object {
        fun forLanguage(language: DictionaryLanguage) = entries.filter { language in it.languages }
    }
}

@Composable
internal fun DictionaryCatalog(
    language: DictionaryLanguage, list: LazyListState, padding: PaddingValues,
    languagePicker: @Composable () -> Unit, tools: DictionaryTools, migrationFailed: Boolean,
    showWords: () -> Unit, open: (DictionaryResource) -> Unit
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
    FuyaoLazyPage(state = list, padding = padding, safe = false) {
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
                    },
                    onClick = showWords)
                for (resource in DictionaryResource.forLanguage(language)) key(resource.id) {
                    SettingsDestination(resource.title, resourceSummary(resource, language.method)) { open(resource) }
                }
            }
        }
    }
}

// Only check availability here. Scanning the full word list and hashing the base file are detail actions.
@Composable
private fun resourceSummary(resource: DictionaryResource, method: String): String = when (resource) {
    DictionaryResource.Base -> {
        val revision by NativeLexicons.revision.collectAsStateWithLifecycle()
        val installed by produceState<Boolean?>(null, revision, method) {
            value = withContext(Dispatchers.IO) { NativeLexicons.available(method) }
        }
        when (installed) {
            true -> stringResource(R.string.dictionary_base_installed, Dictionary.FORMAT)
            false -> stringResource(R.string.dictionary_base_import)
            null -> stringResource(R.string.loading)
        }
    }
    DictionaryResource.Dynamic -> {
        val snapshot by TextModels.knowledgeStatus.collectAsStateWithLifecycle()
        val checked by produceState(false) {
            TextModels.loadKnowledge()
            value = true
        }
        snapshot?.let { stringResource(R.string.dictionary_dynamic_installed, it.lexicon.version) }
            ?: stringResource(if (checked) R.string.dictionary_dynamic_import else R.string.loading)
    }
}

// Keep the original snapshot alive and decode only visible rows. No word or query becomes a navigation key.
private class WordList(val size: Int, val row: @Composable (Int) -> Unit)

private suspend fun dictionaryWords(
    resource: DictionaryResource, method: String, query: String
): WordList? = when (resource) {
    DictionaryResource.Base -> NativeLexicons.browse(method, query)?.let { words ->
        WordList(words.size) { index ->
            val word = words[index]
            WordRow(word.text, stringResource(R.string.native_dictionary_weight, word.reading, word.weight))
        }
    }
    DictionaryResource.Dynamic -> TextModels.loadKnowledge()?.browse(query)?.let { words ->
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

@Composable
internal fun KeyboardPage.DictionaryResourcePage() = DictionaryInput {
    val args = route<SettingsRoute.DictionaryResource>()
    val language = DictionaryLanguage.forMethod(args.method)
    val resource = language?.let { DictionaryResource.forLanguage(it).firstOrNull { resource -> resource.id == args.id } }
    val tools = viewModel<DictionaryTools>(entry)
    val restoring by ModelPolicy.restoration.collectAsStateWithLifecycle()
    WithHeader(resource?.title ?: R.string.native_dictionary_title) {
        if (restoring || KeyboardApplication.getInstance().isDirectBootMode) {
            LaunchedEffect(Unit) { tools.forgetPrivateState() }
            SettingsScreen(privateContent = true) { PageNote(stringResource(R.string.dictionary_import_locked)) }
        } else if (language == null || resource == null) {
            SettingsScreen(privateContent = true) { PageNote(stringResource(R.string.native_dictionary_failure)) }
        } else {
            val query = tools.query(language, resource.id)
            val list = remember { LazyListState() }
            FuyaoBackHandler(query.text.isNotEmpty()) { query.text = "" }
            SettingsScaffold(scrollState = list, allowSampling = false) { padding ->
                ResourceWords(resource, args.method, language, query, list, padding, tools)
            }
        }
    }
}

@Composable
private fun ResourceWords(
    resource: DictionaryResource, method: String, language: DictionaryLanguage, query: WordQuery,
    list: LazyListState, padding: PaddingValues, tools: DictionaryTools
) {
    val baseRevision by NativeLexicons.revision.collectAsStateWithLifecycle()
    val dynamic by TextModels.knowledgeStatus.collectAsStateWithLifecycle()
    val version = when (resource) {
        DictionaryResource.Base -> baseRevision
        DictionaryResource.Dynamic -> dynamic
    }
    var retry by remember { mutableIntStateOf(0) }
    val text = query.text
    var words by remember(text, version, retry) { mutableStateOf<WordList?>(null) }
    var message by remember(text, version, retry) { mutableIntStateOf(0) }
    LaunchedEffect(text, version, retry) {
        if (text.isNotBlank()) delay(160)
        try {
            val result = dictionaryWords(resource, method, text)
            when {
                result == null -> message = resource.empty
                result.size == 0 -> message = R.string.native_dictionary_no_match
                else -> words = result
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            message = R.string.native_dictionary_failure
        }
    }
    RememberWordPosition(query, list, words != null || message != 0)
    FuyaoLazyPage(state = list, padding = padding, safe = false) {
        item {
            when (resource) {
                DictionaryResource.Base -> BaseDictionary(baseRevision)
                DictionaryResource.Dynamic -> DynamicDictionary(tools)
            }
            if (tools.error != 0) PageNote(stringResource(tools.error))
        }
        if (message != resource.empty) item {
            WordSearch(query, R.string.native_dictionary_base_search)
        }
        val results = words
        when {
            results != null -> {
                item {
                    val count = stringResource(if (text.isBlank()) R.string.native_dictionary_base_count
                        else R.string.dictionary_import_matches, results.size)
                    PageNote(stringResource(language.title) + "  " + count)
                }
                items(results.size) { results.row(it) }
            }
            message == 0 -> item { PageProgress(stringResource(R.string.loading)) }
            else -> item {
                PageNote(stringResource(message))
                if (message == R.string.native_dictionary_failure)
                    SettingsGroup { SettingsAction(R.string.rime_retry) { retry++ } }
            }
        }
    }
}

@Composable
private fun BaseDictionary(revision: Long) {
    val update by RimeUpdateService.manager.state.collectAsStateWithLifecycle()
    val checksum by produceState<String?>(null, revision) {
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
