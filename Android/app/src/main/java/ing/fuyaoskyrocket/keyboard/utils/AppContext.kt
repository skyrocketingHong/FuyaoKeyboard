/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.utils

import android.content.Context
import ing.fuyaoskyrocket.keyboard.KeyboardApplication

val appContext: Context
    get() = KeyboardApplication.getInstance().applicationContext
