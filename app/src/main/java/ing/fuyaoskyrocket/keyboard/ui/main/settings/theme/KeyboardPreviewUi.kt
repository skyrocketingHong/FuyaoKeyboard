/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.theme

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.View.MeasureSpec
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.allViews
import androidx.core.view.updateLayoutParams
import ing.fuyaoskyrocket.alwave.view.CapsuleSpectrumView
import ing.fuyaoskyrocket.keyboard.input.voice.SpectrumStyle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.core.FormattedText
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.core.TextFormatFlag
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardBarColor
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.bar.ui.idle.ButtonsBarUi
import ing.fuyaoskyrocket.keyboard.input.bottomBarInset
import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateItemUi
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.HorizontalCandidateMode
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardSizeDraft
import ing.fuyaoskyrocket.keyboard.input.keyboard.TextKeyboard
import ing.fuyaoskyrocket.keyboard.input.keyboard.keyboardSize
import ing.fuyaoskyrocket.keyboard.input.keyboardPanelLayer
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditStyle
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditUi
import ing.fuyaoskyrocket.keyboard.input.preedit.preeditStyle
import ing.fuyaoskyrocket.keyboard.input.panelEffects
import ing.fuyaoskyrocket.keyboard.input.remainingBottomBarInset
import ing.fuyaoskyrocket.keyboard.input.roundKeyboardTop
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

internal enum class PreviewBar { Default, Toolbar, Candidates, Spectrum }

class KeyboardPreviewUi internal constructor(
    override val ctx: Context,
    val theme: Theme,
    private var previewBackground: Drawable? = null,
    private var bar: PreviewBar = PreviewBar.Default
) : Ui {

    var intrinsicWidth: Int = -1
        private set

    var intrinsicHeight: Int = -1
        private set

    private val keyboardPrefs = AppPrefs.getInstance().keyboard
    private var previewTheme = theme
    private var effects = ctx.panelEffects()
    internal var sizeDraft: KeyboardSizeDraft? = null
    internal var preeditDraft: PreeditStyle? = null
    private var preedit: PreeditUi? = null
    private var lastBottomInset = 0
    private val landscape get() = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private val bkg = view(::FrameLayout)

    private val barHeight = ctx.dp(40)
    private val fakeKawaiiBar = view(::LinearLayout)

    private fun showBar(theme: Theme) {
        val width = ctx.dp(44)
        val rowHeight = ctx.dp(38)
        val empty = keyboardPrefs.toolbarActions.getValue().isEmpty()
        val open = !empty && (bar == PreviewBar.Toolbar || keyboardPrefs.expandToolbarByDefault.getValue())
        fakeKawaiiBar.apply {
            removeAllViews()
            gravity = android.view.Gravity.CENTER_VERTICAL
            backgroundColor = theme.keyboardBarColor()
            if (bar == PreviewBar.Spectrum) {
                addView(ToolButton(ctx, R.drawable.gb_key_back, theme), width, rowHeight)
                addView(android.widget.TextView(ctx).apply {
                    setText(R.string.voice_input_title)
                    setTextColor(theme.keyTextColor)
                    gravity = Gravity.CENTER_VERTICAL
                    textSize = 16f
                }, LinearLayout.LayoutParams(0, rowHeight, 1f))
                addView(ToolButton(ctx, R.drawable.gb_key_preferences, theme), width, rowHeight)
                return@apply
            }
            val menu = if (empty) R.drawable.gb_key_features else R.drawable.ic_baseline_expand_more_24
            addView(ToolButton(ctx, menu, theme).apply {
                if (!empty) iconRotation = if (open) 90f else -90f
            }, width, rowHeight)
            val middle = if (bar == PreviewBar.Candidates) {
                LinearLayout(ctx).apply {
                    val fill = keyboardPrefs.horizontalCandidateStyle.getValue() != HorizontalCandidateMode.NeverFillWidth
                    listOf("你好", "拟好", "你", "好").forEach { text ->
                        val item = CandidateItemUi(ctx, theme)
                        item.updateCandidate(CandidateWord("", text, ""))
                        addView(item.root, LinearLayout.LayoutParams(ctx.dp(58), rowHeight, if (fill) 1f else 0f))
                    }
                }
            } else if (open) ButtonsBarUi(ctx, theme).root else View(ctx)
            addView(middle, LinearLayout.LayoutParams(0, rowHeight, 1f))
            addView(ToolButton(ctx, R.drawable.ic_baseline_arrow_drop_down_24, theme), width, rowHeight)
        }
    }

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
        }

        override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
            if (rootWindowInsets?.bottomBarInset(landscape) != lastBottomInset) recalculateSize()
            return insets
        }

        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            recalculateSize()
        }
    }

    var onSizeMeasured: ((Int, Int) -> Unit)? = null

    init {
        setTheme(theme)
    }

    // As in the IME, the preedit bubble floats above the panel and does not share its clip.
    private fun measurePreedit(sidePadding: Int): Int {
        if (bar != PreviewBar.Candidates) {
            preedit?.root?.visibility = View.GONE
            return 0
        }
        val style = preeditDraft ?: keyboardPrefs.preeditStyle(previewTheme)
        val ui = preedit ?: PreeditUi(ctx, previewTheme).also {
            it.applyBubbleStyle(style)
            it.update(RimeEvent.InputPanelEvent.Data(preedit = FormattedText(
                arrayOf("fu yao ", "pin", " yin"), intArrayOf(0, TextFormatFlag.HighLight.flag, 0), 10
            )))
            root.addView(it.root, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START
            ))
            preedit = it
        }
        ui.applyBubbleStyle(style)
        val bubble = ui.root
        bubble.visibility = View.VISIBLE
        val margin = sidePadding + ctx.dp(8)
        bubble.updateLayoutParams<FrameLayout.LayoutParams> {
            marginStart = margin
            marginEnd = margin
            topMargin = ctx.dp(4)
        }
        bubble.measure(
            MeasureSpec.makeMeasureSpec((intrinsicWidth - 2 * margin).coerceAtLeast(0), MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        )
        return bubble.measuredHeight + ctx.dp(10)
    }

    private var spectrum: CapsuleSpectrumView? = null
    private var spectrumStyle: SpectrumStyle? = null

    internal fun showSpectrum(style: SpectrumStyle): CapsuleSpectrumView {
        val wave = spectrum ?: CapsuleSpectrumView(ctx).also { view ->
            view.isPaused = true
            spectrum = view
            fakeInputView.apply {
                add(view, lParams(matchConstraints, ctx.dp(style.height)) {
                    below(fakeKawaiiBar)
                    centerHorizontally()
                })
            }
            view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                spectrumStyle?.applyTo(view, previewTheme)
            }
        }
        val resize = spectrumStyle?.height != style.height || spectrumStyle?.enabled != style.enabled
        spectrumStyle = style
        style.applyTo(wave, previewTheme)
        if (resize) recalculateSize()
        return wave
    }

    fun recalculateSize() {
        val size = ctx.keyboardSize(sizeDraft)
        val edge = maxOf(size.sidePaddingPx, effects.toolbarInsetPx)
        fakeKawaiiBar.setPadding(edge, 0, edge, 0)
        fakeKeyboardWindow.updateLayoutParams<ConstraintLayout.LayoutParams> {
            height = size.heightPx
            horizontalMargin = size.sidePaddingPx
        }
        val voice = bar == PreviewBar.Spectrum
        fakeKeyboardWindow.visibility = if (voice) View.INVISIBLE else View.VISIBLE
        spectrum?.let { view ->
            val style = spectrumStyle
            view.visibility = if (voice && style?.enabled == true) View.VISIBLE else View.GONE
            if (voice && style != null) {
                view.updateLayoutParams<ConstraintLayout.LayoutParams> {
                    horizontalMargin = size.sidePaddingPx + ctx.dp(12)
                    height = ctx.dp(style.height).coerceAtMost(size.heightPx)
                    topMargin = (size.heightPx - height) / 2
                }
            }
        }
        // The settings window reports its own navigation area. It has no vendor IME control row.
        val inset = root.rootWindowInsets?.bottomBarInset(landscape) ?: 0
        lastBottomInset = inset
        val clearance = remainingBottomBarInset(inset, inset, 0, landscape, size.avoidBottomBar, size.bottomInsetOffsetPx)
        intrinsicWidth = ctx.resources.displayMetrics.widthPixels
        val bubbleHeight = measurePreedit(size.sidePaddingPx)
        val panelHeight = barHeight + size.heightPx + size.bottomPaddingPx + clearance
        intrinsicHeight = panelHeight + bubbleHeight
        fakeInputView.updateLayoutParams<FrameLayout.LayoutParams> {
            width = intrinsicWidth
            height = panelHeight
            topMargin = bubbleHeight
        }
        onSizeMeasured?.invoke(intrinsicWidth, intrinsicHeight)
    }

    internal fun applySizeDraft() {
        if (bar == PreviewBar.Toolbar) {
            val size = sizeDraft?.value ?: keyboardPrefs.toolbarIconSize.getValue()
            fakeKawaiiBar.allViews.filterIsInstance<ToolButton>().forEach { it.resizeIcon(size) }
        } else recalculateSize()
    }

    internal fun updateLayout(nextBar: PreviewBar) {
        bar = nextBar
        showBar(previewTheme)
        recalculateSize()
    }

    internal fun updatePanel(wallpaper: Drawable?, nextBar: PreviewBar, rebuild: Boolean) {
        previewBackground = wallpaper
        bar = nextBar
        if (rebuild) {
            setTheme(ThemeManager.keyboardTheme)
        } else {
            replacePanel(null)
            updateLayout(nextBar)
        }
    }

    fun setBackground(drawable: Drawable) {
        replacePanel(drawable)
    }

    private fun replacePanel(background: Drawable?) {
        effects = ctx.panelEffects()
        fakeInputView.roundKeyboardTop(effects)
        bkg.removeAllViews()
        bkg.addView(ctx.keyboardPanelLayer(previewTheme, background, effects, previewBackground))
    }

    fun setTheme(theme: Theme, background: Drawable? = null) {
        previewTheme = theme
        preedit?.let { root.removeView(it.root) }
        preedit = null
        replacePanel(background)
        if (this::fakeKeyboardWindow.isInitialized) {
            fakeKeyboardWindow.onDetach()
            fakeInputView.removeView(fakeKeyboardWindow)
        }
        showBar(theme)
        fakeKeyboardWindow = TextKeyboard(ctx, theme).also {
            it.onAttach()
            it.onInputMethodUpdate(ing.fuyaoskyrocket.keyboard.core.InputMethodEntry("rime", "Rime"))
        }
        fakeInputView.apply {
            add(fakeKeyboardWindow, lParams(matchConstraints, 0) {
                below(fakeKawaiiBar)
                centerHorizontally()
            })
        }
        recalculateSize()
    }
}
