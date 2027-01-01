/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.bar

import ing.fuyaoskyrocket.keyboard.input.bar.ExpandButtonStateMachine.BooleanKey.ExpandedCandidatesEmpty
import ing.fuyaoskyrocket.keyboard.input.bar.ExpandButtonStateMachine.State.ClickToAttachWindow
import ing.fuyaoskyrocket.keyboard.input.bar.ExpandButtonStateMachine.State.ClickToDetachWindow
import ing.fuyaoskyrocket.keyboard.input.bar.ExpandButtonStateMachine.State.Hidden
import ing.fuyaoskyrocket.keyboard.utils.BuildTransitionEvent
import ing.fuyaoskyrocket.keyboard.utils.EventStateMachine
import ing.fuyaoskyrocket.keyboard.utils.TransitionBuildBlock


object ExpandButtonStateMachine {
    enum class State {
        ClickToAttachWindow,
        ClickToDetachWindow,
        Hidden
    }

    enum class BooleanKey : EventStateMachine.BooleanStateKey {
        ExpandedCandidatesEmpty
    }

    enum class TransitionEvent(val builder: TransitionBuildBlock<State, BooleanKey>) :
        EventStateMachine.TransitionEvent<State, BooleanKey> by BuildTransitionEvent(builder) {
        ExpandedCandidatesUpdated({
            from(Hidden) transitTo ClickToAttachWindow on (ExpandedCandidatesEmpty to false)
            from(ClickToAttachWindow) transitTo Hidden on (ExpandedCandidatesEmpty to true)
        }),
        ExpandedCandidatesAttached({
            from(ClickToAttachWindow) transitTo ClickToDetachWindow
        }),
        ExpandedCandidatesDetached({
            from(ClickToDetachWindow) transitTo Hidden on (ExpandedCandidatesEmpty to true)
            from(ClickToDetachWindow) transitTo ClickToAttachWindow on (ExpandedCandidatesEmpty to false)
        });
    }

    fun new(block: (State) -> Unit) =
        EventStateMachine<State, TransitionEvent, BooleanKey>(
            initialState =  Hidden,
            externalBooleanStates = mutableMapOf(
                ExpandedCandidatesEmpty to true
            )
        ).apply {
            onNewStateListener = block
        }
}

