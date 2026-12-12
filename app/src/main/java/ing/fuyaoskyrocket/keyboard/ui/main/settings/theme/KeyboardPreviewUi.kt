/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.theme

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.ThemePrefs.NavbarBackground
import ing.fuyaoskyrocket.keyboard.data.theme.hasKeyBorders
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardBarColor
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.bar.ui.idle.ButtonsBarUi
import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateItemUi
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.HorizontalCandidateMode
import ing.fuyaoskyrocket.keyboard.input.keyboard.TextKeyboard
import ing.fuyaoskyrocket.keyboard.input.keyboard.keyboardHeightPx
import ing.fuyaoskyrocket.keyboard.input.keyboard.maxKeyboardSidePaddingDp
import ing.fuyaoskyrocket.keyboard.input.keyboardPanelLayer
import ing.fuyaoskyrocket.keyboard.input.keyboardPanelRadiusDp
import ing.fuyaoskyrocket.keyboard.input.roundKeyboardTop
import ing.fuyaoskyrocket.keyboard.input.toolbarCornerInset
import ing.fuyaoskyrocket.keyboard.utils.navbarFrameHeight
import splitties.dimensions.dp
import splitties.views.backgroundColor
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalMargin
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.view

class KeyboardPreviewUi(
    override val ctx: Context,
    val theme: Theme,
    private val previewBackground: Drawable? = null,
    private val showCandidates: Boolean = false
) : Ui {

    var intrinsicWidth: Int = -1
        private set

    var intrinsicHeight: Int = -1
        private set

    private val keyboardPrefs = AppPrefs.getInstance().keyboard
    private var previewTheme = theme
    private val keyboardSidePadding by keyboardPrefs.keyboardSidePadding
    private val keyboardSidePaddingLandscape by keyboardPrefs.keyboardSidePaddingLandscape
    private val keyboardBottomPadding by keyboardPrefs.keyboardBottomPadding
    private val keyboardBottomPaddingLandscape by keyboardPrefs.keyboardBottomPaddingLandscape

    private val keyboardSidePaddingPx: Int
        get() {
            val value = when (ctx.resources.configuration.orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> keyboardSidePaddingLandscape
                else -> keyboardSidePadding
            }
            return ctx.dp(value.coerceIn(0, maxKeyboardSidePaddingDp(ctx.resources.configuration.screenWidthDp)))
        }

    private val keyboardBottomPaddingPx: Int
        get() {
            val value = when (ctx.resources.configuration.orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> keyboardBottomPaddingLandscape
                else -> keyboardBottomPadding
            }
            return ctx.dp(value)
        }

    private val navbarBackground = ThemeManager.prefs.navbarBackground

    private val navbarBkgChangeListener = ManagedPreference.OnChangeListener<Any> { _, _ ->
        recalculateSize()
    }

    private val bkg = view(::FrameLayout)

    private val barHeight = ctx.dp(40)
    private val fakeKawaiiBar = view(::LinearLayout)

    private fun showBar(theme: Theme) {
        val width = ctx.dp(40)
        val edge = ctx.dp(toolbarCornerInset(theme.keyboardPanelRadiusDp))
        val open = keyboardPrefs.expandToolbarByDefault.getValue()
        fakeKawaiiBar.apply {
            removeAllViews()
            setPadding(edge, 0, edge, 0)
            backgroundColor = theme.keyboardBarColor(theme.hasKeyBorders)
            addView(ToolButton(ctx, R.drawable.ic_baseline_expand_more_24, theme, true).apply {
                iconRotation = if (open) 90f else -90f
            }, width, barHeight)
            val middle = if (showCandidates) {
                LinearLayout(ctx).apply {
                    val fill = keyboardPrefs.horizontalCandidateStyle.getValue() != HorizontalCandidateMode.NeverFillWidth
                    listOf("你好", "拟好", "你", "好").forEach { text ->
                        val item = CandidateItemUi(ctx, theme)
                        item.updateCandidate(CandidateWord("", text, ""))
                        addView(item.root, LinearLayout.LayoutParams(ctx.dp(58), barHeight, if (fill) 1f else 0f))
                    }
                }
            } else if (open) ButtonsBarUi(ctx, theme).root else View(ctx)
            addView(middle, LinearLayout.LayoutParams(0, barHeight, 1f))
            addView(ToolButton(ctx, R.drawable.ic_baseline_arrow_drop_down_24, theme, true), width, barHeight)
        }
    }

    private var keyboardWidth = -1
    private var keyboardHeight = -1
    private lateinit var fakeKeyboardWindow: TextKeyboard

    private val fakeInputView = constraintLayout {
        add(bkg, lParams {
            centerInParent()
        })
        add(fakeKawaiiBar, lParams(height = dp(40)) {
            centerHorizontally()
        })
    }

    override val root = object : FrameLayout(ctx) {
        // Sample keyboards never dispatch real key presses, including in the classic theme editor.
        override fun onInterceptTouchEvent(event: android.view.MotionEvent) = true

        init {
            add(fakeInputView, lParams())
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            recalculateSize()
            onSizeMeasured?.invoke(intrinsicWidth, intrinsicHeight)
            navbarBackground.registerOnChangeListener(navbarBkgChangeListener)
        }

        override fun onConfigurationChanged(newConfig: Configuration?) {
            recalculateSize()
        }

        override fun onDetachedFromWindow() {
            navbarBackground.unregisterOnChangeListener(navbarBkgChangeListener)
            super.onDetachedFromWindow()
        }
    }

    var onSizeMeasured: ((Int, Int) -> Unit)? = null

    private fun keyboardWindowAspectRatio(): Pair<Int, Int> {
        return ctx.resources.displayMetrics.widthPixels to ctx.keyboardHeightPx(previewTheme)
    }

    init {
        val (w, h) = keyboardWindowAspectRatio()
        keyboardWidth = w
        keyboardHeight = h
        setTheme(theme)
    }

    fun recalculateSize() {
        val (w, h) = keyboardWindowAspectRatio()
        keyboardWidth = w
        keyboardHeight = h
        fakeKeyboardWindow.updateLayoutParams<ConstraintLayout.LayoutParams> {
            height = keyboardHeight
            horizontalMargin = keyboardSidePaddingPx
        }
        intrinsicWidth = keyboardWidth
        // KawaiiBar height + WindowManager view height
        intrinsicHeight = barHeight + keyboardHeight
        // extra bottom padding
        intrinsicHeight += keyboardBottomPaddingPx
        // windowInsets navbar padding
        if (navbarBackground.getValue() == NavbarBackground.Full) {
            ViewCompat.getRootWindowInsets(root)?.also {
                // IME window has different navbar height when system navigation in "gesture navigation" mode
                // thus the inset from Activity root window is unreliable
                if (it.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom > 0 ||
                    // in case navigation hint was hidden ...
                    it.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures()).bottom > 0
                ) {
                    intrinsicHeight += ctx.navbarFrameHeight()
                }
            }
        }
        fakeInputView.updateLayoutParams<FrameLayout.LayoutParams> {
            width = intrinsicWidth
            height = intrinsicHeight
        }
    }

    fun setBackground(drawable: Drawable) {
        replacePanel(drawable)
    }

    private fun replacePanel(background: Drawable?) {
        bkg.removeAllViews()
        bkg.addView(ctx.keyboardPanelLayer(previewTheme, background, previewBackground = previewBackground))
    }

    fun setTheme(theme: Theme, background: Drawable? = null) {
        previewTheme = theme
        fakeInputView.roundKeyboardTop(ctx.dp(theme.keyboardPanelRadiusDp).toFloat())
        replacePanel(background)
        if (this::fakeKeyboardWindow.isInitialized) {
            fakeInputView.removeView(fakeKeyboardWindow)
        }
        showBar(theme)
        fakeKeyboardWindow = TextKeyboard(ctx, theme).also {
            it.onAttach()
            it.onInputMethodUpdate(ing.fuyaoskyrocket.keyboard.core.InputMethodEntry("rime", "Rime"))
        }
        fakeInputView.apply {
            add(fakeKeyboardWindow, lParams(matchConstraints, keyboardHeight) {
                below(fakeKawaiiBar)
                centerHorizontally(keyboardSidePaddingPx)
            })
        }
        if (root.isAttachedToWindow) recalculateSize()
    }
}
