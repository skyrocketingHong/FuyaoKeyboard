// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.isVisible
import ing.fuyaoskyrocket.alwave.view.CapsuleSpectrumView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.panelLabel
import splitties.dimensions.dp

/** Share the measured toolbar, including its fixed controls, with the settings microphone test. */
internal class DictationBar(context: Context, private val palette: Theme) : LinearLayout(context) {
    private var compact = false
    val cancelButton = ToolButton(context, R.drawable.gb_key_back, palette, false).apply {
        contentDescription = context.getString(android.R.string.cancel)
    }
    val stopButton = ToolButton(context, R.drawable.ic_voice_stop, palette, false).apply {
        contentDescription = context.getString(R.string.voice_stop)
    }
    val wave = CapsuleSpectrumView(context).apply { isPaused = true }
    private val preview = context.panelLabel(palette, "", 15f).apply {
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    }
    private var style: SpectrumStyle? = null
    private var draft = ""

    init {
        gravity = Gravity.CENTER_VERTICAL
        addView(cancelButton, dp(44), -1)
        addView(wave, LayoutParams(0, -1, 1f))
        addView(preview, LayoutParams(0, -1, 1.6f))
        addView(stopButton, dp(44), -1)
        wave.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> style?.applyTo(wave, palette) }
    }

    fun configure(value: SpectrumStyle) {
        style = value
        wave.isVisible = value.enabled
        value.applyTo(wave, palette)
        compact(compact)
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(heightMeasureSpec)
        wave.layoutParams.height = minOf(available, dp(style?.height ?: 28))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun compact(value: Boolean) {
        compact = value
        cancelButton.isVisible = !value
        preview.text = if (!wave.isVisible && draft.isEmpty()) context.getString(R.string.voice_live) else draft
        preview.isVisible = (!value || !wave.isVisible) && preview.text.isNotEmpty()
    }

    fun showDraft(text: String) {
        draft = text.takeLast(14).trimStart { it.isLowSurrogate() }
        compact(compact)
    }
}
