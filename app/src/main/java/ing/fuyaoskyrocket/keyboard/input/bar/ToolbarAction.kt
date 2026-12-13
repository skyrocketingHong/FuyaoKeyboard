// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.bar

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference

/** Stable keys are shared by the ordered shortcuts and by the icon choices. */
internal data class ToolbarAction(
    val key: String,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    @DrawableRes val alternate: Int,
    val option: String? = null
) {
    companion object : ManagedPreference.StringLikeCodec<List<ToolbarAction>> {
        val Clipboard = ToolbarAction("clipboard", R.string.clipboard, R.drawable.gb_key_clips, R.drawable.gb_key_clipboard)
        val Edit = ToolbarAction("edit", R.string.text_editing, R.drawable.gb_key_cursor, R.drawable.gb_key_edit)
        val Palette = ToolbarAction("palette", R.string.keyboard_settings, R.drawable.gb_key_palette, R.drawable.ic_baseline_palette_24)
        val Settings = ToolbarAction("settings", R.string.toolbar_settings, R.drawable.gb_key_preferences, R.drawable.ic_baseline_settings_24)
        val Status = ToolbarAction("status", R.string.status_area, R.drawable.gb_key_features, R.drawable.gb_key_more)
        val Voice = ToolbarAction("voice", R.string.voice_input_title, R.drawable.gb_key_mic, R.drawable.ic_baseline_keyboard_voice_24)
        val Emoji = ToolbarAction("emoji", R.string.picker_emoji, R.drawable.gb_key_emoji, R.drawable.ic_baseline_tag_faces_24)
        val Symbols = ToolbarAction("symbols", R.string.picker_symbols, R.drawable.gb_key_symbols, R.drawable.ic_baseline_emoji_symbols_24)
        val InputMethod = ToolbarAction("input_method", R.string.choose_input_method, R.drawable.gb_key_globe, R.drawable.gb_key_keyboard)
        val Phrases = ToolbarAction("phrases", R.string.phrases, R.drawable.ic_baseline_list_alt_24, R.drawable.gb_key_paste)
        val Emoticons = ToolbarAction("emoticons", R.string.picker_emoticons, R.drawable.ic_baseline_tag_faces_24, R.drawable.gb_key_emoji)
        val Rime = ToolbarAction("rime", R.string.rime_title, R.drawable.ic_status_rime, R.drawable.ic_baseline_tune_24)
        val Schema = ToolbarAction("schema", R.string.rime_schema, R.drawable.gb_key_menu, R.drawable.ic_status_rime)
        val Ascii = ToolbarAction("ascii", R.string.rime_toggle_ascii, R.drawable.ic_baseline_language_24, R.drawable.gb_key_globe)
        val Reload = ToolbarAction("reload", R.string.reload_config, R.drawable.gb_key_redo, R.drawable.ic_baseline_sync_24)
        val Deploy = ToolbarAction("deploy", R.string.rime_deploy, R.drawable.ic_baseline_extension_24, R.drawable.gb_key_settings)
        val Sync = ToolbarAction("sync", R.string.rime_sync, R.drawable.ic_baseline_sync_24, R.drawable.ic_baseline_settings_backup_restore_24)
        val Inspector = ToolbarAction("inspector", R.string.editor_info_inspector, R.drawable.gb_key_info, R.drawable.ic_baseline_info_24)

        val entries = listOf(Clipboard, Phrases, Edit, Voice, Emoji, Symbols, Emoticons, Ascii, InputMethod,
            Palette, Settings, Status, Rime, Schema, Reload, Deploy, Sync, Inspector)
        fun option(name: String) = if (name == "ascii_mode") Ascii else ToolbarAction(
            "option:" + name.encodeToByteArray().toHexString(), R.string.rime_title, R.drawable.ic_baseline_tune_24,
            R.drawable.gb_key_features, name
        )

        val defaults = listOf(Clipboard, Edit, Palette, Settings, Status, Voice)
        val iconSizeRange = 16..32

        fun initialActions(legacyVoice: Boolean?) = if (legacyVoice == false) defaults - Voice else defaults

        override fun encode(x: List<ToolbarAction>) = x.distinct().joinToString(",") { it.key }

        override fun decode(raw: String): List<ToolbarAction>? {
            if (raw.isEmpty()) return emptyList()
            return raw.split(',').mapNotNull { id ->
                if (id.startsWith("option:")) runCatching {
                    id.removePrefix("option:").hexToByteArray().decodeToString(throwOnInvalidSequence = true)
                        .takeIf { it.isNotBlank() }?.let(::option)
                }.getOrNull() else entries.find { it.key == id }
            }.distinct().takeIf { it.isNotEmpty() }
        }
    }
}
