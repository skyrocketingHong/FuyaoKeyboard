// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import android.view.Gravity
import android.widget.TextView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import splitties.dimensions.dp

/** Placeholder hosted by the current keyboard. The title bar returns to the existing keyboard window. */
internal class VoiceInputWindow : InputWindow.ExtendedInputWindow<VoiceInputWindow>() {
    private val theme by manager.theme()

    override val title get() = context.getString(R.string.voice_input_title)
    override fun onCreateView() = TextView(context).apply {
        applyKeyboardFont()
        gravity = Gravity.CENTER
        textSize = 16f
        setPadding(dp(12), 0, dp(12), 0)
        setText(R.string.voice_input_placeholder)
        val ink = this@VoiceInputWindow.theme.keyTextColor
        setTextColor(ink)
        val mic = context.getDrawable(R.drawable.gb_key_mic)?.mutate()
        mic?.setTint(ink)
        setCompoundDrawablesWithIntrinsicBounds(null, mic, null, null)
        compoundDrawablePadding = dp(6)
    }

    override fun onAttached() = Unit
    override fun onDetached() = Unit
}
