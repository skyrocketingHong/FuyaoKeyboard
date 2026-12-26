/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.utils

import android.widget.EditText

inline val EditText.str: String
    get() = editableText.toString()
