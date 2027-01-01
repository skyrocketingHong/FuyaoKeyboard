// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.clipboard

import android.content.Context
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.GlassRole
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.input.keyboard.frostedSurface
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoKeyboardTheme
import ing.fuyaoskyrocket.keyboard.utils.pressHighlightDrawable
import ing.fuyaoskyrocket.ui.component.*
import splitties.dimensions.dp

/** Both panels inherit one FuyaoUI theme. The IME already reserves the navigation area. */
internal fun Context.textPanel(content: @Composable () -> Unit) = ComposeView(this).apply {
    setContent { FuyaoKeyboardTheme(content) }
}

private class TextGrid(context: Context, val effects: DeleteEffects) : RecyclerView(context)

internal fun View.captureCard(id: Any, privateContent: Boolean) {
    val grid = parent as? TextGrid ?: return
    val holder = grid.getChildViewHolder(this) as? TextCardHolder ?: return
    if (holder.bindingAdapterPosition != RecyclerView.NO_POSITION && holder.boundId == id) {
        grid.effects.captureView(id, this, privateContent)
    }
}

private fun Context.textGrid(titleInsetPx: Int, exits: DeleteEffects) = TextGrid(this, exits).apply {
    addOnScrollListener(object : RecyclerView.OnScrollListener() {
        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
            exits.scrollByPixels(dy)
        }
    })
    clipToPadding = false
    setPadding(dp(6), dp(2), dp(6), dp(8))
    keyboardScrollEdge(titleInsetPx)
    addItemDecoration(SpacesItemDecoration(dp(4)))
    val grid = StaggeredGridLayoutManager(2, StaggeredGridLayoutManager.VERTICAL)
    layoutManager = grid
    addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
        val columns = ((right - left) / dp(150)).coerceIn(1, 4)
        if (grid.spanCount != columns) grid.spanCount = columns
    }
}

@Composable
internal fun TextPanelBody(
    adapter: RecyclerView.Adapter<*>, theme: Theme, emptyMessage: Int?, icon: Int, titleInsetPx: Int, dockInsetPx: Int,
    exits: DeleteEffects, onGrid: (RecyclerView) -> Unit = {}, action: Int? = null, onAction: () -> Unit = {}
) {
    if (emptyMessage == null) {
        AndroidView(
            factory = { ctx -> ctx.textGrid(titleInsetPx, exits).also { it.adapter = adapter; onGrid(it) } },
            modifier = Modifier.fillMaxSize(),
            update = { grid ->
                val bottom = grid.dp(8) + dockInsetPx
                if (grid.paddingBottom != bottom) {
                    grid.setPadding(grid.paddingLeft, grid.paddingTop, grid.paddingRight, bottom)
                }
            },
            onRelease = { it.adapter = null }
        )
        return
    }
    val inset = with(androidx.compose.ui.platform.LocalDensity.current) { titleInsetPx.toDp() }
    val dock = with(androidx.compose.ui.platform.LocalDensity.current) { dockInsetPx.toDp() }
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxSize().keyboardScrollEdge(scroll, titleInsetPx, dockInsetPx)
            .verticalScroll(scroll, overscrollEffect = null).padding(top = inset, bottom = dock)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        val ink = Color(theme.keyTextColor)
        FuyaoIcon(ImageVector.vectorResource(icon), null, Modifier.size(32.dp), ink)
        FuyaoText(stringResource(emptyMessage), color = ink, textAlign = TextAlign.Center)
        if (action != null) FuyaoButton(stringResource(action), onClick = onAction)
    }
}

internal class TextCardHolder(parent: ViewGroup) : RecyclerView.ViewHolder(ComposeView(parent.context)) {
    private val effects = (parent as? TextGrid)?.effects
    var boundId: Any? = null
        private set
    private val card get() = itemView as ComposeView

    fun bind(
        identity: Any, text: String, theme: Theme, paste: () -> Unit,
        longPress: (() -> Unit)? = null, pinned: Boolean = false, togglePin: (() -> Unit)? = null
    ) {
        boundId = identity
        card.setContent {
            key(identity) {
                // Only the verified native View may be captured at the explicit delete action.
                val row = effects?.let { Modifier.deleteRow(it, identity, privateContent = true) } ?: Modifier
                AppPanel(row.fillMaxWidth(), cornerRadius = 14.dp,
                    color = Color(theme.frostedSurface(theme.clipboardEntryColor, GlassRole.Letter))) {
                    Box(Modifier.fillMaxWidth()) {
                        // Retain the keyboard's glyph fallback, long-press timing and haptic feedback.
                        AndroidView(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                            factory = { ctx ->
                                CustomGestureView(ctx).apply {
                                    foreground = pressHighlightDrawable(theme.keyPressHighlightColor)
                                    addView(TextView(ctx).apply {
                                        applyKeyboardFont()
                                        setTextColor(theme.keyTextColor)
                                        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f * AppPrefs.getInstance().keyboard.labelScale)
                                        gravity = Gravity.CENTER_VERTICAL
                                        maxLines = 4
                                        ellipsize = TextUtils.TruncateAt.END
                                        setPaddingRelative(dp(12), dp(10), dp(if (togglePin == null) 12 else 44), dp(10))
                                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                    }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
                                }
                            },
                            update = { view ->
                                (view.getChildAt(0) as TextView).text = text
                                view.contentDescription = text
                                view.setOnClickListener { paste() }
                                view.setOnLongClickListener(longPress?.let { action ->
                                    View.OnLongClickListener { action(); true }
                                })
                            }
                        )
                        if (togglePin != null) {
                            FuyaoIconButton(onClick = togglePin, modifier = Modifier.align(Alignment.TopEnd)
                                .padding(top = 4.dp).size(44.dp).semantics { selected = pinned }) {
                                FuyaoIcon(
                                    ImageVector.vectorResource(if (pinned) R.drawable.ic_ms_push_pin_filled else R.drawable.ic_ms_push_pin),
                                    stringResource(if (pinned) R.string.unpin else R.string.pin),
                                    modifier = Modifier.size(20.dp),
                                    tint = Color(theme.keyTextColor).copy(alpha = if (pinned) 1f else .58f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    fun clear() { boundId = null; card.setContent {} }
}
