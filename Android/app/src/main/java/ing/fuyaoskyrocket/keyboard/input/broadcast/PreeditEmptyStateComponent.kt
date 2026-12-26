/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.broadcast

import ing.fuyaoskyrocket.keyboard.core.FormattedText
import ing.fuyaoskyrocket.keyboard.input.dependency.rimeConnection
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.UniqueComponent
import org.mechdancer.dependency.manager.ManagedHandler
import org.mechdancer.dependency.manager.managedHandler
import org.mechdancer.dependency.manager.must

class PreeditEmptyStateComponent :
    UniqueComponent<PreeditEmptyStateComponent>(), Dependent, ManagedHandler by managedHandler() {

    private val rimeConnection by manager.rimeConnection()
    private val broadcaster: InputBroadcaster by manager.must()
    private val returnKeyDrawable: ReturnKeyDrawableComponent by manager.must()

    var isEmpty: Boolean = true
        private set

    fun updatePreeditEmptyState(
        clientPreedit: FormattedText = rimeConnection.runImmediately { clientPreeditCached },
        preedit: FormattedText = rimeConnection.runImmediately { inputPanelCached.preedit }
    ) {
        val empty = clientPreedit.isEmpty() && preedit.isEmpty()
        if (isEmpty == empty) return
        isEmpty = empty
        broadcaster.onPreeditEmptyStateUpdate(isEmpty)
        returnKeyDrawable.updateDrawableOnPreedit(isEmpty)
    }

}
