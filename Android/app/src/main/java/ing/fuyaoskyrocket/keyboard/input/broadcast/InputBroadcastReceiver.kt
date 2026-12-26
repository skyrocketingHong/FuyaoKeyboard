/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.broadcast

import android.view.inputmethod.EditorInfo
import androidx.annotation.DrawableRes
import ing.fuyaoskyrocket.keyboard.core.Action
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlags
import ing.fuyaoskyrocket.keyboard.core.RimeEvent.CandidateListEvent
import ing.fuyaoskyrocket.keyboard.core.RimeEvent.InputPanelEvent
import ing.fuyaoskyrocket.keyboard.core.FormattedText
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import org.mechdancer.dependency.DynamicScope

interface InputBroadcastReceiver {

    fun onScopeSetupFinished(scope: DynamicScope) {}

    fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {}

    fun onClientPreeditUpdate(data: FormattedText) {}

    fun onInputPanelUpdate(data: InputPanelEvent.Data) {}

    fun onImeUpdate(ime: InputMethodEntry) {}

    fun onCandidateUpdate(data: CandidateListEvent.Data) {}

    fun onStatusAreaUpdate(actions: Array<Action>) {}

    fun onSelectionUpdate(start: Int, end: Int) {}

    fun onWindowAttached(window: InputWindow) {}

    fun onWindowDetached(window: InputWindow) {}

    fun onPreeditEmptyStateUpdate(empty: Boolean) {}

    fun onReturnKeyDrawableUpdate(@DrawableRes resourceId: Int) {}

}