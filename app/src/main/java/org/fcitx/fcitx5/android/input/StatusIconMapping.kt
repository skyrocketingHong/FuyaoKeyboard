/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import androidx.annotation.DrawableRes
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.InputMethodEntry

object StatusIconMapping {
    @DrawableRes
    fun fromEntry(entry: InputMethodEntry): Int {
        if (entry.subMode.label.isNotEmpty()) {
            when (entry.subMode.label) {
                "あ" -> return R.drawable.ic_status_hiragana
                "ア" -> return R.drawable.ic_status_katakana
                "ｱ" -> return R.drawable.ic_status_katakana_half
                "Ａ" -> return R.drawable.ic_status_latin_wide
                "A" -> return R.drawable.ic_status_latin_direct
            }
        }
        when (entry.icon) {
            "fcitx-rime" -> return R.drawable.ic_status_rime
            "fcitx_rime_latin" -> R.drawable.ic_status_latin_direct
            "fcitx_rime_disable" -> R.drawable.ic_status_disabled
        }
        when (entry.languageCode) {
            "en", "en_US" -> return R.drawable.ic_status_en
            "zh", "zh_CN", "zh_TW", "zh_HK" -> return R.drawable.ic_status_zh
            "ja" -> return R.drawable.ic_status_hiragana
            "ko" -> return R.drawable.ic_status_hangul
            "si" -> return R.drawable.ic_status_sayura
            "th" -> return R.drawable.ic_status_thai
            "vi" -> return R.drawable.ic_status_vi
        }
        return R.drawable.ic_baseline_keyboard_24
    }
}
