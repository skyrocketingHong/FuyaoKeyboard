// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.dialog

import ing.fuyaoskyrocket.keyboard.input.keyboard.NumberKeyboard

import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.input.InputView
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.KeyboardWeight
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.keyboard.profile
import ing.fuyaoskyrocket.keyboard.input.keyboard.radiusDrawable
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import ing.fuyaoskyrocket.keyboard.utils.alpha
import ing.fuyaoskyrocket.keyboard.utils.pressHighlightDrawable
import splitties.dimensions.dp

/** Anchored to the IME window. Rime schema IDs never become Android subtype IDs. */
internal fun InputView.languagePicker(
    entries: List<InputMethodEntry>, current: InputMethodEntry, choose: (InputMethodEntry) -> Unit
): PopupWindow {
    val rows = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(6), 0, dp(6))
    }
    val scroll = ScrollView(context).apply {
        addView(rows)
        clipToOutline = true
        background = radiusDrawable(dp(18f), theme.popupBackgroundColor)
    }
    val popup = PopupWindow(scroll, minOf(dp(298), (width - dp(24)).coerceAtLeast(1)), -2, true).apply {
        isOutsideTouchable = true
        elevation = dp(6f)
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        setBackgroundDrawable(radiusDrawable(dp(18f), theme.popupBackgroundColor))
        animationStyle = if (KeyboardMotion.shouldAnimate()) android.R.style.Animation_Dialog else 0
    }
    fun row(title: String, detail: String?, selected: Boolean, click: () -> Unit) {
        val ink = theme.popupTextColor
        val line = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            isSelected = selected
            isFocusable = true
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = pressHighlightDrawable(theme.keyPressHighlightColor)
            setOnClickListener { popup.dismiss(); click() }
        }
        val labels = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun text(value: String, secondary: Boolean) = TextView(context).apply {
            applyKeyboardFont(if (secondary) KeyboardWeight.Regular else KeyboardWeight.Medium)
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (secondary) 13f else 16f)
            setTextColor(if (secondary) ink.alpha(.74f) else ink)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        labels.addView(text(title, false))
        if (detail != null) labels.addView(text(detail, true))
        line.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(ImageView(context).apply {
            setImageResource(if (selected) R.drawable.ic_baseline_check_24 else R.drawable.gb_key_right)
            setColorFilter(ink)
            visibility = if (selected || detail == null) View.VISIBLE else View.INVISIBLE
        }, dp(22), dp(22))
        rows.addView(line)
    }
    entries.groupBy { it.profile().tag }.values.flatten().forEach { entry ->
        val profile = entry.profile()
        val selected = if (entry.ascii) current.ascii else !current.ascii && entry.schemaId == current.schemaId
        row(profile.language(context), if (entry.ascii) entry.displayName else
            listOfNotNull(entry.schemaName, profile.method?.let(context::getString),
                context.getString(if (profile.keyboard == NumberKeyboard.Name) R.string.profile_number else R.string.profile_qwerty))
                .joinToString("  "), selected) { choose(entry) }
    }
    row(context.getString(R.string.rime_schema), null, false) { AppUtil.launchMainToInputMethodList(context) }
    val location = IntArray(2)
    getLocationInWindow(location)
    val bottom = (rootView.height - location[1] - height).coerceAtLeast(0) + navigationInset + dp(48)
    val available = (rootView.height - bottom - dp(60)).coerceIn(dp(72), dp(360))
    scroll.measure(View.MeasureSpec.makeMeasureSpec(popup.width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.AT_MOST))
    popup.height = scroll.measuredHeight
    try {
        popup.showAtLocation(this, Gravity.BOTTOM or Gravity.LEFT, dp(12), bottom)
    } catch (_: WindowManager.BadTokenException) {
        popup.dismiss()
    }
    return popup
}
