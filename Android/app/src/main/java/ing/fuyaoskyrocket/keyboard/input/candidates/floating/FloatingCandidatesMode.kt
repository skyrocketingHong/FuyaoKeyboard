/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.candidates.floating

import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum

enum class FloatingCandidatesMode(override val stringRes: Int) : ManagedPreferenceEnum {
    SystemDefault(R.string.system_default),
    InputDevice(R.string.follow_input_device),
    Disabled(R.string.disabled)
}
