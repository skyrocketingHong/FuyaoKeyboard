// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.dialog

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.PopupWindow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.doOnAttach
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.KeyboardService
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoKeyboardTheme
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.FuyaoChoiceRow
import ing.fuyaoskyrocket.ui.component.FuyaoDivider
import ing.fuyaoskyrocket.ui.component.FuyaoLocaleBadge
import ing.fuyaoskyrocket.ui.component.FuyaoPreference
import ing.fuyaoskyrocket.ui.component.FuyaoText
import splitties.dimensions.dp

internal class KeyboardMenuItem(
    val title: String, val checked: Boolean? = null, val detail: String? = null,
    val divider: Boolean = false, val languageTag: String? = null, val select: () -> Unit
)

/** Keep the popup attached to the IME token, including when the vendor reparents a dock button. */
internal fun KeyboardService.showKeyboardMenu(
    anchor: View, items: List<KeyboardMenuItem>, title: String? = null,
    dockHeight: Int? = null, onDismiss: (PopupWindow) -> Unit
): PopupWindow? {
    val decor = window.window?.decorView ?: return null
    fun valid() = anchor.isShown && anchor.isAttachedToWindow && decor.windowVisibility == View.VISIBLE
    if (!valid() || decor.windowToken == null || items.isEmpty()) return null
    val safe = decor.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars() or
        WindowInsets.Type.displayCutout() or WindowInsets.Type.mandatorySystemGestures())
    val point = IntArray(2)
    val origin = IntArray(2)
    anchor.getLocationOnScreen(point)
    decor.getLocationOnScreen(origin)
    val gap = dp(6)
    val left = (safe?.left ?: 0) + gap
    val right = decor.width - (safe?.right ?: 0) - gap
    val width = minOf(dp(256), right - left)
    val x = (point[0] - origin[0] - gap).coerceIn(left, right - width)
    val top = (safe?.top ?: 0) + gap
    val bottom = decor.height - (safe?.bottom ?: 0) - gap
    val anchorBottom = point[1] - origin[1] + anchor.height
    val anchorTop = anchorBottom - (dockHeight ?: anchor.height)
    val aboveEnd = minOf(bottom, anchorTop - gap)
    val belowStart = maxOf(top, anchorBottom + gap)
    val above = aboveEnd - top >= bottom - belowStart
    val height = if (above) aboveEnd - top else bottom - belowStart
    if (width <= 0 || height <= 0) return null

    val frame = FrameLayout(anchor.context)
    // A PopupWindow has its own decor and no Activity. Install owners before ComposeView attaches.
    frame.doOnAttach {
        it.rootView.setViewTreeLifecycleOwner(this)
        it.rootView.setViewTreeSavedStateRegistryOwner(this)
    }
    val popup = PopupWindow(frame, width, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
        isOutsideTouchable = true
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        animationStyle = if (KeyboardMotion.animatePopup(anchor.context))
            android.R.style.Animation_Dialog else 0
    }
    frame.addView(ComposeView(anchor.context).apply {
        setContent {
            FuyaoKeyboardTheme {
                MenuItems(items, title, height) { item ->
                    if (popup.isShowing) {
                        popup.dismiss()
                        if (valid()) item.select()
                    }
                }
            }
        }
    }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    val detach = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = popup.dismiss()
    }
    popup.setOnDismissListener {
        anchor.removeOnAttachStateChangeListener(detach)
        onDismiss(popup)
    }
    try {
        popup.showAtLocation(decor, Gravity.LEFT or (if (above) Gravity.BOTTOM else Gravity.TOP),
            x, if (above) decor.height - aboveEnd else belowStart)
    } catch (_: WindowManager.BadTokenException) {
        popup.dismiss()
        return null
    }
    anchor.addOnAttachStateChangeListener(detach)
    return popup
}

@Composable
private fun MenuItems(
    options: List<KeyboardMenuItem>, title: String?, maxHeightPx: Int, choose: (KeyboardMenuItem) -> Unit
) {
    val selected = options.indexOfFirst { it.checked == true }
    val first = if (selected < 0) 0 else if (title == null) selected else selected + 1
    val scroll = rememberLazyListState(first)
    val maxHeight = with(LocalDensity.current) { maxHeightPx.toDp() }
    KeyboardPopupSurface(Modifier.fillMaxWidth().heightIn(max = maxHeight)) {
        LazyColumn(Modifier.fillMaxWidth().keyboardScrollEdge(scroll, 0, 0), state = scroll,
            overscrollEffect = null, contentPadding = PaddingValues(vertical = 4.dp)) {
            if (title != null) item {
                FuyaoText(title, Modifier.padding(horizontal = AppUiTheme.spacing.contentInset, vertical = 10.dp)
                    .semantics { heading() }, style = AppUiTheme.textStyles.itemTitle,
                    color = AppUiTheme.palette.surfaceContent)
                FuyaoDivider()
            }
            items(options) { option ->
                if (option.divider) FuyaoDivider()
                if (option.checked == null) {
                    FuyaoPreference(option.title, summary = option.detail, onClick = { choose(option) })
                } else {
                    val tag = option.languageTag
                    FuyaoChoiceRow(option.title, option.detail, option.checked, onSelect = { choose(option) },
                        leading = if (tag == null) null else ({
                            FuyaoLocaleBadge(tag, preferRegion = true, showRegionFlags = true)
                        }), titleMaxLines = Int.MAX_VALUE)
                }
            }
        }
    }
}
