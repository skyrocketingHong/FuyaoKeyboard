/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.theme

import android.os.Bundle
import android.widget.ImageView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardPalette
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeFilesManager
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.ContinuousCornerShape
import ing.fuyaoskyrocket.keyboard.ui.compose.ProgressRow
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScaffold
import ing.fuyaoskyrocket.keyboard.ui.compose.settingsScroll
import ing.fuyaoskyrocket.keyboard.utils.parcelable
import ing.fuyaoskyrocket.keyboard.utils.queryFileName
import ing.fuyaoskyrocket.keyboard.utils.toast
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

class ThemeListFragment : ComposeFragment(R.string.keyboard_skin_classic_themes) {
    private var followSystem by ThemeManager.prefs.followSystemDayNightTheme
    private var beingExported: Theme.Custom? = null
    private var revision by mutableIntStateOf(0)
    private var imageRevision by mutableIntStateOf(0)
    private var loading by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)

    private val imageLauncher = registerForActivityResult(CustomThemeActivity.Contract()) { result ->
        when (result) {
            null -> return@registerForActivityResult
            is CustomThemeActivity.BackgroundResult.Created -> {
                ThemeManager.saveTheme(result.theme)
                if (!followSystem) ThemeManager.setNormalModeTheme(result.theme)
            }
            is CustomThemeActivity.BackgroundResult.Updated -> ThemeManager.saveTheme(result.theme)
            is CustomThemeActivity.BackgroundResult.Deleted -> ThemeManager.deleteTheme(result.name)
        }
        revision++
        imageRevision++
    }

    private val importLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        val context = requireContext()
        val resolver = context.contentResolver
        transfer {
            val (_, _, migrated) = withContext(Dispatchers.IO) {
                val name = resolver.queryFileName(uri)
                require(name == null || name.endsWith(".zip", ignoreCase = true)) {
                    context.getString(R.string.exception_theme_filename, name)
                }
                checkNotNull(resolver.openInputStream(uri)).use { ThemeFilesManager.importTheme(it).getOrThrow() }
            }
            ThemeManager.refreshThemes()
            revision++
            imageRevision++
            if (migrated) context.toast(R.string.theme_migrated)
        }
    }

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val theme = beingExported
        beingExported = null
        if (uri == null || theme == null) return@registerForActivityResult
        val resolver = requireContext().contentResolver
        transfer {
            withContext(Dispatchers.IO) {
                checkNotNull(resolver.openOutputStream(uri)).use { ThemeFilesManager.exportTheme(theme, it).getOrThrow() }
            }
        }
    }

    private fun transfer(operation: suspend () -> Unit) {
        lifecycleScope.launch {
            loading = true
            try {
                operation()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = e.localizedMessage ?: e.javaClass.simpleName
            } finally {
                loading = false
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        beingExported = savedInstanceState?.parcelable("exportTheme")
        ThemeManager.refreshThemes()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable("exportTheme", beingExported)
    }

    private enum class Prompt { Add, Duplicate, Select, Error }

    @Composable
    override fun Content() {
        DisposableEffect(Unit) {
            val listener = ThemeManager.OnThemeChangeListener { revision++ }
            ThemeManager.addOnChangedListener(listener)
            onDispose { ThemeManager.removeOnChangedListener(listener) }
        }
        var prompt by rememberSaveable { mutableStateOf(Prompt.Add) }
        var visible by rememberSaveable { mutableStateOf(false) }
        var pending by rememberSaveable { mutableStateOf<Theme?>(null) }
        fun open(next: Prompt) {
            prompt = next
            visible = true
        }
        val close = { visible = false }
        LaunchedEffect(errorMessage) { if (errorMessage != null) open(Prompt.Error) }
        val themes = remember(revision) { ThemeManager.getAllThemes() }
        val prefs = ThemeManager.prefs
        // A stored Classic image is not displayed while a palette overrides its colors.
        val original = prefs.skin.getValue() == KeyboardSkin.Classic &&
            prefs.palette(KeyboardSkin.Classic).getValue() == KeyboardPalette.Original
        val light = if (original && followSystem) prefs.lightModeTheme.getValue().name else null
        val dark = if (original && followSystem) prefs.darkModeTheme.getValue().name else null
        val active = if (original && !followSystem) ThemeManager.activeTheme.name else null
        val grid = rememberLazyGridState()
        SettingsScaffold(scrollState = grid, contentWidth = 900.dp) { insets ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(132.dp),
                    state = grid,
                    modifier = Modifier.fillMaxSize().settingsScroll(),
                    overscrollEffect = null,
                    contentPadding = PaddingValues(
                        start = insets.calculateStartPadding(LocalLayoutDirection.current) + 12.dp,
                        top = insets.calculateTopPadding(),
                        end = insets.calculateEndPadding(LocalLayoutDirection.current) + 12.dp,
                        bottom = insets.calculateBottomPadding() + 16.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (themes.any { it is Theme.Custom || it is Theme.Monet }) item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(stringResource(R.string.theme_export_hint), Modifier.padding(top = 8.dp),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary, style = MiuixTheme.textStyles.body2)
                    }
                    if (loading) item(span = { GridItemSpan(maxLineSpan) }) {
                        ProgressRow(stringResource(R.string.loading))
                    }
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp),
                            onClick = if (!loading) ({ open(Prompt.Add) }) else null,
                            showIndication = true
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp).padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(painterResource(R.drawable.ic_baseline_plus_24), null,
                                    Modifier.size(24.dp), tint = MiuixTheme.colorScheme.primary)
                                Text(stringResource(R.string.new_theme), style = MiuixTheme.textStyles.body1)
                            }
                        }
                    }
                    items(themes, key = { "${it.javaClass.name}:${it.name}" }) { theme ->
                        val indicator = when (theme.name) {
                            dark -> R.drawable.ic_baseline_dark_mode_24
                            light -> R.drawable.ic_baseline_light_mode_24
                            active -> R.drawable.gb_key_done
                            else -> null
                        }
                        val exportable = theme is Theme.Custom || theme is Theme.Monet
                        ThemeTile(
                            theme, indicator, modifier = Modifier.combinedClickable(
                                enabled = !loading,
                                onClick = {
                                    if (followSystem) {
                                        pending = theme
                                        open(Prompt.Select)
                                    } else ThemeManager.setNormalModeTheme(theme)
                                },
                                onLongClickLabel = stringResource(R.string.export),
                                onLongClick = if (!exportable) null else ({
                                    beingExported = if (theme is Theme.Monet) theme.toCustom() else theme as Theme.Custom
                                    exportLauncher.launch(theme.name + ".zip")
                                })
                            )
                        )
                    }
                }
            }
        }
        val title = when (prompt) {
            Prompt.Add -> stringResource(R.string.new_theme)
            Prompt.Duplicate -> stringResource(R.string.duplicate_builtin_theme).removeSuffix("…")
            Prompt.Select -> stringResource(R.string.configure)
            Prompt.Error -> null
        }
        val summary = when (prompt) {
            Prompt.Select -> stringResource(R.string.theme_message_follow_system_day_night_mode_enabled)
            Prompt.Error -> errorMessage
            else -> null
        }
        WindowDialog(
            show = visible,
            title = title,
            summary = summary,
            onDismissRequest = close,
            onDismissFinished = {
                if (!visible) {
                    pending = null
                    errorMessage = null
                }
            }
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (prompt) {
                    Prompt.Add -> {
                        Column(Modifier.weight(1f, fill = false).heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                            SettingsAction(R.string.choose_image) {
                                close()
                                imageLauncher.launch(null)
                            }
                            SettingsAction(R.string.import_from_file) {
                                close()
                                importLauncher.launch("application/zip")
                            }
                            SettingsAction(R.string.duplicate_builtin_theme) { open(Prompt.Duplicate) }
                        }
                        CancelButton(close)
                    }
                    Prompt.Duplicate -> {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(104.dp),
                            modifier = Modifier.weight(1f, fill = false).heightIn(max = 320.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(ThemeManager.BuiltinThemes, key = { it.name }) { theme ->
                                ThemeTile(theme, null, Modifier.clickable {
                                    ThemeManager.saveTheme(theme.deriveCustomNoBackground(UUID.randomUUID().toString()))
                                    revision++
                                    close()
                                })
                            }
                        }
                        CancelButton(close)
                    }
                    Prompt.Select -> DialogButtons(
                        stringResource(R.string.disable_it), pending != null, close
                    ) {
                        pending?.let { selected ->
                            followSystem = false
                            ThemeManager.setNormalModeTheme(selected)
                        }
                        close()
                    }
                    Prompt.Error -> TextButton(
                        stringResource(android.R.string.ok), onClick = close, modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    override fun onStop() {
        ThemeManager.syncToDeviceEncryptedStorage()
        super.onStop()
    }

    @Composable
    private fun CancelButton(cancel: () -> Unit) {
        TextButton(stringResource(android.R.string.cancel), onClick = cancel, modifier = Modifier.fillMaxWidth())
    }

    @Composable
    private fun ThemeTile(theme: Theme, indicator: Int?, modifier: Modifier) {
        val shape = ContinuousCornerShape(16.dp)
        val colors = MiuixTheme.colorScheme
        val badge = colors.surfaceContainer.copy(alpha = .9f)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                Modifier.fillMaxWidth().height(100.dp).clip(shape)
                    .border(if (indicator == null) 1.dp else 3.dp,
                        if (indicator == null) colors.dividerLine else colors.primary, shape)
                    .background(Color(theme.keyboardColor))
                    .then(modifier)
                    .semantics { contentDescription = theme.name; selected = indicator != null }
            ) {
                if (theme is Theme.Custom && theme.backgroundImage != null) {
                    val drawable by produceState<android.graphics.drawable.Drawable?>(null, theme, imageRevision) {
                        value = withContext(Dispatchers.IO) { theme.backgroundDrawable() }
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
                        update = { it.setImageDrawable(drawable) }
                    )
                }
                Box(Modifier.fillMaxWidth().height(18.dp).background(Color(theme.barColor)))
                Column(
                    Modifier.align(Alignment.BottomCenter).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    repeat(2) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            repeat(8) {
                                Box(Modifier.weight(1f).height(9.dp).background(Color(theme.keyBackgroundColor), ContinuousCornerShape(2.dp)))
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.weight(1f).height(10.dp).background(Color(theme.spaceBarColor), ContinuousCornerShape(5.dp)))
                        Box(Modifier.size(22.dp, 10.dp).background(Color(theme.accentKeyBackgroundColor), ContinuousCornerShape(5.dp)))
                    }
                }
                if (theme is Theme.Monet) Icon(
                    painterResource(R.drawable.ic_baseline_auto_awesome_24), null,
                    Modifier.padding(6.dp).background(badge, ContinuousCornerShape(12.dp)).padding(5.dp).size(18.dp),
                    tint = colors.onSurface
                )
                if (theme is Theme.Custom) IconButton(
                    onClick = { imageLauncher.launch(theme) }, enabled = !loading,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp), backgroundColor = badge
                ) {
                    Icon(painterResource(R.drawable.gb_key_edit), stringResource(R.string.edit_theme),
                        tint = colors.onSurface)
                }
                if (indicator != null) Box(
                    modifier = Modifier.align(Alignment.Center).size(36.dp)
                        .background(colors.primary, ContinuousCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(painterResource(indicator), null, Modifier.size(24.dp), tint = colors.onPrimary)
                }
            }
            Text(theme.name, Modifier.padding(horizontal = 4.dp), style = MiuixTheme.textStyles.body1,
                color = colors.onSurface)
        }
    }
}
