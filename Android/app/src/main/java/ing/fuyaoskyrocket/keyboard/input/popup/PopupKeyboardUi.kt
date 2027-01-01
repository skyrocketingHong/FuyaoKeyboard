/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.popup

import android.content.Context
import android.graphics.Rect
import android.util.TypedValue
import android.view.Gravity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiLibrary
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.AutoScaleTextView
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction

internal class PopupKeyboardUi(
    ctx: Context,
    outerBounds: Rect,
    triggerBounds: Rect,
    onDismissSelf: PopupContainerUi.() -> Unit,
    private val keys: Array<String>
) : PopupContainerUi(ctx, outerBounds, triggerBounds, onDismissSelf, keys.size, menu = false) {

    @Composable
    override fun Cell(index: Int, tint: Color) {
        val label = keys[index]
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                AutoScaleTextView(context).apply {
                    applyKeyboardFont()
                    text = label
                    // A monochrome keyboard font may map every skin tone to the same glyph.
                    if (EmojiModifier.isEmojiSequence(label) || label.codePoints().anyMatch { it in 0x1F3FB..0x1F3FF }) {
                        EmojiLibrary.state.value.faceFor(label)?.let { typeface = it }
                    }
                    gravity = Gravity.CENTER
                    scaleMode = AutoScaleTextView.Mode.Proportional
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 23f * AppPrefs.getInstance().keyboard.labelScale)
                }
            },
            update = { it.setTextColor(tint.toArgb()) }
        )
    }

    override fun onTrigger(): KeyAction? {
        val key = keys.getOrNull(focusedIndex) ?: return null
        return if (key.codePointCount(0, key.length) == 1) KeyAction.CharacterAction(key)
        else KeyAction.CommitAction(key)
    }
}
