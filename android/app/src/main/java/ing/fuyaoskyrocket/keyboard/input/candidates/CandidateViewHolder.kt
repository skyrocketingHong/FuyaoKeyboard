/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024-2026 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.candidates

import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.core.CandidateWord

class CandidateViewHolder(val ui: CandidateItemUi) : RecyclerView.ViewHolder(ui.root) {
    var idx = -1
        private set

    var candidate: CandidateWord = CandidateWord.Empty
        private set

    fun update(newIndex: Int, newCandidate: CandidateWord) {
        if (idx != newIndex || candidate != newCandidate) {
            idx = newIndex
            candidate = newCandidate
            ui.updateCandidate(newCandidate, newIndex)
        }
    }

    fun clear() {
        update(-1, CandidateWord.Empty)
    }
}
