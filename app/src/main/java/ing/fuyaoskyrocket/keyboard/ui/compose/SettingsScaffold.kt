// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
    content: @Composable (PaddingValues) -> Unit
) {
    val header = LocalPageHeader.current
    val size = LocalConfiguration.current
    val expand = !fixedTitle && size.screenWidthDp < 600 && size.screenHeightDp >= 480
    val surface = MiuixTheme.colorScheme.surface
    val behavior = MiuixScrollBehavior()
    val backdrop = rememberLayerBackdrop(backgroundColor = surface)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            GlassTopAppBar(
                title = header.title,
                expandable = expand,
                scrollBehavior = behavior,
                backdrop = backdrop,
                progressiveBlur = !fixedTitle,
                bandOverhang = 6.dp,
                actions = header.actions,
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
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop).background(surface)
            .nestedScroll(behavior.nestedScrollConnection)) {
            content(insets)
        }
    }
}

/** Insets are inside the scroll range so the last row can travel behind the gesture indicator. */
@Composable
internal fun SettingsScreen(content: @Composable ColumnScope.() -> Unit) {
    SettingsScaffold { insets ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(insets).consumeWindowInsets(insets).padding(top = 8.dp),
                content = content
            )
        }
    }
}
