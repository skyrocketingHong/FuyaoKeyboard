/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.theme

import ing.fuyaoskyrocket.keyboard.input.preedit.sideMargin
import ing.fuyaoskyrocket.keyboard.input.voice.DictationBar

import ing.fuyaoskyrocket.keyboard.input.KeyboardDock

import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.LinearLayoutManager
import ing.fuyaoskyrocket.keyboard.input.candidates.candidateStyle
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.HorizontalCandidateViewAdapter
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.styleStrip
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.CandidateGroup
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.CandidateFilter
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.ExpandedCandidateStyle
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.ExpandedCandidateLayout
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.ExpandedCandidatesAdapter

import ing.fuyaoskyrocket.keyboard.rime.RimeMenuSwitch

import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow
import ing.fuyaoskyrocket.keyboard.input.picker.pickerBaseSize

import ing.fuyaoskyrocket.keyboard.input.bar.ui.CandidateUi

import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolbarRow
import ing.fuyaoskyrocket.keyboard.input.keyboard.NineKeyKeyboard
import ing.fuyaoskyrocket.keyboard.input.keyboard.NumberKeyboard
import ing.fuyaoskyrocket.keyboard.input.keyboard.BaseKeyboard
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyView
import ing.fuyaoskyrocket.keyboard.input.AutoScaleTextView
import android.util.TypedValue

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiLibrary
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardBarColor
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.KeyboardWeight
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.keyboardSystemFont
import ing.fuyaoskyrocket.keyboard.input.bar.ui.idle.ButtonsBarUi
import ing.fuyaoskyrocket.keyboard.input.bottomBarInset
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.applyStripWidth
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardSizeDraft
import ing.fuyaoskyrocket.keyboard.input.keyboard.TextKeyboard
import ing.fuyaoskyrocket.keyboard.input.keyboard.keyboardSize
import ing.fuyaoskyrocket.keyboard.input.keyboard.LandscapeLayout
import ing.fuyaoskyrocket.keyboard.input.keyboard.landscapeLayout
import ing.fuyaoskyrocket.keyboard.input.keyboard.splitKeyboardBands
import ing.fuyaoskyrocket.keyboard.input.SplitPanelShape
import ing.fuyaoskyrocket.keyboard.input.keyboardPanelLayer
import ing.fuyaoskyrocket.keyboard.input.keyboardSideInset
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditStyle
import ing.fuyaoskyrocket.keyboard.input.preedit.SoftPreeditView
import ing.fuyaoskyrocket.keyboard.input.preedit.preeditStyle
import ing.fuyaoskyrocket.keyboard.input.panelEffects
import ing.fuyaoskyrocket.keyboard.input.remainingBottomBarInset
import ing.fuyaoskyrocket.keyboard.input.clipKeyboardPanel
import splitties.dimensions.dp
import splitties.views.backgroundColor
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalMargin
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.view

internal enum class PreviewBar {
    Default, Letters, NineKey, Numbers, Toolbar, Candidates, Expanded, Spectrum, LiveSpectrum;

    val showsPickerSamples get() = this == Letters || this == NineKey || this == Numbers
}

/** Draw the same part of the local wallpaper under both regions, including preview scaling. */
private class WallpaperBlur(private val source: View) : View(source.context) {
    private val transform = Matrix()
    var radius = 0
        set(value) {
            if (field == value) return
            field = value
            setRenderEffect(RenderEffect.createBlurEffect(value.toFloat(), value.toFloat(), Shader.TileMode.CLAMP))
        }

    override fun onDraw(canvas: Canvas) {
        transform.reset()
        source.transformMatrixToGlobal(transform)
        transformMatrixToLocal(transform)
        val save = canvas.save()
        canvas.concat(transform)
        source.draw(canvas)
        canvas.restoreToCount(save)
    }
}

class KeyboardPreviewUi internal constructor(
    override val ctx: Context,
    val theme: Theme,
    private val previewBackground: View? = null,
    private var bar: PreviewBar = PreviewBar.Default,
    internal var switches: List<RimeMenuSwitch> = emptyList()
) : Ui {

    var intrinsicWidth: Int = -1
        private set

    var intrinsicHeight: Int = -1
        private set

    private val keyboardPrefs = AppPrefs.getInstance().keyboard
    private var previewTheme = theme
    private var renderedFont = keyboardSystemFont(ctx, refresh = true)
    private var effects = ctx.panelEffects()
    internal val floating get() = effects.floating
    internal var sizeDraft: KeyboardSizeDraft? = null
    internal var preeditDraft: PreeditStyle? = null
    private var preedit: SoftPreeditView? = null
    private var panelSample: WallpaperBlur? = null
    private var lastBottomInset = 0
    private var lastSideInset = 0
    private val landscape get() = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private val bkg = view(::FrameLayout)

    private val barHeight get() = ctx.dp(draft(keyboardPrefs.barHeight).coerceIn(36, 64))
    private val fakeKawaiiBar = view(::LinearLayout)
    private var dictationBar: DictationBar? = null

    private fun draft(field: ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference.PInt) =
        sizeDraft?.takeIf { it.field === field }?.value ?: field.getValue()

    private val candidatesVisible get() = bar == PreviewBar.Candidates || bar == PreviewBar.Expanded
    private var table: ExpandedCandidateLayout? = null
    private var candidateHeader: CandidateUi? = null
    private var splitShape: SplitPanelShape? = null
    private var dock: KeyboardDock? = null
    private val samples by lazy {
        listOf("后来居上", "后面", "厚", "后", "候", "侯", "后天", "后来", "厚度", "猴", "🐒", "喉",
            "后果", "后勤", "后方", "候选词", "后续", "吼", "候车", "后台", "后期", "厚实", "后悔",
            "后退", "后背", "后人", "猴子", "后代", "后排", "厚重", "候鸟", "后边", "后卫", "后院")
            .map { CandidateWord("", it, "") }.toTypedArray()
    }

    private fun candidatePreview(theme: Theme): View {
        val appearance = keyboardPrefs.candidateStyle(sizeDraft)
        val strip = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx, RecyclerView.HORIZONTAL, false)
            styleStrip()
        }
        val header = CandidateUi(ctx, theme, strip, draft(keyboardPrefs.candidateInset))
        candidateHeader = header
        header.expandButton.visibility = View.VISIBLE
        if (bar == PreviewBar.Expanded) {
            val panel = ExpandedCandidateLayout(ctx, theme, barHeight, {}, {}, {}, {})
            table = panel
            val flow = keyboardPrefs.expandedCandidateStyle.getValue() == ExpandedCandidateStyle.Flexbox
            val size = previewSize()
            val width = previewWidth(size.floatingWidthPx) - 2 * size.sidePaddingPx
            val adapter = ExpandedCandidatesAdapter(theme, CandidateFilter.All, flow,
                appearance.columns(landscape, width, ctx.dp(44)), {}, { _, _ -> }, appearance)
            panel.recyclerView.layoutManager = adapter.manager(ctx)
            panel.recyclerView.adapter = adapter
            adapter.submit(listOf(CandidateGroup(null, samples.withIndex().toList())))
            panel.status(false, false, false)
            panel.updateFilter(CandidateFilter.All, "")
            header.showTabs(panel.tabs)
            header.revealTabs(1f)
            header.expandButton.iconRotation = 180f
            fakeInputView.apply {
                add(panel, lParams(matchConstraints, 0) {
                    topOfParent()
                    centerHorizontally()
                })
                fakeKawaiiBar.bringToFront()
            }
        } else {
            strip.adapter = object : HorizontalCandidateViewAdapter(theme, appearance) {
                override fun onBindViewHolder(
                    holder: ing.fuyaoskyrocket.keyboard.input.candidates.CandidateViewHolder, position: Int
                ) {
                    super.onBindViewHolder(holder, position)
                    holder.itemView.applyStripWidth(strip.width - strip.paddingStart, itemCount)
                }
            }.apply { updateCandidates(samples, samples.size) }
        }
        return header.root
    }

    private fun showBar(theme: Theme) {
        table?.let {
            it.bindDock(null)
            fakeInputView.removeView(it)
        }
        table = null
        candidateHeader = null
        val width = ctx.dp(44)
        val rowHeight = ctx.dp(draft(keyboardPrefs.barHeight).coerceIn(36, 64) - 2)
        fakeKawaiiBar.apply {
            removeAllViews()
            gravity = android.view.Gravity.CENTER_VERTICAL
            dictationBar = null
            if (bar == PreviewBar.LiveSpectrum) {
                val row = DictationBar(ctx, theme)
                dictationBar = row
                addView(row, LinearLayout.LayoutParams.MATCH_PARENT, barHeight)
                return@apply
            }
            if (bar == PreviewBar.Spectrum) {
                addView(ToolButton(ctx, R.drawable.ic_ms_arrow_back, theme), width, rowHeight)
                addView(android.widget.TextView(ctx).apply {
                    applyKeyboardFont(KeyboardWeight.Title)
                    setText(R.string.voice_input_title)
                    setTextColor(theme.keyTextColor)
                    gravity = Gravity.CENTER_VERTICAL
                    textSize = 16f
                }, LinearLayout.LayoutParams(0, rowHeight, 1f))
                addView(ToolButton(ctx, R.drawable.ic_ms_mic_gear, theme), width, rowHeight)
                return@apply
            }
            if (bar.showsPickerSamples) {
                val scale = draft(keyboardPrefs.pickerItemScale) / 100f
                listOf("？", "…", "😄", "❤️", "(^_^)", "→").forEachIndexed { index, label ->
                    val kind = when (index) {
                        2, 3 -> PickerWindow.Key.Emoji
                        4 -> PickerWindow.Key.Emoticon
                        else -> PickerWindow.Key.Symbol
                    }
                    addView(AutoScaleTextView(ctx).apply {
                        applyKeyboardFont()
                        if (kind == PickerWindow.Key.Emoji) {
                            EmojiLibrary.state.value.faceFor(label)?.let { typeface = it }
                        }
                        text = label
                        setTextSize(TypedValue.COMPLEX_UNIT_DIP, pickerBaseSize(kind) * scale)
                        scaleMode = AutoScaleTextView.Mode.Proportional
                        gravity = Gravity.CENTER
                        setTextColor(theme.keyTextColor)
                    }, LinearLayout.LayoutParams(0, rowHeight, 1f))
                }
                return@apply
            }
            if (candidatesVisible) {
                addView(candidatePreview(theme), LinearLayout.LayoutParams.MATCH_PARENT, rowHeight)
                return@apply
            }
            val buttons = ButtonsBarUi(ctx, theme).apply { updateSwitches(switches) }
            val open = buttons.hasVisibleActions &&
                (bar == PreviewBar.Toolbar || keyboardPrefs.expandToolbarByDefault.getValue())
            val start = ToolButton(ctx, R.drawable.ic_ms_expand_more, theme).apply {
                useHeaderStyle()
                menuState(open, !buttons.hasVisibleActions, false, false)
            }
            val end = ToolButton(ctx, R.drawable.ic_ms_keyboard_hide, theme)
            buttons.root.visibility = if (open) View.VISIBLE else View.INVISIBLE
            addView(ToolbarRow(ctx, start, buttons.root, end, buttons,
                draft(keyboardPrefs.toolbarInset), draft(keyboardPrefs.toolbarSlotWidth), draft(keyboardPrefs.toolbarIconSize)),
                LinearLayout.LayoutParams.MATCH_PARENT, rowHeight)
        }
    }

    private lateinit var fakeKeyboardWindow: BaseKeyboard

    private val fakeInputView = constraintLayout {
        add(bkg, lParams {
            centerInParent()
        })
        add(fakeKawaiiBar, lParams(height = barHeight) {
            topOfParent()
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
            if (!refreshFont()) recalculateSize()
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (hasWindowFocus) refreshFont()
        }

        override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
            if (rootWindowInsets?.bottomBarInset(landscape) != lastBottomInset ||
                rootWindowInsets?.keyboardSideInset() != lastSideInset) recalculateSize()
            return insets
        }

        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            if (!refreshFont()) recalculateSize()
        }
    }

    private fun refreshFont(): Boolean {
        val next = keyboardSystemFont(ctx, refresh = true)
        if (next == renderedFont) return false
        setTheme(previewTheme)
        return true
    }

    var onSizeMeasured: ((Int, Int) -> Unit)? = null

    init {
        setTheme(theme)
    }

    private fun measurePreedit(sidePadding: Int, style: PreeditStyle, hand: Int): Int {
        val bubble = preedit ?: SoftPreeditView(ctx, previewTheme).also { preedit = it }
        bubble.style(style)
        bubble.ui.update(RimeEvent.InputPanelEvent.Data(preedit = FormattedText(
            arrayOf("h", "ou", ""), intArrayOf(0, TextFormatFlag.HighLight.flag, 0), 3
        )))
        bubble.backdrop = if (style.localBlurDp > 0 && previewBackground != null) {
            (bubble.backdrop as? WallpaperBlur ?: WallpaperBlur(previewBackground)).apply {
                radius = ctx.dp(style.localBlurDp)
            }
        } else null
        val host = if (style.integrated) fakeInputView else root
        if (bubble.parent !== host) {
            (bubble.parent as? ViewGroup)?.removeView(bubble)
            if (style.integrated) fakeInputView.addView(bubble, ConstraintLayout.LayoutParams(0, -2).apply {
                topOfParent()
                startToStart = ConstraintLayout.LayoutParams.PARENT_ID
            }) else root.addView(bubble, FrameLayout.LayoutParams(0, -2, Gravity.TOP or Gravity.START))
        }
        bubble.visibility = if (bar == PreviewBar.Spectrum || bar == PreviewBar.LiveSpectrum) View.INVISIBLE else View.VISIBLE
        val edge = if (style.integrated && hand == 0) maxOf(sidePadding, effects.toolbarInsetPx) else sidePadding
        val metrics = ctx.resources.displayMetrics
        val available = if (hand > 0) hand else intrinsicWidth - 2 * edge
        val inner = style.sideMargin(available, metrics.density,
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, style.fontSp.toFloat(), metrics))
        val top = ctx.dp(if (style.integrated) 8 else 4)
        bubble.measure(
            MeasureSpec.makeMeasureSpec((available - 2 * inner).coerceAtLeast(0), MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        )
        bubble.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            width = bubble.measuredWidth
            marginStart = edge + inner
            topMargin = top
        }
        return bubble.measuredHeight + top + if (style.integrated) 0 else ctx.dp(6)
    }

    private var spectrum: CapsuleSpectrumView? = null
    private var spectrumStyle: SpectrumStyle? = null

    internal fun showSpectrum(style: SpectrumStyle): CapsuleSpectrumView {
        dictationBar?.let {
            it.configure(style)
            return it.wave
        }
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

    private fun previewSize() = ctx.keyboardSize(sizeDraft).let { size ->
        lastSideInset = root.rootWindowInsets?.keyboardSideInset() ?: 0
        if (floating) size else size.copy(sidePaddingPx = maxOf(size.sidePaddingPx, lastSideInset))
    }

    private fun previewWidth(floatingWidth: Int): Int {
        val screen = ctx.resources.displayMetrics.widthPixels
        return if (floatingWidth == 0) screen else minOf(floatingWidth, (screen - ctx.dp(16)).coerceAtLeast(1))
    }

    fun recalculateSize() {
        val size = previewSize()
        intrinsicWidth = previewWidth(size.floatingWidthPx)
        val layout = ctx.landscapeLayout()
        val split = layout.separatePanels && table == null && bar != PreviewBar.LiveSpectrum && bar != PreviewBar.Spectrum
        val hand = if (split) splitKeyboardBands(
            (intrinsicWidth - 2 * size.sidePaddingPx).coerceAtLeast(0), ctx.resources.displayMetrics.density,
            layout == LandscapeLayout.SplitNumbers
        ).hand else 0
        val edge = if (split) size.sidePaddingPx else maxOf(size.sidePaddingPx, effects.toolbarInsetPx)
        fakeKawaiiBar.setPadding(edge, 0, edge, 0)
        fakeKawaiiBar.backgroundColor = if (split || table != null) android.graphics.Color.TRANSPARENT else previewTheme.keyboardBarColor()
        (fakeKawaiiBar.getChildAt(0) as? ToolbarRow)?.splitHand = hand
        candidateHeader?.splitHand = hand
        if (bar.showsPickerSamples) {
            val gap = if (split) (intrinsicWidth - 2 * (edge + hand)).coerceAtLeast(0) else 0
            fakeKawaiiBar.getChildAt(2)?.updateLayoutParams<LinearLayout.LayoutParams> { marginEnd = gap }
        }
        fakeKeyboardWindow.updateLayoutParams<ConstraintLayout.LayoutParams> {
            height = size.heightPx
            horizontalMargin = size.sidePaddingPx
        }
        val voice = bar == PreviewBar.Spectrum
        fakeKeyboardWindow.visibility = if (voice || table != null) View.INVISIBLE else View.VISIBLE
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
        val style = preeditDraft ?: keyboardPrefs.preeditStyle(previewTheme)
        val bubbleHeight = measurePreedit(size.sidePaddingPx, style, hand).takeUnless { bar == PreviewBar.LiveSpectrum } ?: 0
        val integratedHeight = if (style.integrated) bubbleHeight else 0
        val keysTop = integratedHeight + barHeight
        splitShape = if (split) SplitPanelShape(size.sidePaddingPx, keysTop, keysTop + size.heightPx,
            layout == LandscapeLayout.SplitNumbers) else null
        fakeInputView.clipKeyboardPanel(effects, splitShape)
        fakeKawaiiBar.updateLayoutParams<ConstraintLayout.LayoutParams> { topMargin = integratedHeight; height = barHeight }
        dock?.preview(sizeDraft)
        dock?.recording(bar == PreviewBar.LiveSpectrum || bar == PreviewBar.Spectrum)
        dock?.updateLayoutParams<ConstraintLayout.LayoutParams> {
            horizontalMargin = size.sidePaddingPx
            topMargin = size.bottomPaddingPx
        }
        table?.let { panel ->
            panel.bindDock(if (floating) null else dock?.panelSlot)
            val localDock = (dock?.rowHeight ?: 0) + size.bottomPaddingPx + clearance
            panel.previewInsets(integratedHeight + barHeight, localDock)
            panel.updateLayoutParams<ConstraintLayout.LayoutParams> {
                height = integratedHeight + barHeight + size.heightPx + localDock
                horizontalMargin = size.sidePaddingPx
            }
            if (style.integrated) preedit?.bringToFront()
            dock?.bringToFront()
        }
        intrinsicHeight = barHeight + size.heightPx + size.bottomPaddingPx + clearance + bubbleHeight +
            (dock?.rowHeight ?: 0)
        fakeInputView.updateLayoutParams<FrameLayout.LayoutParams> {
            width = intrinsicWidth
            topMargin = bubbleHeight - integratedHeight
            height = intrinsicHeight - topMargin
        }
        onSizeMeasured?.invoke(intrinsicWidth, intrinsicHeight)
    }

    internal fun applySizeDraft() {
        if (bar == PreviewBar.Toolbar) {
            showBar(previewTheme)
            recalculateSize()
        } else {
            if (bar.showsPickerSamples) {
                val label = draft(keyboardPrefs.keyLabelPercent) / 100f
                val hint = draft(keyboardPrefs.keyHintPercent) / 100f
                fakeKeyboardWindow.allViews.filterIsInstance<KeyView>().forEach { it.face.previewSizes(label, hint) }
                showBar(previewTheme)
            } else if (candidatesVisible) showBar(previewTheme)
            recalculateSize()
        }
    }

    internal fun updateLayout(nextBar: PreviewBar) {
        bar = nextBar
        if ((fakeKeyboardWindow is NumberKeyboard) != (bar == PreviewBar.Numbers) ||
            (fakeKeyboardWindow is NineKeyKeyboard) != (bar == PreviewBar.NineKey)) {
            setTheme(previewTheme)
            return
        }
        showBar(previewTheme)
        recalculateSize()
    }

    internal fun invalidateSamples() {
        panelSample?.invalidate()
        preedit?.backdrop?.invalidate()
    }

    internal fun updatePanel(nextBar: PreviewBar, rebuild: Boolean) {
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
        bkg.removeAllViews()
        panelSample = previewBackground?.takeIf { effects.transparent }?.let { WallpaperBlur(it).apply {
            radius = effects.radiusPx
        } }
        bkg.addView(ctx.keyboardPanelLayer(previewTheme, background, effects, panelSample))
        fakeInputView.clipKeyboardPanel(effects, splitShape)
    }

    fun setTheme(theme: Theme, background: Drawable? = null) {
        renderedFont = keyboardSystemFont(ctx)
        previewTheme = theme
        preedit?.let { (it.parent as? ViewGroup)?.removeView(it) }
        preedit = null
        replacePanel(background)
        dock?.let { fakeInputView.removeView(it) }
        dock = null
        if (this::fakeKeyboardWindow.isInitialized) {
            fakeKeyboardWindow.onDetach()
            fakeInputView.removeView(fakeKeyboardWindow)
        }
        showBar(theme)
        fakeKeyboardWindow = when (bar) {
            PreviewBar.NineKey -> NineKeyKeyboard(ctx, theme)
            PreviewBar.Numbers -> NumberKeyboard(ctx, theme)
            else -> TextKeyboard(ctx, theme)
        }.also {
            it.onAttach()
            it.onInputMethodUpdate(if (bar == PreviewBar.NineKey) {
                ing.fuyaoskyrocket.keyboard.core.InputMethodEntry("rime", ctx.getString(R.string.profiles_native),
                    ctx.getString(R.string.profiles_pinyin), "native:pinyin", language = "zh-Hans-CN",
                    method = "pinyin", layout = "nine")
            } else ing.fuyaoskyrocket.keyboard.core.InputMethodEntry("rime", "Rime", schemaId = "rime_ice"))
        }
        fakeInputView.apply {
            add(fakeKeyboardWindow, lParams(matchConstraints, 0) {
                below(fakeKawaiiBar)
                centerHorizontally()
            })
            if (floating || keyboardPrefs.customDock.getValue()) {
                dock = KeyboardDock(ctx, theme).also { row ->
                    add(row, lParams(matchConstraints, row.rowHeight) {
                        below(fakeKeyboardWindow)
                        centerHorizontally()
                    })
                }
            }
        }
        recalculateSize()
    }
}
