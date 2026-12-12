/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.picker

import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import kotlin.math.roundToInt
import ing.fuyaoskyrocket.keyboard.input.usesGboardControls
import android.widget.LinearLayout
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiLibrary
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.AutoScaleTextView
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView.OnGestureListener
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction.CommitAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction.CharacterAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyActionListener
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyActionListener.Source
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef
import ing.fuyaoskyrocket.keyboard.input.keyboard.FuyaoKeySwipe
import ing.fuyaoskyrocket.keyboard.input.keyboard.SwipeSymbolDirection
import ing.fuyaoskyrocket.keyboard.input.keyboard.swipeLabel
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance.Border
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance.Variant
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyView
import ing.fuyaoskyrocket.keyboard.input.keyboard.TextKeyView
import ing.fuyaoskyrocket.keyboard.input.popup.PopupAction
import ing.fuyaoskyrocket.keyboard.input.popup.PopupActionListener
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.bottomToTopOf
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.leftToRightOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.constraintlayout.topToBottomOf
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.wrapContent

class PickerPageUi(
    override val ctx: Context,
    theme: Theme,
    density: Density,
    bordered: Boolean = false
) : Ui {

    class Density(
        val columnCount: Int,
        val textSize: Float,
        val autoScale: Boolean = false,
        val lastRowCount: Int = columnCount,
    ) {
        val pageSize = columnCount * 2 + lastRowCount

        companion object {
            val High = Density(8, 21f)
            val Medium = Density(7, 24f)
            val Low = Density(4, 19f, autoScale = true)
            val Symbols = Density(10, 21f, lastRowCount = 7)

            fun emoji(fontScale: Float): Density {
                val columns = (9f / fontScale.coerceAtLeast(1f)).roundToInt().coerceIn(5, 9)
                return Density(columns, 23.5f * 9f / columns, autoScale = true)
            }
        }
    }

    private val popupOnKeyPress by AppPrefs.getInstance().keyboard.popupOnKeyPress

    var keyActionListener: KeyActionListener? = null
    var popupActionListener: PopupActionListener? = null

    private val keyAppearance = Appearance.Text(
        displayText = "",
        textSize = density.textSize,
        variant = Variant.Normal,
        border = if (bordered) Border.On else Border.Off
    )

    private val keyViews = Array(density.pageSize) {
        TextKeyView(ctx, theme, keyAppearance).apply {
            mainText.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            if (density.autoScale) {
                mainText.apply {
                    scaleMode = AutoScaleTextView.Mode.Proportional
                    if (!theme.usesGboardControls) setPadding(hMargin, vMargin, hMargin, vMargin)
                }
            }
        }
    }

    private val emptyView = textView {
        applyKeyboardFont()
        setText(R.string.picker_recent_empty)
        setTextColor(theme.keyTextColor)
        gravity = Gravity.CENTER
        isVisible = false
    }

    override val root = constraintLayout {
        setPaddingRelative(ctx.dp(4), 0, ctx.dp(4), 0)
        val rows = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            keyViews.asList().chunked(density.columnCount).forEach { keys ->
                val row = LinearLayout(ctx).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    weightSum = density.columnCount.toFloat()
                    keys.forEach { key -> addView(key, LinearLayout.LayoutParams(0, matchParent, 1f)) }
                }
                addView(row, LinearLayout.LayoutParams(matchParent, 0, 1f))
            }
        }
        add(rows, lParams(matchParent, matchParent))
        add(emptyView, lParams(wrapContent, wrapContent) {
            centerHorizontally()
            centerVertically()
        })
        layoutParams = ViewGroup.LayoutParams(matchParent, matchParent)
    }

    fun setItems(items: List<String>, policy: PickerPolicy? = null, emoji: Boolean = policy is EmojiPickerPolicy) {
        emptyView.isVisible = items.isEmpty()
        keyViews.forEachIndexed { i, keyView ->
            val item = items.getOrNull(i)
            val transformed = item?.let { policy?.transform(it) ?: it }
            keyView.apply {
                isInvisible = item == null
                isEnabled = item != null
                isFocusable = item != null
                importantForAccessibility = if (item == null) View.IMPORTANT_FOR_ACCESSIBILITY_NO
                else View.IMPORTANT_FOR_ACCESSIBILITY_YES
                if (emoji) {
                    val tonedRecent = policy == null && item != null &&
                        item.codePoints().anyMatch { it in 0x1F3FB..0x1F3FF }
                    mainText.typeface = if (tonedRecent) null else EmojiLibrary.state.value.typeface
                }
                mainText.text = transformed.orEmpty()
                contentDescription = transformed
                setOnClickListener(transformed?.let { value -> View.OnClickListener { onItemClick(value) } })
                swipeEnabled = item != null && policy != null
                if (item == null || policy == null) {
                    setOnLongClickListener(null)
                    onGestureListener = null
                } else {
                    val swipe = if (policy == SymbolPickerPolicy &&
                        AppPrefs.getInstance().keyboard.swipeSymbolDirection.getValue() == SwipeSymbolDirection.FuyaoKey
                    ) FuyaoKeySwipe.punctuation(item) else null
                    verticalFlick = swipe != null
                    swipeThresholdY = dp(18f)
                    setOnLongClickListener {
                        val popup = policy.popup(item) ?: return@setOnLongClickListener false
                        onItemLongClick(this, popup)
                        false
                    }
                    onGestureListener = OnGestureListener { _, event ->
                        when (event.type) {
                            CustomGestureView.GestureType.Down -> {
                                onPopupShow(this, transformed ?: item)
                                // Let the pager intercept a horizontal swipe.
                                false
                            }
                            CustomGestureView.GestureType.Move -> {
                                if (onPopupChangeFocus(id, event.x, event.y)) true else {
                                    if (swipe != null && popupOnKeyPress) {
                                        val text = swipe.action(event.totalY)?.swipeLabel(context) ?: item
                                        onPopupAction(PopupAction.PreviewUpdateAction(id, text))
                                    }
                                    false
                                }
                            }
                            CustomGestureView.GestureType.Cancel -> {
                                onPopupAction(PopupAction.DismissAction(id))
                                true
                            }
                            CustomGestureView.GestureType.Up -> {
                                val selected = onPopupTrigger(id)
                                onPopupAction(PopupAction.DismissAction(id))
                                val action = swipe?.action(event.totalY)
                                if (!selected && !event.consumed && action != null) {
                                    keyActionListener?.onKeyAction(action, Source.Popup)
                                    true
                                } else selected
                            }
                        }
                    }
                }
            }
        }
    }

    private fun onItemClick(item: String) {
        keyActionListener?.onKeyAction(CommitAction(item), Source.Keyboard)
    }

    private fun onPopupAction(action: PopupAction) {
        popupActionListener?.onPopupAction(action)
    }

    private fun onItemLongClick(view: KeyView, popup: KeyDef.Popup.Keyboard) {
        // The selected page may have moved in the pager since the last layout.
        view.updateBounds()
        onPopupAction(PopupAction.ShowKeyboardAction(view.id, popup, view.bounds))
    }

    private fun onPopupShow(view: KeyView, item: String) {
        if (!popupOnKeyPress) return
        view.updateBounds()
        onPopupAction(PopupAction.PreviewAction(view.id, item, view.bounds))
    }

    private fun onPopupChangeFocus(viewId: Int, x: Float, y: Float): Boolean {
        val changeFocusAction = PopupAction.ChangeFocusAction(viewId, x, y)
        onPopupAction(changeFocusAction)
        return changeFocusAction.outResult
    }

    private fun onPopupTrigger(viewId: Int): Boolean {
        val triggerAction = PopupAction.TriggerAction(viewId)
        onPopupAction(triggerAction)
        when (val action = triggerAction.outAction) {
            is CharacterAction -> onItemClick(action.act)
            is CommitAction -> onItemClick(action.text)
            else -> return false
        }
        return true
    }
}
