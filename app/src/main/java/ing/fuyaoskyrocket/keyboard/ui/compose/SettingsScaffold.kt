// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private val LocalScrollBehavior = staticCompositionLocalOf<ScrollBehavior?> { null }

@Composable
internal fun Modifier.settingsScroll(): Modifier {
    val behavior = LocalScrollBehavior.current
    return scrollEndHaptic().overScrollVertical(onOffsetChanged = { offset ->
        behavior?.state?.overscrollOffset = offset
    })
}

internal data class PageHeader(
    val title: String,
    val back: (() -> Unit)?,
    val actions: @Composable RowScope.() -> Unit = {}
)
internal val LocalPageHeader = staticCompositionLocalOf { PageHeader("", null) }

/** Each fragment owns its own bar and scroll position, including during predictive back. */
@Composable
internal fun SettingsScaffold(
    modifier: Modifier = Modifier,
    fixedTitle: Boolean = false,
    scrollState: ScrollableState? = null,
    contentWidth: Dp = 720.dp,
    actions: @Composable RowScope.() -> Unit = LocalPageHeader.current.actions,
    content: @Composable (PaddingValues) -> Unit
) {
    val header = LocalPageHeader.current
    val size = LocalConfiguration.current
    val expand = !fixedTitle && size.screenWidthDp < 600 && size.screenHeightDp >= 480
    val surface = MiuixTheme.colorScheme.surface
    val behavior = MiuixScrollBehavior()
    val backdrop = rememberLayerBackdrop(backgroundColor = surface)
    Scaffold(
        modifier = modifier.fillMaxSize().nestedScroll(behavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
        topBar = {
            GlassTopAppBar(
                modifier = if (scrollState == null) Modifier else Modifier.pageDrag(scrollState),
                title = header.title,
                expandable = expand,
                scrollBehavior = behavior,
                backdrop = backdrop,
                progressiveBlur = !fixedTitle,
                bandOverhang = 6.dp,
                actions = actions,
                navigationIcon = {
                    header.back?.let { back ->
                        GlassIconButton(onClick = back) {
                            Icon(
                                painter = painterResource(R.drawable.gb_key_back),
                                contentDescription = stringResource(R.string.settings_back),
                                modifier = Modifier.size(28.dp),
                                tint = MiuixTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            )
        }
    ) { insets ->
        BoxWithConstraints(Modifier.fillMaxSize().layerBackdrop(backdrop).background(surface)) {
            val padding = centeredPadding(insets, maxWidth, contentWidth)
            CompositionLocalProvider(LocalScrollBehavior provides behavior) { content(padding) }
            // No input modifier here: the list keeps the full gesture area.
            Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .windowInsetsBottomHeight(WindowInsets.systemBars.union(WindowInsets.displayCutout))
                .background(Brush.verticalGradient(listOf(surface.copy(alpha = 0f), surface.copy(alpha = .78f)))))
        }
    }
}

/** The title and fixed preview are siblings of the list. Vertical drags share its state. */
internal fun Modifier.pageDrag(state: ScrollableState): Modifier =
    scrollable(state, Orientation.Vertical, reverseDirection = true)

/** Cap the content width, not the size of the scrolling node. */
@Composable
internal fun centeredPadding(insets: PaddingValues, width: Dp, limit: Dp): PaddingValues {
    val direction = LocalLayoutDirection.current
    val start = insets.calculateStartPadding(direction)
    val end = insets.calculateEndPadding(direction)
    val extra = ((width - start - end - limit) / 2).coerceAtLeast(0.dp)
    return PaddingValues(
        start = start + extra, end = end + extra,
        top = insets.calculateTopPadding(), bottom = insets.calculateBottomPadding()
    )
}

@Composable
internal fun SettingsScreen(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    SettingsScaffold(modifier, scrollState = scroll) { insets ->
        Column(
            modifier = Modifier.fillMaxSize().settingsScroll()
                .verticalScroll(scroll, overscrollEffect = null)
                .padding(insets).consumeWindowInsets(insets).padding(top = 8.dp),
            content = content
        )
    }
}
