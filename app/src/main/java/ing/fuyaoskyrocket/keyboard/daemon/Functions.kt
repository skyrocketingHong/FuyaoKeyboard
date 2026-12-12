/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.daemon

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ing.fuyaoskyrocket.keyboard.core.RimeApi

fun RimeConnection.launchOnReady(block: suspend CoroutineScope.(RimeApi) -> Unit) {
    lifecycleScope.launch {
        runOnReady { block(this) }
    }
}