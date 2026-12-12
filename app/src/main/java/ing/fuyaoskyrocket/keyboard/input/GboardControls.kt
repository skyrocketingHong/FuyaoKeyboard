/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.input

import androidx.annotation.DrawableRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardSkin

/** Material and Hyper share controls. Key geometry and panel colors stay skin-specific. */
internal val Theme.usesGboardControls get() = keyboardSkin != KeyboardSkin.Classic

/** Gboard 18.8.3 vectors carry their source IDs in XML. Shift uses 0x7f0805cc–5ce. */
@DrawableRes
internal fun Theme.keyboardIcon(@DrawableRes icon: Int): Int {
    if (!usesGboardControls) return icon
    return when (icon) {
        R.drawable.ic_cursor_move -> R.drawable.gb_key_cursor
        R.drawable.ic_clipboard -> R.drawable.gb_key_clipboard
        R.drawable.ic_number_pad -> R.drawable.gb_key_number_pad
        R.drawable.ic_view_private -> R.drawable.gb_key_private
        R.drawable.ic_capslock_none -> R.drawable.gb_key_shift_normal
        R.drawable.ic_capslock_once -> R.drawable.gb_key_shift_active
        R.drawable.ic_capslock_lock -> R.drawable.gb_key_shift_caps_lock
        R.drawable.ic_baseline_keyboard_arrow_left_24 -> R.drawable.gb_key_left
        R.drawable.ic_baseline_keyboard_arrow_right_24 -> R.drawable.gb_key_right
        R.drawable.ic_baseline_keyboard_arrow_up_24, R.drawable.ic_baseline_expand_less_24 -> R.drawable.gb_key_up
        R.drawable.ic_baseline_keyboard_arrow_down_24, R.drawable.ic_baseline_expand_more_24 -> R.drawable.gb_key_down
        R.drawable.ic_baseline_first_page_24, R.drawable.ic_baseline_keyboard_tab_reverse_24 -> R.drawable.gb_key_previous
        R.drawable.ic_baseline_last_page_24, R.drawable.ic_baseline_keyboard_tab_24 -> R.drawable.gb_key_next
        R.drawable.ic_baseline_undo_24 -> R.drawable.gb_key_undo
        R.drawable.ic_baseline_redo_24 -> R.drawable.gb_key_redo
        R.drawable.ic_baseline_backspace_24 -> R.drawable.gb_key_backspace
        R.drawable.ic_baseline_tag_faces_24 -> R.drawable.gb_key_emoji
        R.drawable.ic_baseline_language_24 -> R.drawable.gb_key_globe
        R.drawable.ic_baseline_space_bar_24 -> R.drawable.gb_key_space
        R.drawable.ic_baseline_content_copy_24 -> R.drawable.gb_key_copy
        R.drawable.ic_baseline_content_paste_24 -> R.drawable.gb_key_paste
        R.drawable.ic_baseline_keyboard_return_24 -> R.drawable.gb_key_return
        R.drawable.ic_baseline_done_24 -> R.drawable.gb_key_done
        R.drawable.ic_baseline_search_24 -> R.drawable.gb_key_search
        R.drawable.ic_baseline_send_24 -> R.drawable.gb_key_send
        R.drawable.ic_baseline_arrow_forward_24 -> R.drawable.gb_key_forward
        R.drawable.ic_baseline_arrow_back_24 -> R.drawable.gb_key_back
        R.drawable.ic_baseline_keyboard_voice_24 -> R.drawable.gb_key_mic
        R.drawable.ic_baseline_arrow_drop_down_24 -> R.drawable.gb_key_hide_keyboard
        R.drawable.ic_baseline_more_horiz_24 -> R.drawable.gb_key_more
        R.drawable.ic_baseline_access_time_24 -> R.drawable.gb_key_recent
        R.drawable.ic_baseline_emoji_people_24 -> R.drawable.gb_key_people
        R.drawable.ic_baseline_flower_24 -> R.drawable.gb_key_animals
        R.drawable.ic_baseline_cake_24 -> R.drawable.gb_key_drink
        R.drawable.ic_baseline_directions_car_24 -> R.drawable.gb_key_places
        R.drawable.ic_baseline_sports_basketball_24 -> R.drawable.gb_key_activity
        R.drawable.ic_baseline_emoji_objects_24 -> R.drawable.gb_key_objects
        R.drawable.ic_baseline_emoji_symbols_24 -> R.drawable.gb_key_symbols
        R.drawable.ic_baseline_flag_24 -> R.drawable.gb_key_flags
        R.drawable.ic_baseline_settings_24 -> R.drawable.gb_key_settings
        R.drawable.ic_baseline_palette_24 -> R.drawable.gb_key_palette
        R.drawable.ic_baseline_keyboard_24 -> R.drawable.gb_key_keyboard
        R.drawable.ic_baseline_info_24 -> R.drawable.gb_key_info
        R.drawable.ic_baseline_delete_24, R.drawable.ic_baseline_delete_sweep_24 -> R.drawable.gb_key_delete
        R.drawable.ic_baseline_push_pin_24 -> R.drawable.gb_key_pin
        R.drawable.ic_baseline_edit_24 -> R.drawable.gb_key_edit
        R.drawable.ic_baseline_share_24 -> R.drawable.gb_key_share
        else -> icon
    }
}
