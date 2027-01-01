/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.bar.ui.idle

import android.content.Context
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.clipboard.*
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardEntry
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.clipboard.textPanel
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.input.keyboard.GlassRole
import ing.fuyaoskyrocket.keyboard.input.keyboard.frostedSurface
import ing.fuyaoskyrocket.keyboard.utils.pressHighlightDrawable
import ing.fuyaoskyrocket.ui.component.FuyaoSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

private const val MAX_PREVIEW_LENGTH = 42
private const val AUTO_SPLIT_LIMIT = 16384

class ClipboardSuggestionUi(override val ctx: Context, private val theme: Theme) : Ui {
    override val root = FrameLayout(ctx)

    @Composable
    private fun Chip(label: String, @DrawableRes icon: Int, longPress: (() -> Unit)? = null, click: () -> Unit) {
        val preview = label.take(MAX_PREVIEW_LENGTH)
        FuyaoSurface(shape = CircleShape,
            color = Color(theme.frostedSurface(theme.clipboardEntryColor, GlassRole.Letter))) {
            AndroidView(modifier = Modifier.height(32.dp).widthIn(max = 156.dp), factory = {
                CustomGestureView(ctx).apply {
                    contentDescription = preview
                    addView(TextView(ctx).apply {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        applyKeyboardFont()
                        text = preview
                        gravity = Gravity.CENTER
                        isSingleLine = true
                        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f * AppPrefs.getInstance().keyboard.labelScale)
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(theme.keyTextColor)
                        setPadding(dp(12), 0, dp(12), 0)
                        compoundDrawablePadding = dp(8)
                        val drawable = ctx.getDrawable(icon)?.mutate()?.apply {
                            setTint(theme.keyTextColor)
                            setBounds(0, 0, ctx.dp(18), ctx.dp(18))
                        }
                        setCompoundDrawablesRelative(drawable, null, null, null)
                    }, -2, -1)
                    foreground = pressHighlightDrawable(theme.keyPressHighlightColor)
                    setOnClickListener { click() }
                    if (longPress != null) setOnLongClickListener { longPress(); true }
                }
            })
        }
    }

    fun show(
        entry: ClipboardEntry, maskSensitive: Boolean, split: Boolean,
        onSplit: () -> Unit, onPaste: (String) -> Unit, onEdit: () -> Unit
    ) {
        clear()
        val label = if (entry.sensitive && maskSensitive) {
            ClipboardEntry.BULLET.repeat(minOf(MAX_PREVIEW_LENGTH, entry.text.length))
        } else entry.text
        root.addView(ctx.textPanel {
            val scroll = rememberScrollState()
            // More chips than fit leave under a soft edge instead of a hard cut.
            Row(Modifier.fillMaxSize().chipRowFade(scroll).horizontalScroll(scroll),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                Chip(label, R.drawable.ic_ms_assignment, onEdit) { onPaste(entry.text) }
                if (split && !entry.sensitive) {
                    Chip(ctx.getString(R.string.clipboard_split), R.drawable.ic_ms_segment, click = onSplit)
                    // Large documents are only segmented on an explicit request.
                    if (entry.text.length <= AUTO_SPLIT_LIMIT) {
                        val quick by produceState(emptyList<ClipboardPart>()) {
                            value = withContext(Dispatchers.Default) { quickParts(splitClipboard(entry.text, entry.sensitive)) }
                        }
                        for (part in quick) {
                            val icon = when (part.kind) {
                                PartKind.Link -> R.drawable.ic_ms_link
                                PartKind.Email -> R.drawable.ic_ms_mail
                                PartKind.Number -> R.drawable.ic_clipboard_number
                                else -> R.drawable.ic_ms_text_fields
                            }
                            Chip(part.text, icon) { onPaste(part.text) }
                        }
                    }
                }
            }
        }, -1, -1)
    }

    fun clear() = root.removeAllViews()
}

/** Soften both ends of a chip row, each only while chips are hidden beyond it. The row
 * renders offscreen and DstIn thins its edges, so the panel shows through unchanged. */
@Composable
private fun Modifier.chipRowFade(state: ScrollState): Modifier {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val span = 16.dp.toPx()
        val start = (state.value / span).coerceIn(0f, 1f)
        val end = ((state.maxValue - state.value) / span).coerceIn(0f, 1f)
        val left = if (rtl) end else start
        val right = if (rtl) start else end
        if (left > 0f) drawRect(Brush.horizontalGradient(
            listOf(Color.Black.copy(alpha = 1f - left), Color.Black), startX = 0f, endX = span), blendMode = BlendMode.DstIn)
        if (right > 0f) drawRect(Brush.horizontalGradient(
            listOf(Color.Black, Color.Black.copy(alpha = 1f - right)), startX = size.width - span, endX = size.width),
            blendMode = BlendMode.DstIn)
    }
}
