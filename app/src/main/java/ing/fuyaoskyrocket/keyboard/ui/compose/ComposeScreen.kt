/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.compose

import ing.fuyaoskyrocket.ui.component.*
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.FuyaoText
import ing.fuyaoskyrocket.ui.component.FuyaoSectionHeading
import ing.fuyaoskyrocket.ui.component.FuyaoCircularProgress
import android.animation.Animator
import android.os.Bundle
import androidx.activity.BackEventCompat
import androidx.fragment.app.FragmentManager
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.ui.app.PageBackAnimator
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.*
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
import androidx.compose.runtime.setValue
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

/** A Fragment keeps the existing typed navigation graph and owns its Compose content. */
abstract class ComposeFragment(@StringRes private val titleResource: Int) : Fragment() {
    private var backMotion: PageBackAnimator? = null
    private val backListener = object : FragmentManager.OnBackStackChangedListener {
        override fun onBackStackChanged() = Unit

        override fun onBackStackChangeProgressed(backEvent: BackEventCompat) {
            backMotion?.progress(backEvent)
        }

        override fun onBackStackChangeCommitted(fragment: Fragment, pop: Boolean) {
            if (pop && fragment === this@ComposeFragment) backMotion?.commit()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        parentFragmentManager.addOnBackStackChangedListener(backListener)
    }

    override fun onDestroyView() {
        parentFragmentManager.removeOnBackStackChangedListener(backListener)
        backMotion = null
        super.onDestroyView()
    }

    override fun onCreateAnimator(transit: Int, enter: Boolean, nextAnim: Int): Animator? {
        if (nextAnim != R.animator.settings_pop_enter_anim && nextAnim != R.animator.settings_pop_exit_anim) {
            return super.onCreateAnimator(transit, enter, nextAnim)
        }
        // Resolve on pop so a restored stack also picks up subsequent appearance changes.
        val store = requireContext().appearanceStore()
        val appearance = keyboardAppearance(store)
        val motion = appearance.motion && KeyboardMotion.shouldAnimate()
        val effect = PageBackAnimator(requireView(), appearance.copy(motion = motion), store, enter)
        backMotion = effect
        return effect.animator
    }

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
                SettingsTheme {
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
    snackbarHostState: AppSnackbarHostState? = null,
    scrollState: ScrollableState? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = LocalPageHeader.current.actions,
    content: @Composable (PaddingValues) -> Unit,
) {
    SettingsScaffold(modifier, scrollState = scrollState, actions = actions, bottomBar = bottomBar) { insets ->
        Box(Modifier.fillMaxSize()) {
            content(insets)
            snackbarHostState?.let {
                FuyaoSnackbar(it, Modifier.align(Alignment.BottomCenter).padding(insets))
            }
        }
    }
}

/** A message for the user; it becomes a string where it is shown. */
class UiMessage(@StringRes val resId: Int, vararg val args: Any)

/** Shows every [messages] item as a snackbar while this is composed. */
@Composable
fun AppSnackbarHostState.ShowMessages(messages: Flow<UiMessage>) {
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
    val frame = modifier.fillMaxWidth().padding(horizontal = AppUiTheme.spacing.paneOuterInset)
    if (trailing == null) FuyaoSectionHeading(title, modifier = frame)
    else FuyaoSectionHeading(title, frame, trailing)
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
    val valueStyle = AppUiTheme.textStyles.body.copy(color = AppUiTheme.palette.muted)
    Row(
        modifier = modifier
            .fillMaxWidth().FuyaoSettingsSurface()
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClickLabel = onClickLabel, onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        FuyaoText(text = label, modifier = Modifier.weight(2f), style = AppUiTheme.textStyles.body)
        if (monospace || selectable) {
            SelectionContainer(modifier = Modifier.weight(3f)) {
                FuyaoText(
                    text = value,
                    style = if (monospace) valueStyle.copy(fontFamily = FontFamily.Monospace) else valueStyle,
                    color = AppUiTheme.palette.muted
                )
            }
        } else {
            FuyaoText(text = value, modifier = Modifier.weight(3f), style = valueStyle, color = AppUiTheme.palette.muted)
        }
    }
}

/** A line of secondary text, for a status or a message. */
@Composable
fun NoteText(text: String, modifier: Modifier = Modifier) {
    FuyaoText(
        text = text,
        modifier = modifier
            .fillMaxWidth().FuyaoSettingsSurface()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        style = AppUiTheme.textStyles.body,
        color = AppUiTheme.palette.muted
    )
}

/** An indeterminate indicator with a status text. */
@Composable
fun ProgressRow(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth().FuyaoSettingsSurface()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FuyaoCircularProgress(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        Spacer(modifier = Modifier.width(16.dp))
        FuyaoText(text = text, style = AppUiTheme.textStyles.body)
    }
}

/** Transfers with a known size expose the actual fraction to accessibility.
 * Keep the installed FuyaoUI progress indicator for operations without a total. */
@Composable
internal fun TransferProgressBar(fraction: Float?, modifier: Modifier = Modifier) {
    if (fraction == null || !fraction.isFinite()) {
        FuyaoLinearProgress(modifier.fillMaxWidth())
        return
    }
    val amount = fraction.coerceIn(0f, 1f)
    val shape = AppUiTheme.shapes.row.roundedShape()
    val palette = AppUiTheme.palette
    FuyaoSurface(modifier.fillMaxWidth().height(6.dp).progressSemantics(amount),
        shape = shape, color = palette.divider) {
        Box(Modifier.fillMaxSize().background(palette.divider, shape)) {
            Spacer(Modifier.fillMaxHeight().fillMaxWidth(amount).background(palette.accent, shape))
        }
    }
}
