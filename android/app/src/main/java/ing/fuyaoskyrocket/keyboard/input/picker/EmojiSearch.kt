// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.picker

import ing.fuyaoskyrocket.ui.motion.InputMotion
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
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.core.RimeKeys
import ing.fuyaoskyrocket.keyboard.core.KeySymMapping
import ing.fuyaoskyrocket.keyboard.daemon.RimeConnection
import ing.fuyaoskyrocket.keyboard.input.popup.PopupActionListener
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

/** A local switch changes both the search keyboard and vocabulary, not the editor. */
internal class EmojiSearchInput(
    initial: InputMethodEntry,
    activeSchema: InputMethodEntry?,
    private val changed: (InputMethodEntry) -> Unit
) {
    var entry = initial
        private set
    private var lastSchema = if (initial.ascii) activeSchema else initial

    fun select(next: InputMethodEntry) {
        if (entry == next) return
        if (!next.ascii) lastSchema = next
        entry = next
        changed(next)
    }

    fun toggle() {
        if (entry.ascii) lastSchema?.let(::select)
        else select(InputMethodEntry("keyboard-us", "En"))
    }
}

/** No EditText or InputConnection. The host remains the IME target while filtering. */
internal class EmojiSearch(
    private val service: ing.fuyaoskyrocket.keyboard.input.KeyboardService,
    private val context: Context, private val theme: Theme, private val layout: PickerLayout,
    private val cells: PickerCells, private val rime: RimeConnection, private val popup: PopupActionListener,
    private val switch: (PickerWindow.Key) -> Unit, private val commit: (String) -> Unit
) {
    companion object {
        private var localized: Pair<String, EmojiKeywords>? = null

        @Synchronized
        private fun keywords(language: String): EmojiKeywords {
            localized?.takeIf { it.first == language }?.let { return it.second }
            val index = KeyboardApplication.getInstance().resources.openRawResource(R.raw.emoji_locales)
                .bufferedReader().useLines { EmojiKeywords(localizedEmojiLines(it, language)) }
            localized = language to index
            return index
        }

        private val aliases by lazy {
            KeyboardApplication.getInstance().resources.openRawResource(R.raw.emoji_keywords)
                .bufferedReader().useLines { EmojiKeywords(it) }
        }
    }

    var input: EmojiSearchInput? = null
        private set
    private val active get() = input != null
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
    private var blink: Runnable? = null
    private val clear = ImageView(context).apply {
        setImageResource(R.drawable.ic_ms_close)
        setColorFilter(theme.keyTextColor)
        setPadding(dp(6), 0, dp(6), 0)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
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
            setImageResource(R.drawable.ic_ms_search)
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
    private val keys = FrameLayout(context)
    private var keyboard: BaseKeyboard? = null
    private fun showKeyboard(name: String) {
        keyboard?.onDetach()
        keys.removeAllViews()
        val entry = checkNotNull(input).entry
        val current = when (name) {
            NumberKeyboard.Name -> NumberKeyboard(context, theme)
            NineKeyKeyboard.Name -> NineKeyKeyboard(context, theme, service)
            else -> TextKeyboard(context, theme)
        }
        keyboard = current
        current.popupActionListener = popup
        current.keyActionListener = KeyActionListener { action, _ ->
            if (active && current === keyboard) handle(action)
        }
        keys.addView(current, -1, -1)
        current.onAttach()
        current.onInputMethodUpdate(entry)
        current.onReturnDrawableUpdate(R.drawable.ic_ms_search)
    }

    // The same keys and gestures as the editor, but no command may escape to its connection.
    private fun handle(action: KeyAction) {
        when (action) {
            is KeyAction.CharacterAction -> append(action.act)
            is KeyAction.CommitAction -> append(action.text)
            is KeyAction.SymAction -> when (action.sym.sym) {
                KeySymMapping.KeySym_BackSpace -> if (query.isNotEmpty()) update(query.substring(0, query.offsetByCodePoints(query.length, -1)))
                KeySymMapping.KeySym_Return -> confirm()
                else -> RimeKeys.unicode(action.sym).takeIf { it > 0 }?.let { append(Character.toString(it)) }
            }
            KeyAction.Enter -> confirm()
            KeyAction.ToggleAscii, KeyAction.LangSwitchAction -> input?.toggle()
            is KeyAction.LayoutSwitchAction -> if (action.act == PickerWindow.Key.Symbol.name)
                switch(PickerWindow.Key.Symbol) else showKeyboard(action.act)
            is KeyAction.PickerSwitchAction -> if (action.key == PickerWindow.Key.Symbol)
                switch(PickerWindow.Key.Symbol) else cancel()
            else -> Unit
        }
    }

    private fun append(value: String) {
        if (query.length + value.length <= 48) update(query + value)
    }

    private fun confirm() {
        if (job?.isActive == true) confirmPending = true else matches.firstOrNull()?.let(commit)
    }

    private val panel by lazy {
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(FrameLayout(context).apply {
                addView(results)
                addView(empty)
            }, LayoutParams(-1, 0, 1f))
            addView(keys, LayoutParams(-1, 0, 4f))
        }
    }

    init {
        update("")
    }

    private fun open() {
        if (active) return
        val entry = rime.runImmediately { inputMethodEntryCached }
        input = EmojiSearchInput(entry, rime.runImmediately { activeSchemaCached }) { selected ->
            showKeyboard(layoutForInput(selected, false))
            update(query)
        }
        layout.search(panel)
        showKeyboard(layoutForInput(entry, false))
        dispatcher = bar.findOnBackInvokedDispatcher()
        dispatcher?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, back)
        update("")
        blink = InputMotion.blinkCursor(cursor) { active && KeyboardMotion.shouldAnimate() }
    }

    fun cancel(): Boolean {
        if (!active) return false
        input = null
        dispatcher?.unregisterOnBackInvokedCallback(back)
        dispatcher = null
        blink?.let { cursor.removeCallbacks(it) }
        blink = null
        keyboard?.onDetach()
        keys.removeAllViews()
        keyboard = null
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
        val entry = input?.entry ?: return
        // The cursor follows the measured label even when a long query scales to fit.
        cursor.translationX = if (text.isEmpty()) 0f else
            label.paint.measureText(text).coerceAtMost(label.width.toFloat()) + context.dp(6f)
        val source = catalog
        val names = EmojiLibrary.state.value.catalog?.names.orEmpty()
        cells.submit(emptyList())
        empty.isVisible = false
        job = layout.findViewTreeLifecycleOwner()?.lifecycleScope?.launch {
            val language = when (val profile = entry.profile()) {
                InputProfile.Other -> emojiLocale(entry.language.takeUnless { it.isBlank() || it == "und" }
                    ?.let(java.util.Locale::forLanguageTag) ?: context.resources.configuration.locales[0])
                else -> profile.tag
            }
            val terms = if (text.isNotBlank() && !entry.ascii && entry.schemaId.isNotBlank()) {
                kotlinx.coroutines.delay(70)
                rime.runOnReady { searchWords(text, entry.schemaId) }
            } else emptyList()
            matches = withContext(Dispatchers.Default) {
                if (text.isBlank()) source else {
                    emojiMatches(text, terms, source, keywords(language), aliases, names)
                }
            }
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

internal fun emojiMatches(
    text: String, terms: List<String>, catalog: List<String>,
    local: EmojiKeywords, aliases: EmojiKeywords, names: Map<String, String>
): List<String> {
    val hits = linkedSetOf<String>()
    // Preserve the selected schema's candidate order ahead of raw spelling aliases.
    for (term in terms.distinct()) {
        hits.addAll(local.search(term, catalog))
        hits.addAll(aliases.search(term, catalog))
    }
    hits.addAll(local.search(text, catalog))
    hits.addAll(aliases.search(text, catalog, names))
    return hits.toList()
}

internal fun emojiLocale(locale: java.util.Locale): String = when {
    locale.language != "zh" -> locale.language
    locale.script == "Hant" || (locale.script.isEmpty() && locale.country in listOf("TW", "HK", "MO")) -> "zh-Hant"
    else -> "zh-Hans"
}

internal fun localizedEmojiLines(lines: Sequence<String>, language: String): Sequence<String> = sequence {
    val rows = lines.iterator()
    if (!rows.hasNext()) return@sequence
    val header = rows.next().split('\t')
    val column = header.indexOf(language).takeIf { it > 0 } ?: header.indexOf("en")
    if (column < 1) return@sequence
    for (row in rows) {
        val fields = row.split('\t')
        val tags = fields.getOrNull(column).orEmpty()
        if (tags.isNotBlank()) yield(fields.first() + "\t" + tags)
    }
}
