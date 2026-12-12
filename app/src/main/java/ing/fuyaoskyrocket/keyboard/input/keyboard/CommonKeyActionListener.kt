/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import ing.fuyaoskyrocket.keyboard.daemon.launchOnReady
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.broadcast.PreeditEmptyStateComponent
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.HorizontalCandidateComponent
import ing.fuyaoskyrocket.keyboard.input.dependency.context
import ing.fuyaoskyrocket.keyboard.input.dependency.rimeConnection
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dialog.AddMoreInputMethodsPrompt
import ing.fuyaoskyrocket.keyboard.input.dialog.InputMethodPickerDialog
import ing.fuyaoskyrocket.keyboard.input.keyboard.CommonKeyActionListener.BackspaceSwipeState.Reset
import ing.fuyaoskyrocket.keyboard.input.keyboard.CommonKeyActionListener.BackspaceSwipeState.Selection
import ing.fuyaoskyrocket.keyboard.input.keyboard.CommonKeyActionListener.BackspaceSwipeState.Stopped
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction.CommitAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction.DeleteSelectionAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction.CharacterAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction.LangSwitchAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction.MoveSelectionAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction.PickerSwitchAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction.ShowInputMethodPickerAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction.SpaceLongPressAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction.SymAction
import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import ing.fuyaoskyrocket.keyboard.utils.switchToNextIME
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.UniqueComponent
import org.mechdancer.dependency.manager.ManagedHandler
import org.mechdancer.dependency.manager.managedHandler
import org.mechdancer.dependency.manager.must

class CommonKeyActionListener :
    UniqueComponent<CommonKeyActionListener>(), Dependent, ManagedHandler by managedHandler() {

    enum class BackspaceSwipeState {
        Stopped, Selection, Reset
    }

    private val context by manager.context()
    private val rimeConnection by manager.rimeConnection()
    private val service by manager.inputMethodService()
    private val preeditState: PreeditEmptyStateComponent by manager.must()
    private val horizontalCandidate: HorizontalCandidateComponent by manager.must()
    private val windowManager: InputWindowManager by manager.must()

    private var lastPickerType by AppPrefs.getInstance().internal.lastPickerType

    private val kbdPrefs = AppPrefs.getInstance().keyboard

    private val spaceKeyLongPressBehavior by kbdPrefs.spaceKeyLongPressBehavior
    private val langSwitchKeyBehavior by kbdPrefs.langSwitchKeyBehavior

    private var backspaceSwipeState = Stopped

    // there should be a new Rime API for this
    private fun showInputMethodPicker() {
        rimeConnection.launchOnReady {
            service.lifecycleScope.launch {
                service.showDialog(InputMethodPickerDialog.build(it, service, context))
            }
        }
    }

    val listener by lazy {
        KeyActionListener { action, _ ->
            when (action) {
                is CharacterAction -> service.postRimeJob {
                    sendKey(action.act, action.states.states, action.code)
                }
                is SymAction -> service.postRimeJob {
                    sendKey(action.sym, action.states)
                }
                is CommitAction -> service.postRimeJob { commitLiteral(action.text) }
                KeyAction.Copy -> service.currentInputConnection?.performContextMenuAction(android.R.id.copy)
                KeyAction.Paste -> service.currentInputConnection?.performContextMenuAction(android.R.id.paste)
                KeyAction.SecondCandidate -> service.postRimeJob { selectOnCurrentPage(1) }
                KeyAction.Enter -> service.postRimeJob { sendEditorKey(KeyEvent.KEYCODE_ENTER) }
                KeyAction.Tab -> service.postRimeJob { sendEditorKey(KeyEvent.KEYCODE_TAB) }
                is LangSwitchAction -> {
                    when (langSwitchKeyBehavior) {
                        LangSwitchBehavior.Enumerate -> {
                            service.postRimeJob {
                                if (enabledIme().size < 2) {
                                    service.lifecycleScope.launch {
                                        service.showDialog(AddMoreInputMethodsPrompt.build(context))
                                    }
                                } else {
                                    enumerateIme()
                                }
                            }
                        }
                        LangSwitchBehavior.ToggleActivate -> {
                            service.postRimeJob {
                                toggleIme()
                            }
                        }
                        LangSwitchBehavior.NextInputMethodApp -> {
                            service.switchToNextIME()
                        }
                    }
                }
                is ShowInputMethodPickerAction -> showInputMethodPicker()
                is MoveSelectionAction -> {
                    when (backspaceSwipeState) {
                        Stopped -> {
                            backspaceSwipeState = if (
                                preeditState.isEmpty &&
                                horizontalCandidate.adapter.total <= 0 // total is -1 on initialization
                            ) {
                                service.applySelectionOffset(action.start, action.end)
                                Selection
                            } else {
                                Reset
                            }
                        }
                        Selection -> {
                            service.applySelectionOffset(action.start, action.end)
                        }
                        Reset -> {}
                    }
                }
                KeyAction.CancelSelection -> {
                    if (backspaceSwipeState == Selection) service.cancelSelection()
                    backspaceSwipeState = Stopped
                }
                is DeleteSelectionAction -> {
                    when (backspaceSwipeState) {
                        Stopped -> {}
                        Selection -> service.deleteSelection()
                        Reset -> if (action.totalCnt < 0) { // swipe left
                            service.postRimeJob { reset() }
                        }
                    }
                    backspaceSwipeState = Stopped
                }
                is PickerSwitchAction -> {
                    // update lastSymbolType only when specified explicitly
                    val key = action.key?.also { k -> lastPickerType = k.name }
                        ?: runCatching { PickerWindow.Key.valueOf(lastPickerType) }.getOrNull()
                        ?: PickerWindow.Key.Emoji
                    ContextCompat.getMainExecutor(service).execute {
                        windowManager.attachWindow(key)
                    }
                }
                is SpaceLongPressAction -> {
                    when (spaceKeyLongPressBehavior) {
                        SpaceLongPressBehavior.None -> {}
                        SpaceLongPressBehavior.Enumerate -> service.postRimeJob {
                            enumerateIme()
                        }
                        SpaceLongPressBehavior.ToggleActivate -> service.postRimeJob {
                            toggleIme()
                        }
                        SpaceLongPressBehavior.ShowPicker -> showInputMethodPicker()
                    }
                }
                else -> {}
            }
        }
    }
}
