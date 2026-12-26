/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.picker

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiLibrary
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.*
import ing.fuyaoskyrocket.keyboard.input.popup.PopupAction
import ing.fuyaoskyrocket.keyboard.input.popup.PopupActionListener
import splitties.dimensions.dp

internal class PickerCells(
    private val theme: Theme, private val key: PickerWindow.Key, private val policy: PickerPolicy,
    private val preview: Boolean, private val popup: PopupActionListener,
    private val commit: (String) -> Unit
) : RecyclerView.Adapter<PickerCells.Holder>() {
    private var values: List<String?> = emptyList()
    private var recentCount = 0
    internal var profile = InputProfile.Simplified
    private val prefs = AppPrefs.getInstance().keyboard
    private val appearance = KeyDef.Appearance.Text(
        displayText = "", textSize = pickerBaseSize(key),
        border = KeyDef.Appearance.Border.Off
    )

    class Holder(val key: TextKeyView) : RecyclerView.ViewHolder(key) {
        val font = key.mainText.typeface
    }

    @SuppressLint("NotifyDataSetChanged")
    fun submit(items: List<String?>, recent: Int = 0) {
        recentCount = recent
        values = items
        notifyDataSetChanged()
    }

    override fun getItemCount() = values.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val width = when (key) {
            PickerWindow.Key.Symbol, PickerWindow.Key.Emoji -> parent.dp(prefs.gridWidth.getValue().coerceIn(44, 72))
            PickerWindow.Key.Emoticon -> (parent.width / 3).coerceIn(parent.dp(98), parent.dp(172))
        }
        return Holder(TextKeyView(parent.context, theme, appearance).apply {
            id = View.generateViewId()
            layoutParams = RecyclerView.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT)
            mainText.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
    }

    override fun onViewDetachedFromWindow(holder: Holder) {
        holder.key.cancelGestures()
        popup.onPopupAction(PopupAction.DismissAction(holder.key.id))
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.key) {
        cancelGestures()
        val raw = values[position]
        visibility = if (raw == null) View.INVISIBLE else View.VISIBLE
        if (raw == null) return@with
        val recent = position < recentCount
        val label = if (recent) raw else policy.transform(raw)
        if (policy is EmojiPickerPolicy) {
            mainText.typeface = EmojiLibrary.state.value.faceFor(label) ?: holder.font
        }
        val display = if (key == PickerWindow.Key.Symbol) symbolLabel(label, mainText::hasKeyboardGlyph) else label
        mainText.text = display
        isFocusable = true
        contentDescription = display
        setOnClickListener { if (holder.bindingAdapterPosition != RecyclerView.NO_POSITION) commit(label) }
        val swipe = if (policy == SymbolPickerPolicy &&
            prefs.swipeSymbolDirection.getValue() == SwipeSymbolDirection.FuyaoKey
        ) FuyaoKeySwipe.punctuation(raw, profile) else null
        verticalFlick = swipe != null
        swipeEnabled = true
        swipeThresholdY = dp(prefs.richThreshold.getValue().coerceIn(8, 48).toFloat())
        setOnLongClickListener {
            val options = policy.popup(raw) ?: return@setOnLongClickListener false
            parent.requestDisallowInterceptTouchEvent(true)
            updateBounds()
            popup.onPopupAction(PopupAction.ShowKeyboardAction(id, options, bounds))
            false // retain MOVE/UP for the popup selection
        }
        onGestureListener = CustomGestureView.OnGestureListener { _, event ->
            val action = swipe?.action(event.totalY)
            when (event.type) {
                CustomGestureView.GestureType.Down -> {
                    if (preview && prefs.popupOnKeyPress.getValue()) {
                        updateBounds()
                        popup.onPopupAction(PopupAction.PreviewAction(id, display, this))
                    }
                    false
                }
                CustomGestureView.GestureType.Move -> {
                    val focus = PopupAction.ChangeFocusAction(id, event.x, event.y)
                    popup.onPopupAction(focus)
                    if (!focus.outResult && preview && swipe != null && prefs.popupOnKeyPress.getValue()) {
                        popup.onPopupAction(PopupAction.PreviewUpdateAction(id, action?.swipeLabel(context) ?: raw))
                    }
                    focus.outResult
                }
                CustomGestureView.GestureType.Cancel -> {
                    popup.onPopupAction(PopupAction.DismissAction(id))
                    true
                }
                CustomGestureView.GestureType.Up -> {
                    val trigger = PopupAction.TriggerAction(id)
                    popup.onPopupAction(trigger)
                    popup.onPopupAction(PopupAction.DismissAction(id))
                    val selected = trigger.outAction ?: action?.takeUnless { event.consumed }
                    when (selected) {
                        is KeyAction.CommitAction -> commit(selected.text)
                        is KeyAction.CharacterAction -> commit(selected.act)
                        else -> return@OnGestureListener false
                    }
                    true
                }
            }
        }
    }
}
