/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlags
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.bar.KawaiiBarComponent
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcastReceiver
import ing.fuyaoskyrocket.keyboard.input.broadcast.ReturnKeyDrawableComponent
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dependency.rimeConnection
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow
import ing.fuyaoskyrocket.keyboard.input.popup.PopupActionListener
import ing.fuyaoskyrocket.keyboard.input.popup.PopupComponent
import ing.fuyaoskyrocket.keyboard.input.status.StatusAreaWindow
import ing.fuyaoskyrocket.keyboard.input.wm.EssentialWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import org.mechdancer.dependency.manager.must
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent

class KeyboardWindow : InputWindow.SimpleInputWindow<KeyboardWindow>(), EssentialWindow,
    InputBroadcastReceiver {

    private val service by manager.inputMethodService()
    private val rimeConnection by manager.rimeConnection()
    private val theme by manager.theme()
    private val commonKeyActionListener: CommonKeyActionListener by manager.must()
    private val windowManager: InputWindowManager by manager.must()
    private val popup: PopupComponent by manager.must()
    private val bar: KawaiiBarComponent by manager.must()
    private val returnKeyDrawable: ReturnKeyDrawableComponent by manager.must()

    companion object : EssentialWindow.Key

    override val key: EssentialWindow.Key
        get() = KeyboardWindow

    // Keyboard and picker exchange their content directly.
    override fun animateEnter(lastWindow: InputWindow) = lastWindow !is PickerWindow
    override fun animateExit(nextWindow: InputWindow) = nextWindow !is PickerWindow

    private lateinit var keyboardView: FrameLayout

    private val keyboards: HashMap<String, BaseKeyboard> by lazy {
        hashMapOf(
            TextKeyboard.Name to TextKeyboard(context, theme),
            NumberKeyboard.Name to NumberKeyboard(context, theme)
        )
    }
    private var currentKeyboardName = ""
    private var lastSymbolType: String by AppPrefs.getInstance().internal.lastSymbolLayout

    private val currentKeyboard: BaseKeyboard? get() = keyboards[currentKeyboardName]

    private val keyActionListener = KeyActionListener { it, source ->
        when (it) {
            is KeyAction.LayoutSwitchAction -> switchLayout(it.act)
            KeyAction.HideKeyboard -> service.requestHideSelf(0)
            KeyAction.VoiceInput -> service.toggleDockVoice()
            is KeyAction.ShowLayouts -> bar.showLandscapeLayouts(it.view)
            else -> commonKeyActionListener.listener.onKeyAction(it, source)
        }
    }

    private val popupActionListener: PopupActionListener by lazy {
        popup.listener
    }

    // This will be called EXACTLY ONCE
    override fun onCreateView(): View {
        keyboardView = context.frameLayout(R.id.keyboard_view)
        attachLayout(TextKeyboard.Name)
        return keyboardView
    }

    private fun detachCurrentLayout() {
        currentKeyboard?.also {
            it.onDetach()
            keyboardView.removeView(it)
            it.keyActionListener = null
            it.popupActionListener = null
        }
    }

    private fun attachLayout(target: String) {
        currentKeyboardName = target
        currentKeyboard?.let {
            it.keyActionListener = keyActionListener
            it.popupActionListener = popupActionListener
            keyboardView.apply { add(it, lParams(matchParent, matchParent)) }
            it.onAttach()
            it.onReturnDrawableUpdate(returnKeyDrawable.resourceId)
            it.onInputMethodUpdate(rimeConnection.runImmediately { inputMethodEntryCached })
        }
    }

    fun switchLayout(to: String) {
        val target = to.ifEmpty { lastSymbolType }
        ContextCompat.getMainExecutor(service).execute {
            if (keyboards.containsKey(target)) {
                if (target != TextKeyboard.Name) lastSymbolType = target
                activateKeyboard(target)
            } else {
                lastSymbolType = PickerWindow.Key.Symbol.name
                windowManager.attachWindow(PickerWindow.Key.Symbol)
            }
        }
    }

    // Input broadcasts already run on the UI thread. Apply the layout before restoring Shift.
    private fun activateKeyboard(target: String) {
        if (target == currentKeyboardName) return
        detachCurrentLayout()
        attachLayout(target)
        if (windowManager.isAttached(this)) notifyBarLayoutChanged()
    }

    internal data class KeyState(
        val profileLayout: String, val layout: String, val caps: TextKeyboard.CapsState
    ) {
        fun forProfile(next: String) = takeIf { profileLayout == next }
    }

    internal fun keyState() = KeyState(
        profileLayout, currentKeyboardName,
        (currentKeyboard as? TextKeyboard)?.capsState ?: TextKeyboard.CapsState.None
    )

    internal fun restoreKeys(state: KeyState) {
        val saved = state.forProfile(profileLayout) ?: return
        activateKeyboard(saved.layout)
        (currentKeyboard as? TextKeyboard)?.restoreCaps(saved.caps)
    }

    private val voiceKey by lazy { keyboards[TextKeyboard.Name]?.findViewById<ImageKeyView>(R.id.button_voice) }

    internal fun setRestricted(restricted: Boolean) {
        voiceKey?.isEnabled = !restricted
    }

    internal fun recording(active: Boolean) {
        voiceKey?.apply {
            setIcon(if (active) R.drawable.ic_ms_stop_circle_filled else R.drawable.ic_ms_mic)
            contentDescription = context.getString(if (active) R.string.voice_stop else R.string.voice_input_title)
        }
    }

    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {
        numericEditor = when (info.inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE -> true
            else -> false
        }
        val ime = rimeConnection.runImmediately { inputMethodEntryCached }
        profileLayout = layoutForInput(ime, numericEditor)
        activateKeyboard(profileLayout)
    }

    internal fun useProfileLayout() {
        val ime = rimeConnection.runImmediately { inputMethodEntryCached }
        profileLayout = layoutForInput(ime, numericEditor)
        activateKeyboard(profileLayout)
    }

    private var numericEditor = false
    private var profileLayout = TextKeyboard.Name

    override fun onImeUpdate(ime: InputMethodEntry) {
        val next = layoutForInput(ime, numericEditor)
        if (next != profileLayout) {
            profileLayout = next
            activateKeyboard(next)
        }
        currentKeyboard?.onInputMethodUpdate(ime)
    }

    override fun onReturnKeyDrawableUpdate(resourceId: Int) {
        currentKeyboard?.onReturnDrawableUpdate(resourceId)
    }

    internal var resumeAfterVoice = false

    override fun onAttached() {
        currentKeyboard?.let {
            it.keyActionListener = keyActionListener
            it.popupActionListener = popupActionListener
            val resumeKeys = resumeAfterVoice || windowManager.currentWindow is StatusAreaWindow
            if (it !is TextKeyboard || !resumeKeys) it.onAttach()
        }
        resumeAfterVoice = false
        notifyBarLayoutChanged()
    }

    override fun onDetached() {
        // Expanding candidates replaces this panel, not the IME or the live microphone session.
        service.endSpaceHold(cancelled = true)
        currentKeyboard?.let {
            it.onDetach()
            it.keyActionListener = null
            it.popupActionListener = null
        }
        popup.dismissAll()
    }

    // Call this when
    // 1) the keyboard window was newly attached
    // 2) currently keyboard window is attached and switchLayout was used
    private fun notifyBarLayoutChanged() {
        bar.onKeyboardLayoutSwitched(currentKeyboardName == NumberKeyboard.Name)
    }
}
