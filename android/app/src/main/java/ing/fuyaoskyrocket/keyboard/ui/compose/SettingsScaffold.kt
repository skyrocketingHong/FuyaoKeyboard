// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.compose

import ing.fuyaoskyrocket.ui.component.*
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import ing.fuyaoskyrocket.ui.component.FuyaoPage
import ing.fuyaoskyrocket.ui.component.FuyaoScaffold
import ing.fuyaoskyrocket.ui.component.FuyaoTopAppBar
import ing.fuyaoskyrocket.ui.component.FuyaoScrollEdge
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.ui.AppControlFamily
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.LocalAppMotionEnabled
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import ing.fuyaoskyrocket.keyboard.input.privatePageEdge

private data class Viewport(val state: ScrollableState, val top: Dp)
private val LocalViewport = staticCompositionLocalOf<Viewport?> { null }

/** Apply to the scrolling layer only. Dialogs, fixed previews and the IME stay out. */
@Composable
internal fun Modifier.settingsScroll(): Modifier {
    val viewport = LocalViewport.current ?: return this
    return when (val state = viewport.state) {
        is LazyListState -> FuyaoScrollEdge(viewport.top, state)
        is ScrollState -> FuyaoScrollEdge(viewport.top, state)
        is LazyGridState -> FuyaoScrollEdge(viewport.top, {
            if (state.firstVisibleItemIndex > 0) Float.MAX_VALUE else state.firstVisibleItemScrollOffset.toFloat()
        }).scrollEndHaptic()
        else -> this
    }
}

internal data class PageHeader(
    val title: String,
    val back: (() -> Unit)?,
    val actions: (@Composable RowScope.() -> Unit)? = null
)
internal val LocalPageHeader = staticCompositionLocalOf { PageHeader("", null) }

/** Keep the full scroll range, but exclude the fixed actions and system area from drawing and hit testing. */
private data class AboveBottomBar(val inset: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val bottom = (size.height - with(density) { inset.toPx() }).coerceAtLeast(0f)
        return Outline.Rectangle(Rect(0f, 0f, size.width, bottom))
    }
}

/** Each destination owns its own bar and scroll position, including during predictive back. */
@Composable
internal fun SettingsScaffold(
    modifier: Modifier = Modifier,
    fixedPreview: Boolean = false,
    bottomBar: (@Composable () -> Unit)? = null,
    scrollState: ScrollableState? = null,
    allowSampling: Boolean = true,
    contentWidth: Dp = 720.dp,
    actions: (@Composable RowScope.() -> Unit)? = LocalPageHeader.current.actions,
    tabs: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit
) {
    val header = LocalPageHeader.current
    FuyaoScaffold(safeToRecord = allowSampling && !fixedPreview && (scrollState is ScrollState || scrollState is LazyListState),
        modifier = modifier, bottomBar = bottomBar, topBar = {
            val drag = if (fixedPreview && scrollState != null) Modifier.pageDrag(scrollState) else Modifier
            // Measure tabs together with the collapsing title, above the filtered body.
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FuyaoTopAppBar(header.title, modifier = drag, back = header.back, actions = actions,
                    titleModifier = Modifier, fixed = fixedPreview)
                if (tabs != null) Box(Modifier.widthIn(max = contentWidth)) { tabs() }
            }
        }) { insets ->
        val body = if (bottomBar == null) Modifier else Modifier.clip(AboveBottomBar(insets.calculateBottomPadding()))
        BoxWithConstraints(body.fillMaxSize()) {
            val padding = centeredPadding(insets, maxWidth, contentWidth)
            val viewport = scrollState?.takeUnless { fixedPreview || !allowSampling }?.let { Viewport(it, insets.calculateTopPadding()) }
            CompositionLocalProvider(LocalViewport provides viewport) { content(padding) }
        }
    }
}

/** The title and fixed previews are siblings of the list. Vertical drags share its state. */
internal fun Modifier.pageDrag(state: ScrollableState): Modifier =
    scrollable(state, Orientation.Vertical, reverseDirection = true)

/** Same choice as FuyaoPage: Miuix rebound owns the edge stretch, reduced motion has none. */
@Composable
internal fun pageOverscroll(): OverscrollEffect? =
    if (AppUiTheme.policy.controls == AppControlFamily.Miuix || !LocalAppMotionEnabled.current) null
    else rememberOverscrollEffect()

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
internal fun SettingsScreen(modifier: Modifier = Modifier, privateContent: Boolean = false,
    viewPort: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    SettingsScaffold(modifier, scrollState = scroll, allowSampling = !privateContent) { insets ->
        val body: @Composable ColumnScope.() -> Unit = {
            content()
            Spacer(Modifier.height(12.dp))
        }
        // FuyaoPage clips everything above the bar, which would cut the private blur too.
        if (privateContent) PrivatePage(insets.calculateTopPadding(), scroll, insets, viewPort, content = body)
        else FuyaoPage(state = scroll, padding = insets, content = body)
    }
}

/** FuyaoPage for content that stays out of backdrop sampling. The body is blurred under
 * the title by its own layer instead of being clipped away with safe = false. */
@Composable
internal fun PrivatePage(
    top: Dp, state: ScrollState, padding: PaddingValues, modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier.fillMaxSize().privatePageEdge(top, state)
        .verticalScroll(state, overscrollEffect = pageOverscroll()).padding(padding), content = content)
}

/** FuyaoLazyPage for content that stays out of backdrop sampling, as PrivatePage. */
@Composable
internal fun PrivateLazyPage(
    top: Dp, state: LazyListState, padding: PaddingValues, modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit
) {
    LazyColumn(modifier.fillMaxSize().privatePageEdge(top, state), state = state,
        contentPadding = padding, overscrollEffect = pageOverscroll(), content = content)
}
