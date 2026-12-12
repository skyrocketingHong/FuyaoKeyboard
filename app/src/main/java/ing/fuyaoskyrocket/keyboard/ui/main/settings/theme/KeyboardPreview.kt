// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.theme

import android.app.WallpaperManager
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.ui.compose.ContinuousCornerShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Android 14+ restricts the personal wallpaper. The system default needs no media access. */
@Composable
internal fun KeyboardPreview(modifier: Modifier, showCandidates: Boolean) {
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
    key(theme, keys, candidates, wallpaper, showCandidates) {
        AndroidView(
            modifier = modifier.clip(ContinuousCornerShape(20.dp)),
            factory = { ctx ->
                fun sample() = wallpaper?.constantState?.newDrawable(ctx.resources)
                    ?: ctx.getDrawable(R.drawable.keyboard_preview_background)
                val keyboard = KeyboardPreviewUi(ctx, ThemeManager.keyboardTheme, sample(), showCandidates)
                object : FrameLayout(ctx) {
                    init {
                        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                        addView(ImageView(ctx).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            setImageDrawable(sample())
                        })
                        addView(keyboard.root, LayoutParams(1, 1, Gravity.TOP or Gravity.LEFT))
                        keyboard.onSizeMeasured = { width, height ->
                            keyboard.root.layoutParams = LayoutParams(width, height, Gravity.TOP or Gravity.LEFT)
                        }
                    }

                    // A sample must not consume or commit keystrokes or change the live vibration receipt.
                    override fun onInterceptTouchEvent(event: android.view.MotionEvent) = true

                    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                        super.onLayout(changed, l, t, r, b)
                        val w = keyboard.intrinsicWidth
                        val h = keyboard.intrinsicHeight
                        if (w <= 0 || h <= 0) return
                        val scale = minOf(width.toFloat() / w, height * .92f / h)
                        val x = (width - w * scale) / 2
                        val y = height - h * scale
                        keyboard.root.apply {
                            pivotX = 0f
                            pivotY = 0f
                            scaleX = scale
                            scaleY = scale
                            translationX = x
                            translationY = y
                        }
                    }
                }
            }
        )
    }
}
