// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.bar

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference

/** Stable keys are shared by the ordered shortcuts and by the icon choices. */
internal enum class ToolbarAction(
    private val key: String,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    @DrawableRes val alternate: Int
) {
    Clipboard("clipboard", R.string.clipboard, R.drawable.gb_key_clips, R.drawable.gb_key_clipboard),
    Edit("edit", R.string.text_editing, R.drawable.gb_key_cursor, R.drawable.gb_key_edit),
    Palette("palette", R.string.theme, R.drawable.gb_key_palette, R.drawable.ic_baseline_palette_24),
    Settings("settings", R.string.toolbar_settings, R.drawable.gb_key_preferences, R.drawable.ic_baseline_settings_24),
    Status("status", R.string.status_area, R.drawable.gb_key_features, R.drawable.gb_key_more),
    Voice("voice", R.string.voice_input_title, R.drawable.gb_key_mic, R.drawable.ic_baseline_keyboard_voice_24),
    Emoji("emoji", R.string.picker_emoji, R.drawable.gb_key_emoji, R.drawable.ic_baseline_tag_faces_24),
    Symbols("symbols", R.string.picker_symbols, R.drawable.gb_key_symbols, R.drawable.ic_baseline_emoji_symbols_24),
    InputMethod("input_method", R.string.choose_input_method, R.drawable.gb_key_globe, R.drawable.gb_key_keyboard);

    companion object : ManagedPreference.StringLikeCodec<List<ToolbarAction>> {
        val defaults = listOf(Clipboard, Edit, Palette, Settings, Status, Voice)
        val iconSizeRange = 16..32

        fun initialActions(legacyVoice: Boolean?) = if (legacyVoice == false) defaults - Voice else defaults

        override fun encode(x: List<ToolbarAction>) = x.distinct().joinToString(",") { it.key }

        override fun decode(raw: String): List<ToolbarAction>? {
            if (raw.isEmpty()) return emptyList()
            return raw.split(',').mapNotNull { id -> entries.find { it.key == id } }
                .distinct().takeIf { it.isNotEmpty() }
        }
    }
}
