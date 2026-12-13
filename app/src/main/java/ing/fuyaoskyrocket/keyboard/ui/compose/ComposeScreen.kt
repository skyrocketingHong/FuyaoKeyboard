/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.compose

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import ing.fuyaoskyrocket.keyboard.ui.main.MainFragment
import kotlinx.coroutines.flow.Flow
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** A Fragment keeps the existing typed navigation graph and owns its Compose content. */
abstract class ComposeFragment(@StringRes private val titleResource: Int) : Fragment() {
    @Composable
    protected open fun pageTitle(): String? = null

    @Composable
    abstract fun Content()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        // Each back-stack entry owns its title. A transition can compose both pages at once.
        val label = getString(titleResource)
        val back: (() -> Unit)? = if (this is MainFragment) null else {
            { activity?.onBackPressedDispatcher?.onBackPressed() }
        }
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                FuyaoKeyboardTheme {
                    val header = PageHeader(pageTitle() ?: label, back)
                    CompositionLocalProvider(LocalPageHeader provides header) {
                        this@ComposeFragment.Content()
                    }
                }
            }
        }
    }
}

/** Detail panes own editors, fixed actions and lazy lists. Keep those below the bar. */
@Composable
fun FuyaoScreen(
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState? = null,
    scrollState: ScrollableState? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = LocalPageHeader.current.actions,
    content: @Composable (PaddingValues) -> Unit,
) {
    SettingsScaffold(modifier, scrollState = scrollState, actions = actions) { insets ->
        val direction = LocalLayoutDirection.current
        val start = insets.calculateStartPadding(direction)
        val end = insets.calculateEndPadding(direction)
        var barHeight by remember { mutableIntStateOf(0) }
        // A visible action bar includes its own navigation inset. Count that area only once.
        val bottom = maxOf(insets.calculateBottomPadding(), with(LocalDensity.current) { barHeight.toDp() })
        Box(Modifier.fillMaxSize()) {
            content(PaddingValues(
                start = start, end = end, top = insets.calculateTopPadding() + 8.dp, bottom = bottom
            ))
            bottomBar?.let { bar ->
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .onSizeChanged { barHeight = it.height }
                    .background(MiuixTheme.colorScheme.surface).padding(start = start, end = end)) {
                    bar()
                }
            }
            snackbarHostState?.let {
                SnackbarHost(it, Modifier.align(Alignment.BottomCenter)
                    .padding(start = start, end = end, bottom = bottom))
            }
        }
    }
}

/** A message for the user; it becomes a string where it is shown. */
class UiMessage(@StringRes val resId: Int, vararg val args: Any)

/** Shows every [messages] item as a snackbar while this is composed. */
@Composable
fun SnackbarHostState.ShowMessages(messages: Flow<UiMessage>) {
    val context = LocalContext.current
    LaunchedEffect(this, messages) {
        messages.collect { showSnackbar(context.getString(it.resId, *it.args)) }
    }
}

/**
 * The title of a group of rows. [trailing] holds the action that belongs to the group, such as a
 * button; the header keeps its height whether or not there is one.
 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    if (trailing == null) SmallTitle(title, modifier = modifier)
    else Row(
        modifier.fillMaxWidth().padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SmallTitle(title, modifier = Modifier.weight(1f))
        trailing()
    }
}

/**
 * A label and its value on one line; each takes a share of the width and a long value wraps
 * instead of being cut. Monospace and selectable values can be selected for copying.
 */
@Composable
fun InfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    monospace: Boolean = false,
    selectable: Boolean = false,
    onClickLabel: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val valueStyle = MiuixTheme.textStyles.body2.copy(color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClickLabel = onClickLabel, onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Text(text = label, modifier = Modifier.weight(2f), style = MiuixTheme.textStyles.body2)
        if (monospace || selectable) {
            SelectionContainer(modifier = Modifier.weight(3f)) {
                Text(
                    text = value,
                    style = valueStyle,
                    fontFamily = if (monospace) FontFamily.Monospace else null
                )
            }
        } else {
            Text(text = value, modifier = Modifier.weight(3f), style = valueStyle)
        }
    }
}

/** A line of secondary text, for a status or a message. */
@Composable
fun NoteText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
    )
}

/** An indeterminate indicator with a status text. */
@Composable
fun ProgressRow(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        Spacer(modifier = Modifier.width(16.dp))
        Text(text = text, style = MiuixTheme.textStyles.body2)
    }
}
