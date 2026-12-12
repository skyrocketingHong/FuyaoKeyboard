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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeFilesManager
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.ContinuousCornerShape
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.utils.parcelable
import ing.fuyaoskyrocket.keyboard.utils.queryFileName
import ing.fuyaoskyrocket.keyboard.utils.toast
import java.util.UUID

class ThemeListFragment : ComposeFragment() {
    private var followSystem by ThemeManager.prefs.followSystemDayNightTheme
    private var beingExported: Theme.Custom? = null
    private var revision by mutableIntStateOf(0)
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

    @Composable
    override fun Content() {
        DisposableEffect(Unit) {
            val listener = ThemeManager.OnThemeChangeListener { revision++ }
            ThemeManager.addOnChangedListener(listener)
            onDispose { ThemeManager.removeOnChangedListener(listener) }
        }
        var adding by rememberSaveable { mutableStateOf(false) }
        var duplicating by rememberSaveable { mutableStateOf(false) }
        var pending by rememberSaveable { mutableStateOf<Theme?>(null) }
        val themes = remember(revision) { ThemeManager.getAllThemes() }
        val light = if (followSystem) ThemeManager.prefs.lightModeTheme.getValue().name else null
        val dark = if (followSystem) ThemeManager.prefs.darkModeTheme.getValue().name else null
        FuyaoScreen {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyVerticalGrid(
                columns = GridCells.Adaptive(132.dp),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Surface(
                        onClick = { adding = true },
                        modifier = Modifier.fillMaxWidth().height(100.dp),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(painterResource(R.drawable.ic_baseline_plus_24), null)
                            Text(stringResource(R.string.new_theme), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                items(themes) { theme ->
                    val indicator = when (theme.name) {
                        dark -> R.drawable.ic_baseline_dark_mode_24
                        light -> R.drawable.ic_baseline_light_mode_24
                        ThemeManager.activeTheme.name -> R.drawable.gb_key_done
                        else -> null
                    }
                    val exportable = theme is Theme.Custom || theme is Theme.Monet
                    ThemeTile(
                        theme, indicator, modifier = Modifier.combinedClickable(
                            enabled = !loading,
                            onClick = {
                                if (followSystem) pending = theme else ThemeManager.setNormalModeTheme(theme)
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
        if (adding) AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text(stringResource(R.string.new_theme)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    listOf(R.string.choose_image, R.string.import_from_file, R.string.duplicate_builtin_theme).forEach { label ->
                        ListItem(
                            headlineContent = { Text(stringResource(label)) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable {
                                adding = false
                                when (label) {
                                    R.string.choose_image -> imageLauncher.launch(null)
                                    R.string.import_from_file -> importLauncher.launch("application/zip")
                                    else -> duplicating = true
                                }
                            }
                        )
                    }
                }
            },
            confirmButton = { CancelButton { adding = false } }
        )
        if (duplicating) AlertDialog(
            onDismissRequest = { duplicating = false },
            title = { Text(stringResource(R.string.duplicate_builtin_theme).removeSuffix("…")) },
            text = {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(104.dp),
                    modifier = Modifier.heightIn(max = 360.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(ThemeManager.BuiltinThemes) { theme ->
                        ThemeTile(theme, null, Modifier.clickable {
                            ThemeManager.saveTheme(theme.deriveCustomNoBackground(UUID.randomUUID().toString()))
                            revision++
                            duplicating = false
                        })
                    }
                }
            },
            confirmButton = { CancelButton { duplicating = false } }
        )
        pending?.let { theme ->
            AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text(stringResource(R.string.configure)) },
                text = { Text(stringResource(R.string.theme_message_follow_system_day_night_mode_enabled)) },
                confirmButton = {
                    TextButton(onClick = {
                        followSystem = false
                        ThemeManager.setNormalModeTheme(theme)
                        revision++
                        pending = null
                    }) { Text(stringResource(R.string.disable_it)) }
                },
                dismissButton = { CancelButton { pending = null } }
            )
        }
        errorMessage?.let { message ->
            AlertDialog(
                onDismissRequest = { errorMessage = null },
                text = { Text(message) },
                confirmButton = { TextButton(onClick = { errorMessage = null }) { Text(stringResource(android.R.string.ok)) } }
            )
        }
    }

    @Composable
    private fun CancelButton(cancel: () -> Unit) {
        TextButton(onClick = cancel) { Text(stringResource(android.R.string.cancel)) }
    }

    @Composable
    private fun ThemeTile(theme: Theme, indicator: Int?, modifier: Modifier) {
        val shape = MaterialTheme.shapes.large
        val colors = MaterialTheme.colorScheme
        Box(
            Modifier.fillMaxWidth().height(100.dp).clip(shape)
                .border(if (indicator == null) 1.dp else 3.dp,
                    if (indicator == null) colors.outlineVariant else colors.primary, shape)
                .background(Color(theme.keyboardColor))
                .then(modifier)
                .semantics { contentDescription = theme.name; selected = indicator != null }
        ) {
            if (theme is Theme.Custom && theme.backgroundImage != null) {
                val drawable = remember(theme, revision) { theme.backgroundDrawable() }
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
                Modifier.padding(6.dp).size(18.dp), tint = Color(theme.keyTextColor)
            )
            if (theme is Theme.Custom) IconButton(
                onClick = { imageLauncher.launch(theme) }, modifier = Modifier.align(Alignment.TopEnd)
            ) {
                Icon(painterResource(R.drawable.gb_key_edit), stringResource(R.string.edit_theme),
                    tint = Color(theme.keyTextColor))
            }
            if (indicator != null) Surface(
                modifier = Modifier.align(Alignment.Center).size(36.dp),
                shape = MaterialTheme.shapes.medium,
                color = colors.primary
            ) {
                Icon(painterResource(indicator), null, Modifier.padding(6.dp))
            }
        }
    }
}
