// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.bar

import android.annotation.SuppressLint
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.rime.RimeMenuSwitch

internal fun Context.toolbarResources(): Resources = toolbarContext().resources

/** A vendor IME window can carry the system locale even when Settings uses an app language.
 * Override resource lookup only, keeping the original window context for popups and insets. */
@SuppressLint("AppBundleLocaleChanges") // Reads the existing app locale from a multilingual APK, never changes it.
internal fun Context.toolbarContext(): Context {
    val requested = getSystemService(LocaleManager::class.java)?.applicationLocales ?: return this
    if (requested.isEmpty || resources.configuration.locales[0] == requested[0]) return this
    return createConfigurationContext(Configuration().apply { setLocales(requested) })
}

/** Stable keys are shared by the ordered shortcuts and by the icon choices. */
internal data class ToolbarAction(
    val key: String,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    @DrawableRes val alternate: Int,
    val option: String? = null
) {
    @DrawableRes
    fun iconFor(variants: List<ToolbarAction>) = if (this in variants) alternate else icon

    fun useSymbol(variants: List<ToolbarAction>) = option != null && this !in variants

    companion object : ManagedPreference.StringLikeCodec<List<ToolbarAction>> {
        val Clipboard = ToolbarAction("clipboard", R.string.clipboard, R.drawable.ic_ms_assignment, R.drawable.ic_ms_content_paste)
        val Convert = ToolbarAction("convert", R.string.convert_title, R.drawable.ic_ms_functions, R.drawable.ic_ms_sync_alt)
        val Edit = ToolbarAction("edit", R.string.text_editing, R.drawable.ic_ms_edit_note, R.drawable.ic_ms_highlight_text_cursor)
        val Landscape = ToolbarAction("landscape_layout", R.string.landscape_layout, R.drawable.ic_ms_keyboard, R.drawable.ic_ms_tune)
        val Palette = ToolbarAction("palette", R.string.keyboard_settings, R.drawable.ic_ms_palette, R.drawable.ic_ms_format_paint)
        val Settings = ToolbarAction("settings", R.string.toolbar_settings, R.drawable.ic_ms_settings, R.drawable.ic_ms_tune)
        val Status = ToolbarAction("status", R.string.status_area, R.drawable.ic_ms_grid_view, R.drawable.ic_ms_more_horiz)
        val Voice = ToolbarAction("voice", R.string.voice_input_title, R.drawable.ic_ms_mic, R.drawable.ic_ms_keyboard_voice_filled)
        val Emoji = ToolbarAction("emoji", R.string.picker_emoji, R.drawable.ic_ms_emoji_emotions, R.drawable.ic_ms_sentiment_very_satisfied)
        val Symbols = ToolbarAction("symbols", R.string.picker_symbols, R.drawable.ic_ms_emoji_symbols, R.drawable.ic_ms_functions)
        val InputMethod = ToolbarAction("input_method", R.string.choose_input_method, R.drawable.ic_ms_language, R.drawable.ic_ms_keyboard)
        val Phrases = ToolbarAction("phrases", R.string.phrases, R.drawable.ic_ms_chat_bubble, R.drawable.ic_ms_speaker_notes)
        val Emoticons = ToolbarAction("emoticons", R.string.picker_emoticons, R.drawable.ic_ms_emoticon, R.drawable.ic_ms_sentiment_satisfied)
        val Rime = ToolbarAction("rime", R.string.rime_resources_title, R.drawable.ic_status_rime, R.drawable.ic_ms_tune)
        val Schema = ToolbarAction("schema", R.string.profiles_title, R.drawable.ic_ms_format_list_bulleted, R.drawable.ic_status_rime)
        val Ascii = ToolbarAction("ascii", R.string.rime_toggle_ascii, R.drawable.ic_ms_translate, R.drawable.ic_ms_abc)
        val Reload = ToolbarAction("reload", R.string.reload_config, R.drawable.ic_ms_refresh, R.drawable.ic_ms_restart_alt)
        val Deploy = ToolbarAction("deploy", R.string.rime_deploy, R.drawable.ic_ms_deployed_code_update, R.drawable.ic_ms_deployed_code)
        val Sync = ToolbarAction("sync", R.string.rime_sync, R.drawable.ic_ms_sync, R.drawable.ic_ms_sync_alt)
        val Model = ToolbarAction("input_model", R.string.lm_mode, R.drawable.ic_ms_auto_awesome, R.drawable.ic_ms_tune)
        val Inspector = ToolbarAction("inspector", R.string.editor_info_inspector, R.drawable.ic_ms_info, R.drawable.ic_ms_manage_search)

        val entries = listOf(Clipboard, Phrases, Edit, Convert, Voice, Emoji, Symbols, Emoticons, Ascii, InputMethod,
            Palette, Settings, Status, Rime, Schema, Reload, Deploy, Sync, Model, Inspector, Landscape)
        fun option(name: String) = if (name == "ascii_mode") Ascii else ToolbarAction(
            "option:" + name.encodeToByteArray().toHexString(), R.string.rime_title, R.drawable.ic_ms_tune,
            R.drawable.ic_ms_tune, name
        )

        /** Settings and the drawer list the whole catalog independently of the pinned order.
         * The schema's ascii_mode is already represented by the built-in language toggle. */
        fun catalog(switches: List<RimeMenuSwitch>, inspector: Boolean): Map<ToolbarAction, RimeMenuSwitch?> = buildMap {
            for (item in ToolbarAction.entries) if (item != Inspector || inspector) put(item, null)
            for (switch in switches) {
                val item = option(switch.name)
                if (item.option != null) put(item, switch)
            }
        }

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
