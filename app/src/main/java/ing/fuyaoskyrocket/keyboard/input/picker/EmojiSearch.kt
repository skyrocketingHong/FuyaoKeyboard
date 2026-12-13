// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.picker

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.core.view.isVisible
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiLibrary
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.KeySymMapping
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.keyboard.*
import ing.fuyaoskyrocket.keyboard.input.panelLabel
import ing.fuyaoskyrocket.keyboard.utils.alpha
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.dimensions.dp

/** No EditText or InputConnection. The host remains the IME target while filtering. */
internal class EmojiSearch(
    private val context: Context, private val theme: Theme, private val layout: PickerLayout,
    private val cells: PickerCells, switch: (PickerWindow.Key) -> Unit, private val commit: (String) -> Unit
) {
    companion object {
        private val keywords by lazy {
            KeyboardApplication.getInstance().resources.openRawResource(R.raw.emoji_keywords)
                .bufferedReader().useLines { EmojiKeywords(it) }
        }
    }

    private var active = false
    private var query = ""
    private var matches = emptyList<String>()
    private var confirmPending = false
    private var job: Job? = null
    private var dispatcher: OnBackInvokedDispatcher? = null
    private val back = OnBackInvokedCallback { cancel() }
    var catalog = emptyList<String>()
        set(value) {
            field = value
            if (active) update(query)
        }
    private val label = context.panelLabel(theme, "", 15f).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
    private val cursor = View(context).apply {
        setBackgroundColor(theme.keyTextColor)
        isVisible = false
    }
    private val blink = object : Runnable {
        override fun run() {
            if (!active || !KeyboardMotion.shouldAnimate()) {
                cursor.alpha = 1f
                return
            }
            cursor.alpha = 1f - cursor.alpha
            cursor.postDelayed(this, 500)
        }
    }
    private val clear = context.panelLabel(theme, "×", 20f).apply {
        contentDescription = context.getString(R.string.clear)
        setOnClickListener { update("") }
    }
    private val modes = LinearLayout(context).apply {
        background = radiusDrawable(Float.MAX_VALUE, theme.keyTextColor.alpha(.08f))
        listOf(PickerWindow.Key.Symbol, PickerWindow.Key.Emoticon).forEach { mode ->
            addView(context.panelLabel(theme, context.getString(mode.label), 13f).apply {
                setPadding(dp(4), 0, dp(4), 0)
                setOnClickListener { switch(mode) }
            }, LayoutParams(0, -1, 1f))
        }
    }
    private val cancel = context.panelLabel(theme, context.getString(android.R.string.cancel)).apply {
        setOnClickListener { cancel() }
    }
    private val field = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = radiusDrawable(Float.MAX_VALUE, theme.keyTextColor.alpha(.09f))
        setPadding(dp(8), 0, dp(3), 0)
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_baseline_search_24)
            setColorFilter(theme.keyTextColor.alpha(.68f))
        }, dp(20), dp(20))
        addView(cursor, LayoutParams(dp(2), dp(18)).apply { marginStart = dp(4) })
        addView(label, LayoutParams(0, -1, 1f).apply { marginStart = dp(4) })
        addView(clear, dp(32), -1)
        setOnClickListener { open() }
    }
    val bar = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(2), dp(4), dp(2))
        addView(field, LayoutParams(0, -1, 1.6f).apply { marginEnd = dp(6) })
        addView(modes, LayoutParams(0, -1, 1f))
        addView(cancel, LayoutParams(0, -1, .6f))
    }

    private val results by lazy {
        PickerRecycler(context).apply {
            layoutManager = GridLayoutManager(context, 1, RecyclerView.HORIZONTAL, false)
            adapter = cells
        }
    }
    private val empty by lazy { context.panelLabel(theme, context.getString(R.string.picker_no_result)) }
    private val keyboard by lazy {
        object : BaseKeyboard(context, theme, searchKeys(context)) {
            init {
                keyActionListener = KeyActionListener { action, _ ->
                    if (!active) return@KeyActionListener
                    when (action) {
                        is KeyAction.CharacterAction -> update((query + action.act).take(48))
                        is KeyAction.SymAction -> if (action.sym.sym == KeySymMapping.KeySym_BackSpace) update(query.dropLast(1))
                        KeyAction.Enter -> if (job?.isActive == true) confirmPending = true
                            else matches.firstOrNull()?.let(commit)
                        else -> Unit
                    }
                }
                findViewById<View>(R.id.button_backspace).contentDescription = context.getString(R.string.backspace)
                findViewById<View>(R.id.button_return).contentDescription = context.getString(R.string.picker_enter)
            }
        }
    }
    private val panel by lazy {
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(FrameLayout(context).apply {
                addView(results)
                addView(empty)
            }, LayoutParams(-1, 0, 1f))
            addView(keyboard, LayoutParams(-1, 0, 4f))
        }
    }

    init {
        update("")
    }

    private fun open() {
        if (active) return
        active = true
        layout.search(panel)
        keyboard.onAttach()
        dispatcher = bar.findOnBackInvokedDispatcher()
        dispatcher?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, back)
        update("")
        if (KeyboardMotion.shouldAnimate()) cursor.postDelayed(blink, 500)
    }

    fun cancel(): Boolean {
        if (!active) return false
        active = false
        dispatcher?.unregisterOnBackInvokedCallback(back)
        dispatcher = null
        cursor.removeCallbacks(blink)
        keyboard.onDetach()
        layout.search(null)
        update("")
        return true
    }

    private fun update(text: String) {
        query = text
        job?.cancel()
        confirmPending = false
        matches = emptyList()
        clear.isVisible = text.isNotEmpty()
        cancel.isVisible = active
        modes.isVisible = !active
        cursor.isVisible = active
        cursor.alpha = 1f
        label.text = text.ifEmpty { context.getString(R.string.picker_search) }
        label.setTextColor(if (text.isEmpty()) theme.keyTextColor.alpha(.72f) else theme.keyTextColor)
        field.contentDescription = label.text
        if (!active) return
        // The cursor follows the measured label even when a long query scales to fit.
        cursor.translationX = if (text.isEmpty()) 0f else
            label.paint.measureText(text).coerceAtMost(label.width.toFloat()) + context.dp(6f)
        val source = catalog
        val names = EmojiLibrary.state.value.catalog?.names.orEmpty()
        cells.submit(emptyList())
        empty.isVisible = false
        job = layout.findViewTreeLifecycleOwner()?.lifecycleScope?.launch {
            matches = withContext(Dispatchers.Default) { keywords.search(text, source, names) }
            if (confirmPending) {
                confirmPending = false
                matches.firstOrNull()?.let(commit)
            }
            cells.submit(matches)
            empty.isVisible = matches.isEmpty()
            results.scrollToPosition(0)
        }
    }
}

private fun searchKeys(context: Context): List<List<KeyDef>> {
    fun letter(label: String, text: String = label, width: Float = .1f) = KeyDef(
        KeyDef.Appearance.Text(label, 18f, explicitBaseSize = true),
        setOf(KeyDef.Behavior.Press(KeyAction.CharacterAction(text))), percentWidth = width
    )
    fun row(letters: String) = letters.map { letter(it.toString()) }
    val enter = KeyDef(
        KeyDef.Appearance.Image(R.drawable.ic_baseline_keyboard_return_24,
            variant = KeyDef.Appearance.Variant.Accent, viewId = R.id.button_return),
        setOf(KeyDef.Behavior.Press(KeyAction.Enter)), percentWidth = .2f
    )
    return listOf(row("qwertyuiop"), row("asdfghjkl"), row("zxcvbnm") + BackspaceKey(.2f),
        listOf(letter(context.getString(R.string.picker_space), " ", .8f), enter))
}
