// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.dialog

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.input.HyperPanelSurface
import ing.fuyaoskyrocket.keyboard.input.InputView
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.KeyboardWeight
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.keyboard.profile
import ing.fuyaoskyrocket.keyboard.input.keyboard.radiusDrawable
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import ing.fuyaoskyrocket.keyboard.utils.alpha
import splitties.dimensions.dp

private fun InputMethodEntry.matches(current: InputMethodEntry) =
    if (ascii) current.ascii else !current.ascii && schemaId == current.schemaId

internal fun nextKeyboard(entries: List<InputMethodEntry>, current: InputMethodEntry): InputMethodEntry? {
    if (entries.isEmpty()) return null
    return entries[(entries.indexOfFirst { it.matches(current) } + 1) % entries.size]
}

/** The menu follows the dock even when HyperOS mounts it outside the keyboard view. */
internal fun InputView.languagePicker(
    entries: List<InputMethodEntry>, current: InputMethodEntry, anchor: View?, choose: (InputMethodEntry) -> Unit
): PopupWindow {
    val safe = rootWindowInsets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
    val location = IntArray(2)
    (anchor ?: keyboardView).getLocationInWindow(location)
    val anchorTop = if (anchor != null) location[1] else location[1] + keyboardView.height - navigationInset - dp(48)
    val bottom = maxOf(rootView.height - anchorTop, safe?.bottom ?: 0) + dp(4)
    val available = (rootView.height - bottom - (safe?.top ?: 0) - dp(8)).coerceAtLeast(1)
    val left = (safe?.left ?: 0) + dp(6)
    val right = rootView.width - (safe?.right ?: 0) - dp(6)
    val menuWidth = minOf(dp(224), (right - left).coerceAtLeast(1))
    val x = (location[0] - dp(6)).coerceIn(left, maxOf(left, right - menuWidth))
    val radius = dp(28f)
    val ink = if (theme.isDark) Color.WHITE else Color.BLACK
    val surface = ColorUtils.blendARGB(theme.popupBackgroundColor or Color.BLACK,
        if (theme.isDark) Color.BLACK else Color.WHITE, .58f)
    val rows = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }
    val scroll = ScrollView(context).apply {
        keyboardScrollEdge()
        isVerticalScrollBarEnabled = false
        addView(rows)
        background = GradientDrawable().apply {
            cornerRadius = radius
            setColor(surface.alpha(.79f))
            setStroke(1, ink.alpha(.18f))
        }
        clipToOutline = true
    }
    val frame = FrameLayout(context)
    val popup = PopupWindow(frame, menuWidth, -2, true).apply {
        isOutsideTouchable = true
        elevation = dp(8f)
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        setBackgroundDrawable(radiusDrawable(radius, Color.TRANSPARENT))
        animationStyle = if (KeyboardMotion.shouldAnimate()) android.R.style.Animation_Dialog else 0
    }
    var selectedRow: View? = null
    fun row(title: String, detail: String?, selected: Boolean, click: () -> Unit) {
        val line = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            isSelected = selected
            isFocusable = true
            setPadding(dp(16), dp(6), dp(16), dp(6))
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), radiusDrawable(dp(24f), ink.alpha(.17f)))
                addState(intArrayOf(android.R.attr.state_focused), radiusDrawable(dp(24f), ink.alpha(.14f)))
                addState(intArrayOf(android.R.attr.state_selected), radiusDrawable(dp(24f), ink.alpha(.09f)))
            }
            setOnClickListener { popup.dismiss(); click() }
        }
        fun label(value: String, secondary: Boolean) = TextView(context).apply {
            applyKeyboardFont(if (secondary) KeyboardWeight.Regular else KeyboardWeight.Medium)
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (secondary) 13f else 16f)
            setTextColor(if (secondary) ink.alpha(.86f) else ink)
            includeFontPadding = false
        }
        line.addView(label(title, false))
        if (detail != null) line.addView(label(detail, true))
        if (selected) selectedRow = line
        rows.addView(line, -1, -2)
    }
    row(context.getString(R.string.dock_manage), null, false) { AppUtil.launchMainToInputMethodList(context) }
    for (entry in entries) {
        val selected = entry.matches(current)
        val title = if (entry.ascii) entry.displayName else entry.schemaName.ifBlank { entry.schemaId }
        val detail = if (selected) entry.profile().language(context).takeUnless { it == title } else null
        row(title, detail, selected) { choose(entry) }
    }
    scroll.measure(View.MeasureSpec.makeMeasureSpec(menuWidth, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.AT_MOST))
    popup.height = scroll.measuredHeight
    if (context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true) {
        val blur = HyperPanelSurface(context, dp(32), radius, allCorners = true, onRejected = {
            (scroll.background as GradientDrawable).setColor(surface)
        })
        frame.addView(blur, -1, -1)
    } else (scroll.background as GradientDrawable).setColor(surface)
    frame.addView(scroll, -1, -1)
    try {
        popup.showAtLocation(this, Gravity.BOTTOM or Gravity.LEFT, x, bottom)
        selectedRow?.let { row -> scroll.post {
            if (row.bottom + rows.paddingBottom > scroll.height) {
                scroll.scrollTo(0, row.bottom + rows.paddingBottom - scroll.height)
            }
        } }
    } catch (_: WindowManager.BadTokenException) {
        popup.dismiss()
    }
    return popup
}
