/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.picker

import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiFonts
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiLibrary
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef
import ing.fuyaoskyrocket.keyboard.input.popup.EmojiModifier
import ing.fuyaoskyrocket.keyboard.input.popup.PopupPreset

interface PickerPolicy {
    /**
     * Whether Picker should include this symbol
     */
    fun filter(raw: String): Boolean

    /**
     * Actual string to commit when this symbol was selected
     */
    fun transform(raw: String): String

    /**
     * Long press options for this symbol
     */
    fun popup(raw: String): KeyDef.Popup.Keyboard?

    /**
     * Return different value to make the Picker refresh the grid on attach
     */
    fun invalidateKey(): Any
}

/**
 * Default policy: show all symbols as provided and never need to rebuild
 */
class DefaultPickerPolicy : PickerPolicy {
    override fun filter(raw: String) = true
    override fun transform(raw: String) = raw
    override fun popup(raw: String): KeyDef.Popup.Keyboard? =
        if (raw in PopupPreset) KeyDef.Popup.Keyboard.Preset(label = raw) else null

    override fun invalidateKey() = Unit
}

object SymbolPickerPolicy : PickerPolicy by DefaultPickerPolicy() {
    private val punctuationGroups = listOf(
        listOf("，", ",", "、", "·"),
        listOf("。", ".", "．", "…", "……"),
        listOf("？", "?", "¿", "⁇", "⁈"),
        listOf("！", "!", "¡", "‼", "⁉"),
        listOf("：", ":", "；", ";"),
        listOf("“", "”", "‘", "’", "\"", "'"),
        listOf("（", "）", "(", ")", "【", "】"),
        listOf("《", "》", "〈", "〉", "<", ">"),
        listOf("-", "—", "–", "−", "_")
    )

    override fun popup(raw: String): KeyDef.Popup.Keyboard? {
        val variants = punctuationGroups.firstOrNull { raw in it }
        if (variants == null) {
            return if (raw in PopupPreset) KeyDef.Popup.Keyboard.Preset(raw) else null
        }
        return KeyDef.Popup.Keyboard.Explicit(
            (listOf(raw) + variants.filterNot { it == raw }).toTypedArray()
        )
    }
}

/**
 * Emoji policy: filter unsupported glyph, transform skintone, rebuild on preference changes
 */
class EmojiPickerPolicy : PickerPolicy {
    data class Prefs(
        val hideUnsupportedEmojis: Boolean,
        val defaultSkinTone: EmojiModifier.SkinTone
    )

    private val symbolPrefs = AppPrefs.getInstance().symbols
    private val hideUnsupportedEmojis by symbolPrefs.hideUnsupportedEmojis
    private val defaultSkinTone by symbolPrefs.defaultEmojiSkinTone

    private val prefs get() = Prefs(hideUnsupportedEmojis, defaultSkinTone)

    override fun filter(raw: String): Boolean {
        return if (hideUnsupportedEmojis) EmojiModifier.canDisplay(raw) else true
    }

    override fun transform(raw: String): String {
        return EmojiModifier.getPreferredTone(raw, defaultSkinTone)
    }

    override fun popup(raw: String): KeyDef.Popup.Keyboard? {
        val items = EmojiModifier.produceSkinTones(raw, defaultSkinTone) ?: return null
        return KeyDef.Popup.Keyboard.Explicit(items)
    }

    override fun invalidateKey(): Any {
        val active = EmojiLibrary.state.value
        return Triple(prefs, active.catalog, EmojiFonts.state.value.typeface)
    }
}
