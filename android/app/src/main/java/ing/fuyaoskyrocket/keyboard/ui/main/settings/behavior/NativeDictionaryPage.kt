// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.foundation.layout.*
import android.view.inputmethod.EditorInfo
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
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
import ing.fuyaoskyrocket.keyboard.profiles.nativeLanguage
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.lm.Choice
import ing.fuyaoskyrocket.keyboard.lm.HistoryImports
import ing.fuyaoskyrocket.keyboard.lm.PersonalWords
import ing.fuyaoskyrocket.keyboard.lm.ModelPolicy
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.FuyaoTabs
import ing.fuyaoskyrocket.ui.app.rememberTabSelection
import ing.fuyaoskyrocket.ui.component.*

internal enum class DictionaryLanguage(val method: String, val title: Int, val reading: Int) {
    Mandarin("pinyin", R.string.native_dictionary_mandarin, R.string.word_mandarin),
    Cantonese("jyutping", R.string.native_dictionary_cantonese, R.string.word_cantonese),
    Japanese("romaji", R.string.native_dictionary_japanese, R.string.word_japanese),
    English("english", R.string.native_dictionary_english, R.string.word_english);

    companion object {
        fun forMethod(method: String): DictionaryLanguage? = when (method) {
            "flypy", "t9" -> Mandarin
            else -> entries.firstOrNull { it.method == method }
        }
    }
}

internal fun dictionaryImeOptions(options: Int) = options or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING

/** Typing a search or editing a term must not teach it back to the dictionary. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DictionaryInput(content: @Composable () -> Unit) {
    InterceptPlatformTextInput(interceptor = { request, next ->
        next.startInputMethod { info ->
            request.createInputConnection(info).also { info.imeOptions = dictionaryImeOptions(info.imeOptions) }
        }
    }) { content() }
}

@Composable
internal fun KeyboardPage.NativeDictionaryPage() = DictionaryInput { NativeDictionaryContent() }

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
        mutableStateOf(DictionaryLanguage.forMethod(args.method) ?: DictionaryLanguage.Mandarin)
    }
    var learning by rememberSaveable { mutableStateOf(false) }
    val pager = rememberPagerState { 2 }
    val personal = pager.currentPage == 1
    val selectTab = rememberTabSelection(pager)
    val migrationFailed by HistoryImports.migrationFailed.collectAsStateWithLifecycle()
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !tools.busy) {
            tools.importer.start(uri, tools.query(DictionaryLanguage.Mandarin, "personal"))
        }
    }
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
    val personalQuery = tools.query(language, "personal")
    val catalogScroll = rememberLazyListState()
    val personalScroll = remember(personalQuery) { LazyListState() }
    val viewport = if (personal) personalScroll else catalogScroll
    val picker: @Composable () -> Unit = {
        SettingsGroup {
            FuyaoChoicePreference(title = stringResource(R.string.native_dictionary_language),
                options = DictionaryLanguage.entries.map { AppPreferenceOption(it, stringResource(it.title)) },
                selected = language, enabled = selected == null && !tools.busy,
                optionLeading = { FuyaoLocaleBadge(nativeLanguage(it.method), preferRegion = true, showRegionFlags = true) },
                onSelected = { value, _ -> language = value })
        }
    }
    FuyaoBackHandler(personal && (selected != null || personalQuery.text.isNotEmpty())) {
        if (selected != null) tools.selected = null else personalQuery.text = ""
    }
    WithHeader(if (selected == null) stringResource(R.string.native_dictionary_title)
        else stringResource(R.string.word_selected, selected.size)) {
        SettingsScaffold(scrollState = viewport, allowSampling = false, actions = {
            var menu by remember { mutableStateOf(false) }
            if (personal && selected == null) {
                Box {
                    var sorting by remember { mutableStateOf(false) }
                    FuyaoToolbarAction(AppSymbol.Sort, stringResource(R.string.word_order),
                        { sorting = true }, enabled = !tools.busy)
                    FuyaoDropdownMenu(sorting, { sorting = false }, WordOrder.entries.map { option ->
                        AppDropdownItem(stringResource(option.label), selected = option == personalQuery.order) {
                            sorting = false
                            if (personalQuery.order != option) {
                                personalQuery.order = option
                                personalScroll.requestScrollToItem(0)
                            }
                        }
                    })
                }
                FuyaoToolbarAction(AppSymbol.Add, stringResource(R.string.add), {
                    tools.error = 0
                    tools.draft = WordDraft(language, null)
                }, enabled = !tools.busy)
            } else if (selected != null) {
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
                    if (personal && language == DictionaryLanguage.Mandarin && !migrationFailed)
                        AppDropdownItem(stringResource(R.string.history_import_file)) {
                            menu = false
                            runCatching { filePicker.launch(arrayOf("*/*")) }.onFailure { tools.importer.pickerFailed() }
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
                pager.currentPage, selectTab,
                Modifier.pageDrag(viewport).padding(horizontal = AppUiTheme.spacing.paneOuterInset))
        }) { padding ->
            FuyaoPager(pager, onSettled = { if (it == 0) tools.selected = null }) { tab ->
                if (tab == 0) {
                    DictionaryCatalog(language, catalogScroll, padding, picker, tools, migrationFailed,
                        showWords = { selectTab(1) }
                    ) { resource ->
                        val method = args.method.takeIf { DictionaryLanguage.forMethod(it) == language } ?: language.method
                        navigate(SettingsRoute.DictionaryResource(method, resource.id))
                    }
                } else {
                    PersonalWordList(language, tools, personalQuery, personalScroll, padding, picker,
                        pending?.takeIf { personal && adding == null && tools.draft == null && it.first == language.method },
                        migrationFailed)
                }
            }
        }
        ImportProgressDialog(tools.importer)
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
