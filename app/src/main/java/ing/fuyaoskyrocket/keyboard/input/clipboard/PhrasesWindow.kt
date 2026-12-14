// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.clipboard

import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.clipboard.SavedPhrases
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.keyboard.protectedEditor
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import ing.fuyaoskyrocket.keyboard.utils.pressHighlightDrawable
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp

internal class PhrasesWindow : InputWindow.ExtendedInputWindow<PhrasesWindow>() {
    private val service by manager.inputMethodService()
    private val windows: InputWindowManager by manager.must()
    private val theme by manager.theme()
    private var loading: Job? = null
    override val title get() = context.getString(R.string.phrases)
    private val list by lazy { RecyclerView(context).apply { layoutManager = LinearLayoutManager(context) } }
    override fun onCreateView() = list
    override fun onCreateBarExtension() = android.widget.LinearLayout(context).apply {
        addView(ToolButton(context, R.drawable.ic_baseline_plus_24, theme, false).apply {
            contentDescription = context.getString(R.string.phrase_add)
            setOnClickListener { AppUtil.launchPhrases(context, add = true) }
        }, dp(44), -1)
        addView(ToolButton(context, R.drawable.gb_key_edit, theme).apply {
            contentDescription = context.getString(R.string.edit)
            setOnClickListener { AppUtil.launchPhrases(context) }
        }, dp(44), -1)
    }

    private class Holder(val label: TextView) : RecyclerView.ViewHolder(label)

    override fun onAttached() {
        loading = service.lifecycleScope.launch {
            val result = SavedPhrases.load()
            if (result != R.string.done) {
                display(emptyList(), result)
                return@launch
            }
            SavedPhrases.items.collect { display(it.orEmpty(), R.string.phrase_add) }
        }
    }

    private fun display(items: List<String>, empty: Int) {
        list.adapter = object : RecyclerView.Adapter<Holder>() {
            override fun getItemCount() = maxOf(1, items.size)
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(TextView(context).apply {
                applyKeyboardFont()
                setTextColor(theme.keyTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f * AppPrefs.getInstance().keyboard.labelScale)
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                minimumHeight = dp(48)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(8), dp(16), dp(8))
                background = pressHighlightDrawable(theme.keyPressHighlightColor)
                layoutParams = RecyclerView.LayoutParams(-1, -2)
            })
            override fun onBindViewHolder(holder: Holder, position: Int) {
                val phrase = items.getOrNull(position)
                holder.label.text = phrase ?: context.getString(empty)
                holder.label.setOnClickListener {
                    if (phrase == null) {
                        AppUtil.launchPhrases(context, add = empty == R.string.phrase_add)
                        return@setOnClickListener
                    }
                    val editor = service.currentInputEditorInfo ?: return@setOnClickListener
                    if (protectedEditor(editor.inputType, editor.imeOptions)) return@setOnClickListener
                    service.postRimeJob { commitLiteral(phrase) }
                    windows.attachWindow(KeyboardWindow)
                }
            }
        }
    }

    override fun onDetached() {
        loading?.cancel()
        list.adapter = null
    }
}
