// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.clipboard

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.core.view.doOnPreDraw
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.ui.compose.appearanceStore
import ing.fuyaoskyrocket.keyboard.ui.compose.keyboardAppearance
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
    private var motion = false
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
        dismiss(immediate = true)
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
        motion = KeyboardMotion.shouldAnimate() && keyboardAppearance(context.appearanceStore()).motion
        pivotX = rect.center.x.toFloat()
        pivotY = rect.center.y.toFloat()
        alpha = if (motion) 0f else 1f
        scaleX = if (motion) .88f else 1f
        scaleY = scaleX
        visibility = VISIBLE
        dispatcher = findOnBackInvokedDispatcher()
        dispatcher?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, back)
        val panel = context.textPanel {
            AnchoredActions(rect, header, actions, confirmDelete, motion, { dismiss() }) { action ->
                if (anchor === target && target.isAttachedToWindow) {
                    dismiss()
                    select(action)
                }
            }
        }
        addView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (motion) panel.doOnPreDraw {
            if (anchor === target) animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setInterpolator(KeyboardMotion.EMPHASIZED_DECELERATE).setDuration(190L).start()
        }
    }

    fun dismiss(immediate: Boolean = false): Boolean {
        val target = anchor
        if (target == null && !immediate) return false
        animate().cancel()
        target?.removeOnAttachStateChangeListener(this)
        target?.removeOnLayoutChangeListener(moved)
        anchor = null
        dispatcher?.unregisterOnBackInvokedCallback(back)
        dispatcher = null
        if (!immediate && motion && isShown && KeyboardMotion.shouldAnimate()) {
            animate().alpha(0f).scaleX(.92f).scaleY(.92f)
                .setInterpolator(KeyboardMotion.EMPHASIZED_ACCELERATE).setDuration(130L)
                .withEndAction { clearMenu() }.start()
        } else clearMenu()
        return target != null
    }

    private fun clearMenu() {
        visibility = INVISIBLE
        // getLocationInWindow() must see the unscaled host on the next long press.
        alpha = 1f
        scaleX = 1f
        scaleY = 1f
        removeAllViews()
    }

    override fun onDetachedFromWindow() {
        dismiss(immediate = true)
        super.onDetachedFromWindow()
    }

    override fun onViewAttachedToWindow(v: View) = Unit
    override fun onViewDetachedFromWindow(v: View) { dismiss(immediate = true) }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        dismiss(immediate = true)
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
    anchor: IntRect, header: Int, actions: List<Int>, confirmDelete: Boolean, motion: Boolean,
    dismiss: () -> Unit, select: (Int) -> Unit
) {
    var confirming by remember { mutableStateOf(false) }
    Layout(modifier = Modifier.fillMaxSize(), content = {
        val shape = RoundedCornerShape(18.dp)
        FuyaoSurface(Modifier.shadow(8.dp, shape), shape = shape) {
            Crossfade(confirming, animationSpec = tween(if (motion) 140 else 0), label = "menu actions") { deleting ->
                val scroll = rememberScrollState()
                Column(Modifier.fillMaxWidth().keyboardScrollEdge(scroll)
                    .verticalScroll(scroll, overscrollEffect = null).padding(6.dp)) {
                    if (deleting) {
                        FuyaoText(stringResource(R.string.phrase_delete), Modifier.padding(10.dp))
                        DeleteActions(R.string.delete, dismiss) { select(R.string.delete) }
                    } else {
                        MenuActions(actions) { action ->
                            if (!confirming) {
                                if (confirmDelete && action == R.string.delete) confirming = true else select(action)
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

@Composable
private fun MenuActions(actions: List<Int>, select: (Int) -> Unit) {
    val style = AppUiTheme.textStyles.label
    val measurer = rememberTextMeasurer()
    val labels = actions.map { stringResource(it) }
    val widths = with(LocalDensity.current) {
        labels.map { measurer.measure(it, style, softWrap = false).size.width.toDp() + 8.dp }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        Column {
            var first = 0
            while (first < actions.size) {
                val pair = first + 1 < actions.size && maxOf(widths[first], widths[first + 1]) <= this@BoxWithConstraints.maxWidth / 2
                val row = first until (first + if (pair) 2 else 1)
                first = row.last + 1
                Row(Modifier.fillMaxWidth()) {
                    for (index in row) {
                        val action = actions[index]
                        val ink = if (action == R.string.delete) AppUiTheme.errorText else AppUiTheme.palette.foreground
                        Column(Modifier.weight(1f).heightIn(min = 52.dp)
                            .clickable(role = Role.Button) { select(action) }
                            .padding(horizontal = 3.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                            FuyaoIcon(ImageVector.vectorResource(actionIcon(action)), null, Modifier.size(20.dp), ink)
                            FuyaoText(labels[index], style = style, color = ink, textAlign = TextAlign.Center,
                                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DeleteActions(label: Int, dismiss: () -> Unit, accept: () -> Unit) {
    val cancel = stringResource(android.R.string.cancel)
    val delete = stringResource(label)
    val style = AppUiTheme.textStyles.itemTitle
    val measurer = rememberTextMeasurer()
    val required = listOf(cancel, delete).maxOf { measurer.measure(it, style, softWrap = false).size.width }
    @Composable
    fun action(text: String, destructive: Boolean, modifier: Modifier, onClick: () -> Unit) {
        val palette = AppUiTheme.palette
        AppPanel(modifier, cornerRadius = 14.dp, color = if (destructive) palette.error else Color.Transparent) {
            Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                FuyaoText(text, style = style, color = if (destructive) palette.onError else palette.foreground,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    val minRow = with(LocalDensity.current) { (required.toDp() + 16.dp) * 2 + 6.dp }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (minRow <= maxWidth) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                action(cancel, false, Modifier.weight(1f), dismiss)
                action(delete, true, Modifier.weight(1f), accept)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                action(cancel, false, Modifier.fillMaxWidth(), dismiss)
                action(delete, true, Modifier.fillMaxWidth(), accept)
            }
        }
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
