// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.updateLayoutParams
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.InputFeedbacks
import ing.fuyaoskyrocket.keyboard.data.KeyFeedbackEvent
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardForeground
import ing.fuyaoskyrocket.keyboard.utils.alpha
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardSizeDraft
import ing.fuyaoskyrocket.keyboard.input.keyboard.LandscapeLayout
import ing.fuyaoskyrocket.keyboard.input.keyboard.landscapeLayout
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import splitties.dimensions.dp

/** The panel owns the background and the navigation inset. This layer draws only controls. */
internal class KeyboardDock(context: Context, private val theme: Theme, private val service: KeyboardService? = null) : FrameLayout(context) {
    private val prefs = AppPrefs.getInstance().keyboard
    private val floating = context.landscapeLayout() == LandscapeLayout.Floating
    private val controls = prefs.customDock.getValue()
    private val heightPref = prefs.dockHeight.let {
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) it.second else it.first
    }
    var rowHeight = dp(if (controls) heightPref.getValue().coerceIn(44, 80) else 44)
        private set
    private var side = dp(prefs.dockSide.getValue().coerceIn(0, 72))
    private val buttonWidth = if (controls) dp(56) else 0
    // The dock already applies the user's side padding. Reserve just the two
    // fixed hit targets, including when the vendor reparents this whole row.
    val panelSlot = FrameLayout(context).also { slot ->
        addView(slot, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            leftMargin = buttonWidth
            rightMargin = buttonWidth
        })
    }

    val handle = if (floating) FrameLayout(context).apply {
        contentDescription = context.getString(R.string.floating_handle)
        isFocusable = true
        addView(View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(3f)
                setColor(this@KeyboardDock.theme.keyTextColor.alpha(.58f))
            }
        }, LayoutParams(dp(52), dp(5), Gravity.CENTER))
        panelSlot.addView(this)
    } else null

    private fun button(icon: Int, label: Int, gravity: Int, action: () -> Unit) =
        ToolButton(context, icon, theme).apply {
            contentDescription = context.getString(label)
            resizeIcon(prefs.dockIconSize.getValue().coerceIn(16, 32))
            if (service != null) setOnClickListener {
                if (!isEnabled) return@setOnClickListener
                // Touch already vibrates on DOWN. Direct and accessibility clicks skip DOWN.
                if (!dispatchingTouchClick && !hasTouch) InputFeedbacks.hapticFeedback(this)
                action()
            }
            if (controls) this@KeyboardDock.addView(this, LayoutParams(buttonWidth, LayoutParams.MATCH_PARENT,
                gravity or Gravity.CENTER_VERTICAL))
        }

    private val languages = button(R.drawable.ic_ms_language, R.string.dock_cycle, Gravity.LEFT) {
        service?.openLanguagePicker(cycle = true)
    }.apply {
        if (service != null) {
            setOnLongClickListener {
                if (!isEnabled) return@setOnLongClickListener false
                if (!hasTouch) InputFeedbacks.hapticFeedback(this, KeyFeedbackEvent.Hold)
                service.openLanguagePicker(this)
                true
            }
            androidx.core.view.ViewCompat.replaceAccessibilityAction(this,
                androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                context.getString(R.string.dock_list)) { _, _ -> performLongClick() }
        }
    }
    private val voice = button(R.drawable.ic_ms_mic, R.string.voice_input_title, Gravity.RIGHT) {
        service?.toggleDockVoice()
    }
    private val disc = ImageView(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setImageDrawable(GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(theme.keyTextColor.alpha(.85f))
        })
        visibility = GONE
        voice.addView(this, 0, LayoutParams(dp(44), dp(44), Gravity.CENTER))
    }

    fun recording(active: Boolean) {
        disc.visibility = if (active) VISIBLE else GONE
        voice.contentDescription = context.getString(if (active) R.string.voice_stop else R.string.voice_input_title)
        voice.tintIcon(if (active) keyboardForeground(theme.keyTextColor, theme.backgroundColor or Color.BLACK)
            else theme.keyTextColor)
    }

    fun preview(draft: KeyboardSizeDraft?) {
        fun read(field: ManagedPreference.PInt) = draft?.takeIf { it.field === field }?.value ?: field.getValue()
        rowHeight = dp(if (controls) read(heightPref).coerceIn(44, 80) else 44)
        side = dp(read(prefs.dockSide).coerceIn(0, 72))
        val size = read(prefs.dockIconSize)
        languages.resizeIcon(size)
        voice.resizeIcon(size)
        updateLayoutParams { height = rowHeight }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val handleSpace = if (floating) dp(40) else 0
        val x = minOf(side, (MeasureSpec.getSize(widthMeasureSpec) / 2 - buttonWidth - handleSpace).coerceAtLeast(0))
        setPadding(x, 0, x, 0)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun setRestricted(restricted: Boolean) {
        for (button in listOf(languages, voice)) {
            button.isEnabled = !restricted
            button.alpha = if (restricted) .38f else 1f
        }
    }
}

/** The same center slot can move between our spacer and a vendor-owned row.
 * Recheck its measured bounds after traversal. Unbinding always releases controls immediately. */
internal class PanelDockBinding(
    private val owner: View,
    private val fits: (width: Int, height: Int) -> Boolean,
    private val place: (FrameLayout?) -> Unit
) : View.OnAttachStateChangeListener {
    private var slot: FrameLayout? = null
    private val update = Runnable { refresh() }
    private val layout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> schedule() }

    private fun schedule() {
        owner.removeCallbacks(update)
        owner.post(update)
    }

    override fun onViewAttachedToWindow(v: View) = schedule()
    override fun onViewDetachedFromWindow(v: View) = schedule()

    fun bind(target: FrameLayout?) {
        if (slot === target) return
        owner.removeCallbacks(update)
        slot?.removeOnLayoutChangeListener(layout)
        slot?.removeOnAttachStateChangeListener(this)
        slot = target
        target?.addOnLayoutChangeListener(layout)
        target?.addOnAttachStateChangeListener(this)
        refresh()
    }

    private fun refresh() {
        place(slot?.takeIf { it.isAttachedToWindow && fits(it.width, it.height) })
    }
}

internal fun dockHeight(row: Int, gap: Int, nav: Int, vendor: Boolean, mounted: Boolean): Int =
    if (mounted || vendor && gap - nav >= row / 2) 0 else row

/** Mount after layout, never while a vendor parent is measuring its children. */
internal class DockPlacement(
    private val input: InputView, private val spacer: FrameLayout, private val row: KeyboardDock
) {
    private var slots: HyperOsImeBridge.BottomSlots? = null
    private var gap = 0
    private var nav = 0
    private var padding = 0
    private var scheduled = false
    private val place = Runnable {
        scheduled = false
        if (!input.isShown || !input.isAttachedToWindow) return@Runnable
        if (slots?.host?.let { !it.isShown || it.rootView !== input.rootView || row.parent !== it } == true) {
            slots?.restore(row)
            slots = null
        }
        val native = slots ?: HyperOsImeBridge.bottomSlots(input)
        if (native != null && slots == null) {
            (row.parent as? ViewGroup)?.removeView(row)
            val clearHeight = (gap - nav).takeIf { it >= input.dp(36) } ?: native.host.height
            native.mount(row, minOf(row.rowHeight, native.host.height, clearHeight))
            slots = native
        }
        val local = dockHeight(row.rowHeight, gap, nav, HyperOsImeBridge.hasVendorBottomArea, slots != null)
        if (local > 0 && row.parent == null) {
            spacer.addView(row, FrameLayout.LayoutParams(-1, local, Gravity.BOTTOM))
        } else if (local == 0 && row.parent === spacer) spacer.removeView(row)
        if (spacer.layoutParams.height != padding + local) spacer.updateLayoutParams { height = padding + local }
    }

    fun update(gap: Int, nav: Int, padding: Int) {
        this.gap = gap
        this.nav = nav
        this.padding = padding
        if (!scheduled && input.isShown) {
            scheduled = true
            input.post(place)
        }
    }

    fun detach() {
        input.removeCallbacks(place)
        scheduled = false
        slots?.restore(row)
        slots = null
    }
}
