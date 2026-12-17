// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.clipboard

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*

internal fun Context.sharePanelText(text: String) {
    val target = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    startActivity(Intent.createChooser(target, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** The menu lives inside the IME, above the scrolling layer. No second window or editor focus. */
internal class TextCardMenu(context: Context, private val header: Int) : FrameLayout(context),
    View.OnAttachStateChangeListener {
    private var anchor: View? = null
    private var dispatcher: OnBackInvokedDispatcher? = null
    private val back = OnBackInvokedCallback { dismiss() }
    private val moved = OnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
        if (l != oldL || t != oldT || r != oldR || b != oldB) dismiss()
    }

    init {
        visibility = INVISIBLE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnClickListener { dismiss() }
    }

    fun show(target: View, actions: List<Int>, confirmDelete: Boolean = false, select: (Int) -> Unit) {
        if (!isAttachedToWindow || !target.isShown || height <= header || width == 0) return
        dismiss()
        val origin = IntArray(2)
        val point = IntArray(2)
        getLocationInWindow(origin)
        target.getLocationInWindow(point)
        val x = point[0] - origin[0]
        val y = point[1] - origin[1]
        val rect = IntRect(x, maxOf(header, y), x + target.width, minOf(height, y + target.height))
        if (rect.height <= 0) return
        anchor = target
        target.addOnAttachStateChangeListener(this)
        target.addOnLayoutChangeListener(moved)
        visibility = VISIBLE
        dispatcher = findOnBackInvokedDispatcher()
        dispatcher?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, back)
        addView(context.textPanel {
            AnchoredActions(rect, header, actions, confirmDelete, { dismiss() }) { action ->
                if (anchor === target && target.isAttachedToWindow) {
                    dismiss()
                    select(action)
                }
            }
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun dismiss(): Boolean {
        val target = anchor ?: return false
        target.removeOnAttachStateChangeListener(this)
        target.removeOnLayoutChangeListener(moved)
        anchor = null
        dispatcher?.unregisterOnBackInvokedCallback(back)
        dispatcher = null
        visibility = INVISIBLE
        removeAllViews()
        return true
    }

    override fun onViewAttachedToWindow(v: View) = Unit
    override fun onViewDetachedFromWindow(v: View) { dismiss() }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        dismiss()
    }
}

private fun actionIcon(action: Int) = when (action) {
    R.string.pin -> R.drawable.ic_ms_push_pin
    R.string.unpin -> R.drawable.ic_ms_keep_off
    R.string.clipboard_split -> R.drawable.ic_ms_segment
    R.string.phrase_add -> R.drawable.ic_ms_add
    R.string.edit -> R.drawable.ic_ms_edit
    R.string.share -> R.drawable.ic_ms_share
    R.string.delete -> R.drawable.ic_ms_delete
    android.R.string.copy -> R.drawable.ic_ms_content_copy
    else -> error("Unknown text card action")
}

@Composable
private fun AnchoredActions(
    anchor: IntRect, header: Int, actions: List<Int>, confirmDelete: Boolean,
    dismiss: () -> Unit, select: (Int) -> Unit
) {
    var confirming by remember { mutableStateOf(false) }
    Layout(modifier = Modifier.fillMaxSize(), content = {
        val shape = RoundedCornerShape(18.dp)
        FuyaoSurface(Modifier.shadow(8.dp, shape), shape = shape) {
            val scroll = rememberScrollState()
            Column(Modifier.fillMaxWidth().FuyaoScrollEdge(0.dp, scroll)
                .verticalScroll(scroll, overscrollEffect = null).padding(6.dp)) {
                if (confirming) {
                    FuyaoText(stringResource(R.string.phrase_delete), Modifier.padding(10.dp))
                    DialogButtons(stringResource(R.string.delete), true, dismiss, destructive = true) {
                        select(R.string.delete)
                    }
                } else {
                    for (pair in actions.chunked(2)) {
                        Row(Modifier.fillMaxWidth()) {
                            for (action in pair) {
                                val ink = if (action == R.string.delete) AppUiTheme.errorText else AppUiTheme.palette.foreground
                                Column(Modifier.weight(1f).heightIn(min = 52.dp).clickable {
                                    if (confirmDelete && action == R.string.delete) confirming = true else select(action)
                                }.padding(horizontal = 3.dp, vertical = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                                    FuyaoIcon(ImageVector.vectorResource(actionIcon(action)), null, Modifier.size(20.dp), ink)
                                    FuyaoText(stringResource(action), style = AppUiTheme.textStyles.label, color = ink,
                                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }) { children, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val gap = minOf(6.dp.roundToPx(), w / 4, (h - header).coerceAtLeast(0) / 4)
        val side = maxOf(anchor.left, w - anchor.right) - 2 * gap
        val limit = if (side >= 148.dp.roundToPx()) side else w - 2 * gap
        val menuWidth = minOf(limit, 184.dp.roundToPx(), w - 2 * gap)
        val menu = children.single().measure(constraints.copy(minWidth = menuWidth, maxWidth = menuWidth,
            minHeight = 0, maxHeight = (h - header - 2 * gap).coerceAtLeast(0)))
        val position = menuPosition(anchor, w, h, header, gap, menu.width, menu.height)
        layout(w, h) { menu.place(position) }
    }
}

internal fun menuPosition(
    anchor: IntRect, width: Int, height: Int, header: Int, gap: Int, menuWidth: Int, menuHeight: Int
): IntOffset {
    val right = width - gap - menuWidth
    val top = header + gap
    val bottom = height - gap - menuHeight
    val beside = when {
        anchor.right + gap <= right -> anchor.right + gap
        anchor.left >= menuWidth + 2 * gap -> anchor.left - gap - menuWidth
        else -> null
    }
    val x = beside ?: (anchor.center.x - menuWidth / 2)
    val y = when {
        beside != null -> anchor.center.y - menuHeight / 2
        height - anchor.bottom >= anchor.top - header -> anchor.bottom + gap
        else -> anchor.top - gap - menuHeight
    }
    return IntOffset(x.coerceIn(gap, maxOf(gap, right)), y.coerceIn(top, maxOf(top, bottom)))
}
