// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.theme

import ing.fuyaoskyrocket.keyboard.rime.RimeMenuSwitch

import android.app.WallpaperManager
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.alwave.view.CapsuleSpectrumView
import ing.fuyaoskyrocket.keyboard.input.voice.SpectrumStyle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiLibrary
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.hasKeyBorders
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardSizeDraft
import ing.fuyaoskyrocket.keyboard.input.KeyboardFallback
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditStyle
import ing.fuyaoskyrocket.keyboard.ui.compose.ContinuousCornerShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Android 14+ restricts the personal wallpaper. The system default needs no media access. */
@Composable
internal fun KeyboardPreview(
    modifier: Modifier, bar: PreviewBar, sizeDraft: KeyboardSizeDraft?, preeditDraft: PreeditStyle?,
    spectrum: SpectrumStyle, switches: List<RimeMenuSwitch>, bind: (CapsuleSpectrumView) -> Unit
) {
    val context = LocalContext.current
    val wallpaper by produceState<Drawable?>(null, context) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.getSystemService(WallpaperManager::class.java)
                    ?.getBuiltInDrawable(1080, 720, true, .5f, .5f)
            }.getOrNull()
        }
    }
    val theme = rememberPreferenceRevision(ThemeManager.prefs)
    val keys = rememberPreferenceRevision(AppPrefs.getInstance().keyboard)
    val candidates = rememberPreferenceRevision(AppPrefs.getInstance().candidates)
    val emojiFace = if (bar.showsPickerSamples) {
        LaunchedEffect(Unit) { EmojiLibrary.load() }
        val face by EmojiLibrary.faceChanges.collectAsStateWithLifecycle(EmojiLibrary.state.value.typeface)
        face
    } else null
    val fallback by KeyboardFallback.face.collectAsStateWithLifecycle()
    val snapshot = PreviewSnapshot(theme, keys, candidates, wallpaper, bar, sizeDraft, preeditDraft, switches, emojiFace, fallback)
    AndroidView(
        modifier = modifier.clip(ContinuousCornerShape(20.dp)),
        factory = { PreviewHost(it, snapshot) },
        update = {
            it.refresh(snapshot)
            if (bar == PreviewBar.Spectrum || bar == PreviewBar.LiveSpectrum) bind(it.showSpectrum(spectrum))
        }
    )
}

private data class PreviewSnapshot(
    val theme: Int,
    val keys: Int,
    val candidates: Int,
    val wallpaper: Drawable?,
    val bar: PreviewBar,
    val sizeDraft: KeyboardSizeDraft?,
    val preeditDraft: PreeditStyle?,
    val switches: List<RimeMenuSwitch>,
    val emojiFace: Typeface?,
    val fallback: Typeface?
)

private class PreviewHost(context: android.content.Context, private var snapshot: PreviewSnapshot) : FrameLayout(context) {
    private fun sample() = snapshot.wallpaper?.constantState?.newDrawable(resources)
        ?: context.getDrawable(R.drawable.keyboard_preview_background)
    private fun keyAppearance() = with(ThemeManager.prefs) {
        val keyboard = AppPrefs.getInstance().keyboard
        val current = ThemeManager.keyboardTheme
        listOf(
            current, current.hasKeyBorders, blurKeyboard.getValue(), keyRadius.getValue(),
            keys(skin.getValue()).snapshot(resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE),
            keyBorderStroke.getValue(), keyShadow.getValue(), keyHorizontalMargin.getValue(),
            keyHorizontalMarginLandscape.getValue(), keyVerticalMargin.getValue(),
            keyVerticalMarginLandscape.getValue(), punctuationPosition.getValue(),
            keyboard.useSystemFont.getValue(), snapshot.fallback, keyboard.keyLabelPercent.getValue(), keyboard.keyHintPercent.getValue(),
            keyboard.langSwitchKeyBehavior.getValue(), keyboard.customDock.getValue(), keyboard.landscapeLayout.getValue(),
            keyboard.swipeSymbolDirection.getValue(), keyboard.keepLettersUppercase.getValue(),
            keyboard.expandKeypressArea.getValue(), keyboard.showLangSwitchKey.getValue()
        )
    }

    private var appearance = keyAppearance()
    private val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setImageDrawable(sample())
    }
    private val keyboard = KeyboardPreviewUi(context, ThemeManager.keyboardTheme, image, snapshot.bar, snapshot.switches)

    init {
        keyboard.sizeDraft = snapshot.sizeDraft
        keyboard.preeditDraft = snapshot.preeditDraft
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(image)
        addView(keyboard.root, LayoutParams(keyboard.intrinsicWidth, keyboard.intrinsicHeight,
            Gravity.TOP or Gravity.LEFT))
        keyboard.onSizeMeasured = { width, height ->
            val params = keyboard.root.layoutParams
            if (params.width != width || params.height != height) {
                params.width = width
                params.height = height
                keyboard.root.layoutParams = params
            }
        }
    }

    fun showSpectrum(style: SpectrumStyle) = keyboard.showSpectrum(style)

    fun refresh(next: PreviewSnapshot) {
        if (snapshot == next) return
        val old = snapshot
        snapshot = next
        keyboard.switches = next.switches
        keyboard.sizeDraft = next.sizeDraft
        keyboard.preeditDraft = next.preeditDraft
        if (old.copy(sizeDraft = next.sizeDraft, preeditDraft = next.preeditDraft) == next) {
            keyboard.applySizeDraft()
            return
        }
        if (old.wallpaper !== next.wallpaper) image.setImageDrawable(sample())
        val updated = keyAppearance()
        if (updated != appearance || old.theme != next.theme || old.wallpaper !== next.wallpaper) {
            keyboard.updatePanel(next.bar, updated != appearance)
            appearance = updated
        } else {
            keyboard.updateLayout(next.bar)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val widthPx = keyboard.intrinsicWidth
        val heightPx = keyboard.intrinsicHeight
        if (widthPx <= 0 || heightPx <= 0) return
        val floating = keyboard.floating
        val available = if (floating) width * .84f else width.toFloat()
        val scale = minOf(available / widthPx, height * .92f / heightPx)
        keyboard.root.pivotX = 0f
        keyboard.root.pivotY = 0f
        keyboard.root.scaleX = scale
        keyboard.root.scaleY = scale
        keyboard.root.translationX = (width - widthPx * scale) / 2
        keyboard.root.translationY = (height - heightPx * scale) * if (floating) .5f else 1f
        keyboard.invalidateSamples()
    }
}
