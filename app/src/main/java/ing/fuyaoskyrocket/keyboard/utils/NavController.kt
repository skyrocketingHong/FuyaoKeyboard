/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.utils

import androidx.navigation.NavController
import androidx.navigation.navOptions
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion

fun <T : Any> NavController.navigateWithAnim(route: T) {
    navigate(route, navOptions {
        anim {
            if (KeyboardMotion.shouldAnimate()) {
                enter = R.animator.settings_enter_anim
                exit = R.animator.settings_exit_anim
            }
            // ComposeFragment resolves these fallback animators against the live back style.
            popEnter = R.animator.settings_pop_enter_anim
            popExit = R.animator.settings_pop_exit_anim
        }
    })
}
