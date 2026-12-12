/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package org.fcitx.fcitx5.android.ui.compose

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import kotlinx.coroutines.flow.Flow

/**
 * A [Fragment] whose view is a single composition in [FuyaoKeyboardTheme], disposed together with
 * the view lifecycle. The activity draws the toolbar with the destination title and pads the
 * status bar and the left and right navigation bars; a screen adds what is left with
 * [FuyaoScreen].
 */
abstract class ComposeFragment : Fragment() {

    /**
     * Asks for `adjustResize` while the screen is shown, so the content makes room for the soft
     * keyboard instead of the window panning.
     */
    protected open val resizeForIme: Boolean = false

    private var savedSoftInputMode: Int? = null

    @Composable
    abstract fun Content()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            FuyaoKeyboardTheme { this@ComposeFragment.Content() }
        }
    }

    override fun onStart() {
        super.onStart()
        if (resizeForIme) {
            val window = requireActivity().window
            val mode = window.attributes.softInputMode
            savedSoftInputMode = mode
            val state = mode and WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE
            window.setSoftInputMode(state or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    override fun onStop() {
        savedSoftInputMode?.let { requireActivity().window.setSoftInputMode(it) }
        savedSoftInputMode = null
        super.onStop()
    }
}

/**
 * Skeleton of a screen: the window surface, the bottom navigation bar inset, room for the soft
 * keyboard, and optionally a snackbar above the content and a bar pinned to the bottom.
 */
@Composable
fun FuyaoScreen(
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val navigationBar = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
    Surface(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(navigationBar)
                .imePadding()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Column(modifier = Modifier.fillMaxSize(), content = content)
                if (snackbarHostState != null) {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }
            bottomBar?.invoke()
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
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = 16.dp, end = if (trailing == null) 16.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary
        )
        trailing?.invoke(this)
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
    val valueStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        Text(text = label, modifier = Modifier.weight(2f), style = MaterialTheme.typography.bodyMedium)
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
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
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
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}
