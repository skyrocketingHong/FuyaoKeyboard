/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.annotation.CallSuper
import androidx.annotation.DrawableRes
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.children
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.core.KeyStates
import ing.fuyaoskyrocket.keyboard.core.KeySym
import ing.fuyaoskyrocket.keyboard.core.KeySymMapping
import ing.fuyaoskyrocket.keyboard.data.InputFeedbacks
import ing.fuyaoskyrocket.keyboard.data.KeyFeedbackEvent
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView.GestureType
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView.OnGestureListener
import ing.fuyaoskyrocket.keyboard.input.popup.PopupAction
import ing.fuyaoskyrocket.keyboard.input.popup.PopupActionListener
import kotlin.math.absoluteValue
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.leftToRightOf
import splitties.views.dsl.constraintlayout.rightOfParent
import splitties.views.dsl.constraintlayout.rightToLeftOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add

abstract class BaseKeyboard internal constructor(
    context: Context,
    protected val theme: Theme,
    keyLayout: List<KeyboardRow>,
    mainKeyboard: Boolean = false
) : ConstraintLayout(context) {

    var keyActionListener: KeyActionListener? = null

    private val prefs = AppPrefs.getInstance()

    private val popupOnKeyPress by prefs.keyboard.popupOnKeyPress
    private val expandKeypressArea by prefs.keyboard.expandKeypressArea
    private val swipeSymbolDirection by prefs.keyboard.swipeSymbolDirection

    private val spaceSwipeMoveCursor = prefs.keyboard.spaceSwipeMoveCursor
    private val spaceKeys = mutableListOf<KeyView>()
    private val deleteRuler = SwipeDeleteRuler()
    private val spaceSwipeChangeListener = ManagedPreference.OnChangeListener<Boolean> { _, v ->
        spaceKeys.forEach {
            it.swipeEnabled = v || it.verticalFlick
            it.swipeThresholdX = if (v) selectionSwipeThreshold else disabledSwipeThreshold
        }
    }

    var popupActionListener: PopupActionListener? = null

    private val selectionSwipeThreshold = dp(prefs.keyboard.cursorThreshold.getValue().coerceIn(4, 32).toFloat())
    private val inputSwipeThreshold = dp(prefs.keyboard.symbolThreshold.getValue().coerceIn(8, 64).toFloat())
    private val richSwipeThreshold = dp(prefs.keyboard.richThreshold.getValue().coerceIn(8, 48).toFloat())

    // a rather large threshold effectively disables swipe of the direction
    private val disabledSwipeThreshold = dp(800f)

    private val assignedKeyIds = mutableSetOf<Int>()
    private val keyRows: List<ViewGroup>
    private val swipeUpdates = mutableListOf<() -> Unit>()
    private var profile = InputProfile.Simplified
    private var enterIsLiteral = true

    init {
        isMotionEventSplittingEnabled = true
        val faces = KeyboardFaces(context, theme, mainKeyboard)
        keyRows = keyLayout.mapIndexed { rowIndex, layout ->
            val row = layout.left
            val geometry = faces.row(rowIndex, keyLayout.size, layout.right.isEmpty() && row.firstOrNull() is CapsKey)
            if (layout.right.isNotEmpty()) {
                return@mapIndexed SplitKeyRow(context, layout) { createKeyView(it, geometry) }
            }
            val slots = touchSlots(row, expandKeypressArea)
            val keyViews = row.map { createKeyView(it, geometry) }
            // The phone Pinyin layout uses equal-width letters and centers the nine-key row.
            constraintLayout Row@{
                isMotionEventSplittingEnabled = true
                keyViews.forEachIndexed { index, view ->
                    val slot = slots[index]
                    view.layoutMarginLeft = slot.insetLeft
                    view.layoutMarginRight = slot.insetRight
                    add(view, lParams {
                        centerVertically()
                        if (index == 0) {
                            leftOfParent()
                            horizontalChainStyle = LayoutParams.CHAIN_PACKED
                        } else {
                            leftToRightOf(keyViews[index - 1])
                        }
                        if (index == keyViews.size - 1) {
                            rightOfParent()
                            // for RTL
                            horizontalChainStyle = LayoutParams.CHAIN_PACKED
                        } else {
                            rightToLeftOf(keyViews[index + 1])
                        }
                        matchConstraintPercentWidth = slot.width
                    })
                }
            }
        }
        keyRows.forEachIndexed { index, row ->
            add(row, lParams {
                verticalWeight = 1f
                if (index == 0) topOfParent()
                else below(keyRows[index - 1])
                if (index == keyRows.size - 1) bottomOfParent()
                else above(keyRows[index + 1])
                centerHorizontally()
            })
        }
        spaceSwipeMoveCursor.registerOnChangeListener(spaceSwipeChangeListener)
    }

    private fun createKeyView(def: KeyDef, row: KeyRowGeometry): KeyView {
        return when (def.appearance) {
            is KeyDef.Appearance.Text -> TextKeyView(context, theme, def.appearance, row)
            is KeyDef.Appearance.Image -> ImageKeyView(context, theme, def.appearance, row)
        }.apply {
            // Long presses and concurrent key previews are keyed by view ID, including in split rows.
            if (id == View.NO_ID || !assignedKeyIds.add(id)) id = View.generateViewId()
            fun labelHold(label: Int) {
                ViewCompat.replaceAccessibilityAction(
                    this,
                    AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                    context.getString(label)
                ) { view, _ -> view.performLongClick() }
            }
            when (def) {
                is EmojiKey -> {
                    contentDescription = context.getString(R.string.picker_emoji)
                    labelHold(def.hold.stringRes)
                }
                is LanguageKey -> contentDescription = context.getString(prefs.keyboard.langSwitchKeyBehavior.getValue().stringRes)
                is LayoutSwitchKey -> if (def.holdForSymbols) labelHold(R.string.picker_symbols)
                is VoiceKey -> contentDescription = context.getString(R.string.voice_input_title)
                is HideKeyboardKey -> {
                    contentDescription = context.getString(R.string.hide_keyboard)
                    labelHold(R.string.landscape_layout)
                    setOnLongClickListener { anchor ->
                        onAction(KeyAction.ShowLayouts(anchor))
                        true
                    }
                }
            }
            soundEffect = when (def) {
                is SpaceKey -> InputFeedbacks.SoundEffect.SpaceBar
                is MiniSpaceKey -> InputFeedbacks.SoundEffect.SpaceBar
                is BackspaceKey -> InputFeedbacks.SoundEffect.Delete
                is ReturnKey -> InputFeedbacks.SoundEffect.Return
                else -> InputFeedbacks.SoundEffect.Standard
            }
            val rich = swipeSymbolDirection == SwipeSymbolDirection.FuyaoKey
            var mappedSwipe = if (rich) FuyaoKeySwipe.forKey(def, profile, enterIsLiteral) else null
            face.showSwipeHints(mappedSwipe)
            if (rich && (mappedSwipe != null || def is ReturnKey)) {
                swipeUpdates.add {
                    val next = FuyaoKeySwipe.forKey(def, profile, enterIsLiteral)
                    if (next != mappedSwipe) {
                        mappedSwipe = next
                        face.showSwipeHints(next)
                        verticalFlick = next != null
                    }
                }
                swipeEnabled = true
                swipeThresholdX = disabledSwipeThreshold
                verticalFlick = mappedSwipe != null
                swipeThresholdY = richSwipeThreshold
                onGestureListener = OnGestureListener { _, event ->
                    if (event.type != GestureType.Up || event.consumed) return@OnGestureListener false
                    val action = mappedSwipe?.action(event.totalY) ?: return@OnGestureListener false
                    onAction(action, KeyActionListener.Source.Popup)
                    true
                }
            }
            if (def is SpaceKey) {
                spaceKeys.add(this)
                verticalFlick = swipeSymbolDirection == SwipeSymbolDirection.FuyaoKey
                swipeEnabled = spaceSwipeMoveCursor.getValue() || verticalFlick
                swipeRepeatEnabled = true
                swipeThresholdX = if (spaceSwipeMoveCursor.getValue()) selectionSwipeThreshold else disabledSwipeThreshold
                swipeThresholdY = if (verticalFlick) richSwipeThreshold else disabledSwipeThreshold
                onGestureListener = OnGestureListener { view, event ->
                    when (event.type) {
                        GestureType.Up -> {
                            if (event.consumed || !verticalFlick || event.totalY >= 0) false
                            else {
                                onAction(KeyAction.SecondCandidate)
                                true
                            }
                        }
                        GestureType.Move -> when (val count = if (event.totalY != 0) 0 else event.countX) {
                            0 -> false
                            else -> {
                                val sym =
                                    if (count > 0) KeySymMapping.KeySym_Right else KeySymMapping.KeySym_Left
                                val action = KeyAction.SymAction(KeySym(sym), KeyStates.Virtual)
                                repeat(count.absoluteValue) { onAction(action) }
                                InputFeedbacks.hapticFeedback(view, KeyFeedbackEvent.Repeat)
                                true
                            }
                        }
                        else -> false
                    }
                }
            } else if (def is BackspaceKey) {
                bindSwipeDelete()
            }
            def.behaviors.forEach {
                when (it) {
                    is KeyDef.Behavior.Press -> {
                        setOnClickListener { _ ->
                            if (dispatchingTouchClick && (def is AlphabetKey || def is BackspaceKey)) {
                                onAction(it.action, KeyActionListener.Source.Tap(this, expandKeypressArea))
                            } else onAction(it.action)
                        }
                    }
                    is KeyDef.Behavior.LongPress -> {
                        setOnLongClickListener { _ ->
                            if (def is SpaceKey && prefs.keyboard.spaceKeyLongPressBehavior.getValue() == SpaceLongPressBehavior.Dictate) {
                                if (!hasTouch) return@setOnLongClickListener false
                                onHoldEnd = { cancelled -> onAction(KeyAction.EndSpaceHold(cancelled)) }
                            }
                            onAction(it.action)
                            true
                        }
                    }
                    is KeyDef.Behavior.Repeat -> {
                        repeatEnabled = true
                        val action = it.action
                        onRepeatListener = {
                            if (def is BackspaceKey) onAction(action, KeyActionListener.Source.Repeat(this))
                            else onAction(action)
                        }
                    }
                    is KeyDef.Behavior.Swipe -> {
                        if (mappedSwipe != null) return@forEach
                        swipeEnabled = true
                        swipeThresholdX = disabledSwipeThreshold
                        swipeThresholdY = inputSwipeThreshold
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        onGestureListener = OnGestureListener { view, event ->
                            when (event.type) {
                                GestureType.Up -> {
                                    if (!event.consumed && swipeSymbolDirection.checkY(event.totalY)) {
                                        onAction(it.action)
                                        true
                                    } else {
                                        false
                                    }
                                }
                                else -> false
                            } || oldOnGestureListener.onGesture(view, event)
                        }
                    }
                    is KeyDef.Behavior.DoubleTap -> {
                        doubleTapEnabled = true
                        onDoubleTapListener = { _ ->
                            onAction(it.action)
                        }
                    }
                }
            }
            def.popup?.forEach {
                when (it) {
                    // TODO: gesture processing middleware
                    is KeyDef.Popup.Menu -> {
                        setOnLongClickListener { view ->
                            view as KeyView
                            onPopupAction(PopupAction.ShowMenuAction(view.id, it, view.bounds))
                            // do not consume this LongClick gesture
                            false
                        }
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        swipeEnabled = true
                        onGestureListener = OnGestureListener { view, event ->
                            view as KeyView
                            when (event.type) {
                                GestureType.Move -> {
                                    onPopupChangeFocus(view.id, event.x, event.y)
                                }
                                GestureType.Cancel -> {
                                    onPopupAction(PopupAction.DismissAction(view.id))
                                    true
                                }
                                GestureType.Up -> {
                                    onPopupTrigger(view.id)
                                }
                                else -> false
                            } || oldOnGestureListener.onGesture(view, event)
                        }
                    }
                    is KeyDef.Popup.Keyboard -> {
                        setOnLongClickListener { view ->
                            view as KeyView
                            onPopupAction(PopupAction.ShowKeyboardAction(view.id, it, view.bounds))
                            // do not consume this LongClick gesture
                            false
                        }
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        swipeEnabled = true
                        onGestureListener = OnGestureListener { view, event ->
                            view as KeyView
                            when (event.type) {
                                GestureType.Move -> {
                                    onPopupChangeFocus(view.id, event.x, event.y)
                                }
                                GestureType.Cancel -> {
                                    onPopupAction(PopupAction.DismissAction(view.id))
                                    true
                                }
                                GestureType.Up -> {
                                    onPopupTrigger(view.id)
                                }
                                else -> false
                            } || oldOnGestureListener.onGesture(view, event)
                        }
                    }
                    is KeyDef.Popup.AltPreview -> {
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        onGestureListener = OnGestureListener { view, event ->
                            view as KeyView
                            if (popupOnKeyPress) {
                                when (event.type) {
                                    GestureType.Down -> onPopupAction(
                                        PopupAction.PreviewAction(view.id, it.content, view)
                                    )
                                    GestureType.Move -> {
                                        val text = mappedSwipe?.action(event.totalY)?.swipeLabel(context)
                                            ?: if (swipeSymbolDirection.checkY(event.totalY)) it.alternative else it.content
                                        onPopupAction(
                                            PopupAction.PreviewUpdateAction(view.id, text)
                                        )
                                    }
                                    GestureType.Up, GestureType.Cancel -> {
                                        onPopupAction(PopupAction.DismissAction(view.id))
                                    }
                                }
                            }
                            // never consume gesture in preview popup
                            oldOnGestureListener.onGesture(view, event)
                        }
                    }
                    is KeyDef.Popup.Preview -> {
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        onGestureListener = OnGestureListener { view, event ->
                            view as KeyView
                            if (popupOnKeyPress) {
                                when (event.type) {
                                    GestureType.Down -> onPopupAction(
                                        PopupAction.PreviewAction(view.id, it.content, view)
                                    )
                                    GestureType.Up, GestureType.Cancel -> {
                                        onPopupAction(PopupAction.DismissAction(view.id))
                                    }
                                    GestureType.Move -> if (mappedSwipe != null) {
                                        val label = mappedSwipe?.action(event.totalY)?.swipeLabel(context) ?: it.content
                                        onPopupAction(PopupAction.PreviewUpdateAction(view.id, label))
                                    }
                                }
                            }
                            // never consume gesture in preview popup
                            oldOnGestureListener.onGesture(view, event)
                        }
                    }
                }
            }
        }
    }

    private fun KeyView.bindSwipeDelete() {
        swipeEnabled = true
        swipeRepeatEnabled = true
        swipeThresholdY = disabledSwipeThreshold
        var origin = 0f
        var byWord = true
        var spacing = 0f
        var drag: KeyAction.SwipeDelete? = null
        var distance = 0f

        fun finish(cancelled: Boolean) {
            val action = drag ?: return
            drag = null
            action.end(cancelled)
            deleteRuler.hide(animate = !cancelled)
        }

        fun update(action: KeyAction.SwipeDelete, moving: Boolean) {
            if (action.move(distance, swipeThresholdX, spacing) && moving) {
                InputFeedbacks.hapticFeedback(this, KeyFeedbackEvent.Repeat)
            }
            if (moving && (action.preparing || action.limit > 0)) {
                // Follow the finger immediately. Only confirmed steps select text and vibrate.
                val offset = if (action.preparing) distance else distance.coerceAtMost(action.limit * spacing)
                deleteRuler.show(this, offset, spacing)
            }
        }

        fun move(x: Float, moving: Boolean) {
            distance = (if (swipeDeleteToRight) x - origin else origin - x).coerceAtLeast(0f)
            if (drag == null && moving && distance >= swipeThresholdX) {
                val action = KeyAction.SwipeDelete(byWord)
                drag = action
                onHoldEnd = { cancelled -> if (cancelled) finish(true) }
                action.refresh = {
                    if (action.limit == 0) deleteRuler.hide(animate = false)
                    else update(action, true)
                }
                onAction(action)
            }
            drag?.let { update(it, moving) }
        }

        onGestureListener = OnGestureListener { _, event ->
            when (event.type) {
                GestureType.Down -> {
                    origin = event.x
                    byWord = prefs.keyboard.swipeDeleteByWord.getValue()
                    swipeThresholdX = if (byWord) dp(12f) else selectionSwipeThreshold
                    spacing = if (byWord) dp(44f) else selectionSwipeThreshold
                }
                GestureType.Move -> move(event.x, true)
                GestureType.Up -> {
                    move(event.x, false)
                    finish(false)
                }
                GestureType.Cancel -> finish(true)
            }
            drag != null
        }
    }

    @CallSuper
    protected open fun onAction(
        action: KeyAction,
        source: KeyActionListener.Source = KeyActionListener.Source.Keyboard
    ) {
        keyActionListener?.onKeyAction(action, source)
    }

    @CallSuper
    protected open fun onPopupAction(action: PopupAction) {
        popupActionListener?.onPopupAction(action)
    }

    private fun onPopupChangeFocus(viewId: Int, x: Float, y: Float): Boolean {
        val changeFocusAction = PopupAction.ChangeFocusAction(viewId, x, y)
        popupActionListener?.onPopupAction(changeFocusAction)
        return changeFocusAction.outResult
    }

    private fun onPopupTrigger(viewId: Int): Boolean {
        val triggerAction = PopupAction.TriggerAction(viewId)
        // ask popup keyboard whether there's a pending KeyAction
        onPopupAction(triggerAction)
        val action = triggerAction.outAction ?: return false
        onAction(action, KeyActionListener.Source.Popup)
        onPopupAction(PopupAction.DismissAction(viewId))
        return true
    }

    open fun onAttach() {
        // do nothing by default
    }

    open fun onReturnDrawableUpdate(@DrawableRes returnDrawable: Int) {
        val literal = returnDrawable == R.drawable.ic_ms_keyboard_return
        if (literal != enterIsLiteral) {
            enterIsLiteral = literal
            swipeUpdates.forEach { it() }
        }
    }

    open fun onInputMethodUpdate(ime: InputMethodEntry) {
        val next = ime.profile()
        if (next != profile) {
            profile = next
            swipeUpdates.forEach { it() }
        }
    }

    open fun onDetach() {
        deleteRuler.hide(animate = false)
        keyRows.forEach { row ->
            row.children.filterIsInstance<KeyView>().forEach { it.cancelGestures() }
        }
    }

}
