/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import androidx.annotation.DrawableRes
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.graphics.ColorUtils
import androidx.core.view.updateLayoutParams
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.GboardProStyle
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.ThemePrefs.PunctuationPosition
import ing.fuyaoskyrocket.keyboard.data.theme.appleGlass
import ing.fuyaoskyrocket.keyboard.data.theme.classicDimension
import ing.fuyaoskyrocket.keyboard.data.theme.keyVerticalMarginDp
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardForeground
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardPanelColor
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardSkin
import ing.fuyaoskyrocket.keyboard.input.AutoScaleTextView
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.KeyboardWeight
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance.Border
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance.Variant
import ing.fuyaoskyrocket.keyboard.utils.alpha
import ing.fuyaoskyrocket.keyboard.utils.unset
import kotlin.math.roundToInt
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.parentId
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.imageResource

/** Draw and measure only the visible part of a key. Gesture handling lives in KeyView. */
@SuppressLint("ViewConstructor")
internal class KeyFaceView(
    ctx: Context, val theme: Theme, private val def: KeyDef.Appearance, row: KeyRowGeometry
) : ConstraintLayout(ctx) {
    val bordered: Boolean
    private val rippled: Boolean
    val radius: Float
    private val requestedHMargin: Int
    private val requestedVMargin: Int
    private var hMargin: Int
    private var vMargin: Int

    private val gridCell = def is KeyDef.Appearance.Text && def.displayText.isEmpty()
    internal val skin = row.skin
    internal val layoutMode = row.layout
    private val compactSpace = layoutMode != LandscapeLayout.Full && def.viewId == R.id.button_space
    private val classicSkin = skin == KeyboardSkin.Classic
    private var hintScale = AppPrefs.getInstance().keyboard.hintScale
    private val material = skin == KeyboardSkin.Material
    private val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val pill = material && (def.viewId == R.id.button_return ||
            (def is KeyDef.Appearance.Text && def.textSize == 16f && def.textStyle == Typeface.BOLD))
    private val numberRow = material && !def.margin && !gridCell
    private val proStyle = row.proStyle
    private val tuning = row.appearance
    private val proShape: ProShape? = proStyle?.let {
        val native = proShape(it, def.proRole())
        if (tuning == null) native else native.copy(
            top = native.top * tuning.vertical, bottom = native.bottom * tuning.vertical,
            round = tuning.radius(native.round, 1f)
        )
    }
    val topInset = if (numberRow && landscape) dp(3.5f).roundToInt()
        else row.top + dp(proShape?.top ?: 0f).roundToInt()
    val bottomInset = if (numberRow) (if (landscape) topInset else dp(7))
        else row.bottom + dp(proShape?.bottom ?: 0f).roundToInt()
    val groupInset = if (def.viewId == R.id.button_caps || def.viewId == R.id.button_backspace)
        row.groupInset else 0
    private val glass = ThemeManager.prefs.blurKeyboard.getValue()
    private val neutralAppleCap = theme.appleGlass && layoutMode != LandscapeLayout.Full &&
        (def as? KeyDef.Appearance.Image)?.src != R.drawable.ic_ms_keyboard_hide
    private val role = when {
        neutralAppleCap -> GlassRole.Letter
        def.variant == Variant.Accent -> GlassRole.Action
        def.viewId == R.id.button_space || def is KeyDef.Appearance.AltText -> GlassRole.Letter
        def is KeyDef.Appearance.Text && def.variant == Variant.Normal &&
            def.displayText.singleOrNull()?.isLetterOrDigit() == true -> GlassRole.Letter
        else -> GlassRole.Function
    }
    private val appleGlass = skin == KeyboardSkin.Apple && theme.appleGlass
    private val paletteCap = skin == KeyboardSkin.Apple && !appleGlass
    private val pressTint = when {
        !glass -> theme.keyPressHighlightColor
        theme.isDark -> Color.WHITE.alpha(.09f)
        else -> Color.BLACK.alpha(.07f)
    }
    internal var previewSurface: Int? = null
        private set

    private val faceInk = when {
        proStyle == GboardProStyle.Nothing -> Color.WHITE
        proStyle != null && proStyle != GboardProStyle.Expressive -> theme.keyTextColor
        proStyle != null && role == GlassRole.Action -> theme.accentKeyTextColor
        proStyle != null -> if (def.variant == Variant.Alternative) theme.altKeyTextColor else theme.keyTextColor
        neutralAppleCap -> theme.keyTextColor
        appleGlass && role == GlassRole.Action -> Color.WHITE
        glass && !gridCell && !paletteCap && role != GlassRole.Action ->
            if (theme.isDark) Color.WHITE else 0xff101216.toInt()
        def.variant == Variant.Alternative || def.variant == Variant.AltForeground -> theme.altKeyTextColor
        def.variant == Variant.Accent -> theme.accentKeyTextColor
        else -> theme.keyTextColor
    }

    private var capFill: CapFill? = null
    private var proPaints: ProPaints? = null
    // Height of the shadow lip under a cap, which the press highlight and ripple keep clear.
    private var shadowLip = 0
    private val classicFace: ClassicFace?
    private val castsShadow get() = classicFace == ClassicFace.Raised

    fun visibleBounds(bounds: Rect): Rect {
        val bottom = if (castsShadow) maxOf(vMargin, dp(1)) else vMargin
        return Rect(bounds.left + hMargin, bounds.top + vMargin, bounds.right - hMargin, bounds.bottom - bottom)
    }

    init {
        val prefs = ThemeManager.prefs
        bordered = when {
            gridCell -> def.border == Border.On
            skin != theme.keyboardSkin -> true
            else -> skin.hasBorders(prefs)
        }
        classicFace = if (classicSkin) classicFace(def.viewId, def.border, bordered,
            prefs.keyBorderStroke.getValue(), prefs.keyShadow.getValue()) else null
        rippled = (if (classicSkin) prefs.keyRippleEffect.getValue() else tuning?.ripple == true) &&
            KeyboardMotion.shouldAnimate()
        radius = when {
            classicSkin -> dp(prefs.keyRadius.getValue().toFloat())
            pill && (tuning?.corners ?: 1f) >= 1f -> Float.MAX_VALUE
            pill -> dp(24f * (tuning?.corners ?: 1f))
            else -> dp(skin.keyRadiusDp * (tuning?.corners ?: 1f))
        }
        val hMarginPref =
            if (landscape) prefs.keyHorizontalMarginLandscape else prefs.keyHorizontalMargin
        requestedHMargin = when {
            material -> dp((proShape?.side ?: 2.5f) * (tuning?.horizontal ?: 1f)).roundToInt()
            skin == KeyboardSkin.Apple -> dp(3f * (tuning?.horizontal ?: 1f)).roundToInt()
            def.margin -> dp(theme.classicDimension(hMarginPref))
            else -> 0
        }
        requestedVMargin = if (def.margin && classicSkin) dp(theme.keyVerticalMarginDp(landscape)) else 0
        hMargin = requestedHMargin
        vMargin = requestedVMargin
        isDuplicateParentStateEnabled = true
        drawFace()
    }

    private fun drawFace() {
        when {
            classicSkin -> applyClassicFace()
            proStyle != null && proShape != null -> applyProFace(proStyle, proShape)
            else -> applyModernFace()
        }
        if (!classicSkin && rippled) {
            foreground = RippleDrawable(ColorStateList.valueOf(pressTint), null, rippleMask())
        }
        applyOpacity()
    }

    // The ripple follows the drawn cap: the same corner, and clear of the shadow below it.
    private fun rippleMask(): Drawable {
        val shape = proShape
        return if (shape != null) InsetDrawable(CapMaskDrawable(radius, shape.round), hMargin, 0, hMargin,
            if (tuning?.shadow == true) dp(1) else 0)
        else InsetDrawable(radiusDrawable(radius), hMargin, 0, hMargin, shadowLip)
    }

    private fun applyOpacity() {
        val opacity = tuning?.opacity ?: return
        if (opacity < 1f) background?.alpha = (opacity * 255).roundToInt()
    }

    private fun applyClassicFace(w: Int = width, h: Int = height) {
        val face = classicFace ?: return
        val special = face == ClassicFace.Space || face == ClassicFace.Return
        if (special && (w <= 0 || h <= 0)) return
        drawClassicKey(face, theme, def.variant, radius, hMargin, vMargin, pressTint, rippled, w, h)
    }

    private fun applyProFace(style: GboardProStyle, shape: ProShape) {
        val surface = when {
            def.viewId == R.id.button_space -> theme.spaceBarColor
            def.variant == Variant.Accent -> theme.accentKeyBackgroundColor
            def.border == Border.Off || (!bordered && def.border != Border.On && !pill) -> Color.TRANSPARENT
            def.variant == Variant.Alternative || pill -> theme.altKeyBackgroundColor
            else -> theme.keyBackgroundColor
        }
        shadowLip = 0
        fun drawable(colors: ProPaints): Drawable = InsetDrawable(
            ProKeyDrawable(colors, shape, radius, resources.displayMetrics.density,
                style == GboardProStyle.LiquidGlass, theme.isDark,
                shadow = tuning?.shadow == true, showRim = tuning?.rim != false), hMargin, 0, hMargin, 0)
        // Expressive has a solid pressed cap. Reuse the palette tint already checked
        // against the label ink instead of the generic highlight.
        val pressed = if (style == GboardProStyle.Expressive && !glass && surface != Color.TRANSPARENT)
            ColorUtils.compositeColors(pressedColor(surface), surface or Color.BLACK) else null
        val colors = proPaints(theme, style, def.proRole(), surface, glass, pressed)
        previewSurface = colors.rest.first()
        proPaints = colors
        background = if (def.viewId == R.id.button_caps) {
            StateListDrawable().apply {
                val active = theme.genericActiveBackgroundColor
                addState(intArrayOf(android.R.attr.state_activated), drawable(ProPaints(
                    intArrayOf(active), intArrayOf(ColorUtils.compositeColors(theme.keyPressHighlightColor, active)))))
                addState(intArrayOf(), drawable(colors))
            }
        } else drawable(colors)
        setPadding(0, 0, 0, 0)
    }

    private fun applyModernFace() {
        val color = when {
            neutralAppleCap && (bordered || def.variant == Variant.Accent) -> theme.keyBackgroundColor
            def.viewId == R.id.button_space -> theme.spaceBarColor
            def.variant == Variant.Accent -> theme.accentKeyBackgroundColor
            pill -> theme.altKeyBackgroundColor
            def.border == Border.Off || (!bordered && def.border != Border.On) -> Color.TRANSPARENT
            def.variant == Variant.Alternative -> theme.altKeyBackgroundColor
            else -> theme.keyBackgroundColor
        }
        fun face(tint: Int, active: Boolean = false): Drawable {
            if (!active && tint == Color.TRANSPARENT && !bordered) return android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            val fill = when {
                !glass -> tint
                active -> tint.alpha(.92f)
                paletteCap -> paletteGlassColor(tint, role)
                else -> glassColor(skin, theme.isDark, role, tint)
            }
            if (gridCell || Color.alpha(fill) == 0) return insetRadiusDrawable(hMargin, 0, radius, fill)
            val stops = if (appleGlass && !active && (glass || role == GlassRole.Action))
                appleCap(theme.isDark, role) else tonalCap(fill)
            capFill = stops
            previewSurface = stops.top
            val cap = GlassKeyCapDrawable(stops, radius, theme.isDark, resources.displayMetrics.density, glass,
                showShadow = tuning?.shadow != false, showRim = tuning?.rim != false)
            return InsetDrawable(cap, hMargin, 0, hMargin, 0)
        }
        background = if (def.viewId == R.id.button_caps) {
            StateListDrawable().apply {
                val active = if (bordered) theme.genericActiveBackgroundColor else theme.accentKeyBackgroundColor
                addState(intArrayOf(android.R.attr.state_activated), face(active, active = true))
                addState(intArrayOf(), face(color))
            }
        } else if (color == Color.TRANSPARENT &&
            (def.border == Border.Off || !glass)) null else face(color)
        setPadding(0, 0, 0, 0)
        val lip = if (capFill != null && tuning?.shadow != false) dp(if (theme.isDark) .75f else .85f).roundToInt() else 0
        shadowLip = lip
        setupPressHighlight(InsetDrawable(radiusDrawable(radius, pressedColor(color)), hMargin, 0, hMargin, lip))
    }

    private fun pressedColor(normal: Int): Int {
        // Composite 9% white over the 22% top stop, reaching 0x4a without a second fill.
        if (glass || gridCell || def.border == Border.Off) return pressTint
        val preset = ThemeManager.prefs.palette(theme.keyboardSkin).getValue().pressedKeys
        val space = def.viewId == R.id.button_space
        val action = def.variant == Variant.Accent
        val function = def.variant == Variant.Alternative || pill
        val tint = if (preset != null) {
            when {
                action -> if (bordered) preset.borderedAction else preset.action
                !bordered -> if (space) preset.space else preset.borderless
                function -> preset.function
                else -> preset.letter
            }.toInt()
        } else when {
            action || (bordered && function) -> faceInk.alpha(.10f)
            !bordered && !space -> theme.keyTextColor.alpha(.12f)
            theme.isDark -> theme.keyTextColor.alpha(.10f)
            else -> context.getColor(android.R.color.system_surface_container_highest_light)
        }
        val surface = if (normal == Color.TRANSPARENT) theme.keyboardColor else normal
        val base = surface or Color.BLACK
        val pressed = ColorUtils.compositeColors(tint, base)
        if (ColorUtils.calculateContrast(faceInk, pressed) < 4.5) return theme.keyPressHighlightColor
        return tint
    }

    private var upperHint: AutoScaleTextView? = null
    private var lowerHint: AutoScaleTextView? = null
    private var classicHintPosition: PunctuationPosition? = null
    private var appliedLayout: HintLayout? = null

    // Check light caps over black even at zero panel opacity. Include the pressed overlay.
    private fun hintColor(): Int {
        if (!glass && theme.keyboardColor == Color.TRANSPARENT) return theme.candidateCommentColor
        val defaults = theme.keyboardSkin.panelDefaults
        val panel = when {
            !glass -> theme.keyboardPanelColor(bordered) or Color.BLACK
            paletteCap -> theme.keyboardPanelColor(bordered) or Color.BLACK
            theme.isDark -> defaults.darkBase
            !classicSkin && role != GlassRole.Action && previewSurface != null -> Color.BLACK
            else -> defaults.lightBase
        }
        proPaints?.let { paints ->
            val bg = theme.keyboardPanelColor(bordered) or Color.BLACK
            val ink = faceInk or Color.BLACK
            val required = (paints.rest + paints.down).maxOf { color ->
                ColorUtils.calculateMinimumAlpha(ink, ColorUtils.compositeColors(color, bg), 4.5f)
                    .takeIf { it >= 0 } ?: 255
            }
            return ink.alpha(maxOf(.64f, required / 255f))
        }
        val limitingStop = capFill?.let { if (theme.isDark) it.top else it.bottom } ?: previewSurface
        val face = limitingStop?.let { ColorUtils.compositeColors(it, panel) } ?: panel
        val preferred = if (glass && !paletteCap && !theme.isDark && role != GlassRole.Action) Color.BLACK else faceInk
        val ink = keyboardForeground(face, preferred)
        val pressed = if (!classicSkin) ColorUtils.compositeColors(pressedColor(face), face) else face
        fun minimumAlpha(background: Int) =
            ColorUtils.calculateMinimumAlpha(ink, background, 4.5f).takeIf { it >= 0 } ?: 255
        return ink.alpha(maxOf(.48f, maxOf(minimumAlpha(face), minimumAlpha(pressed)) / 255f))
    }

    internal fun showSwipeHints(swipe: FuyaoKeySwipe?) {
        if (upperHint != null || lowerHint != null) {
            upperHint?.let(::removeView)
            lowerHint?.let(::removeView)
            upperHint = null
            lowerHint = null
            appliedLayout = null
            label?.let(::setLabelPadding)
            icon?.updateLayoutParams<ConstraintLayout.LayoutParams> {
                leftMargin = hMargin
                rightMargin = hMargin
                topMargin = vMargin + dp(1)
                bottomMargin = topMargin
            }
        }
        if (swipe == null && def !is KeyDef.Appearance.AltText) return
        val position = ThemeManager.prefs.punctuationPosition.getValue()
        if (position == PunctuationPosition.None) return
        if (swipe != null) {
            val ink = hintColor()
            upperHint = addHint(swipe.up.swipeLabel(context), true, ink)
            swipe.down?.takeUnless { it == swipe.up }?.let { lowerHint = addHint(it.swipeLabel(context), false, ink) }
            return
        }
        val text = (def as KeyDef.Appearance.AltText).altText
        if (classicSkin) {
            // Only the original single alternate follows Classic's position preference.
            classicHintPosition = if (landscape) PunctuationPosition.TopRight else position
            val ink = if (glass) hintColor() else theme.altKeyTextColor
            if (classicHintPosition == PunctuationPosition.TopRight) upperHint = addHint(text, true, ink)
            else lowerHint = addHint(text, false, ink)
            return
        }
        if (text.singleOrNull()?.isDigit() != true &&
            AppPrefs.getInstance().keyboard.swipeSymbolDirection.getValue() == SwipeSymbolDirection.Disabled
        ) return
        upperHint = addHint(text, true, hintColor())
    }

    private fun hintBase(top: Boolean) = if (classicSkin) CLASSIC_HINT_DP else if (top) 9.25f else 9f

    internal fun previewSizes(labelScale: Float, hint: Float) {
        hintScale = hint
        upperHint?.setTextSize(TypedValue.COMPLEX_UNIT_DIP, hintBase(true) * hint)
        lowerHint?.setTextSize(TypedValue.COMPLEX_UNIT_DIP, hintBase(false) * hint)
        label?.setTextSize(TypedValue.COMPLEX_UNIT_DIP, baseSize * labelScale)
        if (def.viewId == R.id.button_emoji) {
            icon?.updateLayoutParams<ConstraintLayout.LayoutParams> {
                matchConstraintMaxWidth = emojiIconSize(labelScale)
                matchConstraintMaxHeight = matchConstraintMaxWidth
            }
        }
        requestLayout()
    }

    private fun addHint(label: String, top: Boolean, ink: Int): AutoScaleTextView {
        val hint = view(::AutoScaleTextView) {
            applyKeyboardFont(skinWeight = if (classicSkin) 700 else 400)
            text = label
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, hintBase(top) * hintScale)
            setTextColor(ink)
            scaleMode = AutoScaleTextView.Mode.Proportional
            gravity = Gravity.CENTER
        }
        add(hint, lParams(wrapContent, wrapContent) {
            if (top) topToTop = parentId else bottomToBottom = parentId
        })
        return hint
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        if (tuning != null || classicSkin) fitSpacing(width, height)
        if (upperHint != null || lowerHint != null) {
            val bottom = if (castsShadow) maxOf(vMargin, dp(1)) else vMargin
            val lineHeight = label?.paint?.fontSpacing ?: dp(24f)
            val layout = if (classicHintPosition != null) classicHintLayout(
                width - 2 * hMargin, height - vMargin - bottom,
                resources.displayMetrics.density, hintScale, classicHintPosition == PunctuationPosition.TopRight
            ) else hintLayout(
                width - 2 * hMargin, height - vMargin - bottom,
                lineHeight, resources.displayMetrics.density, hintScale
            )
            if (appliedLayout != layout) {
                appliedLayout = layout
                applyHintLayout(layout, bottom)
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun fitSpacing(width: Int, height: Int) {
        val x = fitKeyMargin(requestedHMargin, width, dp(16))
        val y = fitKeyMargin(requestedVMargin, height, dp(16))
        if (hMargin == x && vMargin == y) return
        hMargin = x
        vMargin = y
        appliedLayout = null
        drawFace()
        label?.let(::setLabelPadding)
        icon?.updateLayoutParams<ConstraintLayout.LayoutParams> {
            leftMargin = x
            rightMargin = x
            topMargin = y + dp(1)
            bottomMargin = topMargin
        }
    }

    private fun applyHintLayout(layout: HintLayout, bottom: Int) {
        fun place(view: View, top: Boolean) {
            view.visibility = if (layout.width > 0 && layout.height > 0) VISIBLE else GONE
            view.updateLayoutParams<ConstraintLayout.LayoutParams> {
                width = layout.width
                height = layout.height
                if (top) topMargin = vMargin + layout.edge else bottomMargin = bottom + layout.edge
                leftToLeft = if (layout.stacked || !top) parentId else unset
                rightToRight = if (layout.stacked || top) parentId else unset
                leftMargin = hMargin + layout.side
                rightMargin = leftMargin
            }
        }
        upperHint?.let { place(it, true) }
        lowerHint?.let { place(it, false) }
        val side = hMargin + layout.labelHorizontalInset
        val vertical = layout.labelVerticalInset
        label?.let { mainText ->
            val top = if (classicHintPosition == PunctuationPosition.Bottom) vMargin else vMargin + vertical
            mainText.setPadding(side, top, side, bottom + vertical)
        }
        icon?.updateLayoutParams<ConstraintLayout.LayoutParams> {
            leftMargin = side
            rightMargin = side
            topMargin = vMargin + vertical
            bottomMargin = bottom + vertical
        }
    }

    private fun setupPressHighlight(mask: Drawable) {
        foreground = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), mask)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (classicFace == ClassicFace.Space || classicFace == ClassicFace.Return) {
            applyClassicFace(w, h)
            applyOpacity()
        }
    }

    private var baseSize = 0f
    private val label = (def as? KeyDef.Appearance.Text)?.let { createLabel(it) }
    private val icon = (def as? KeyDef.Appearance.Image)?.let { createIcon(it) }

    fun requireLabel() = checkNotNull(label)
    fun setIcon(@DrawableRes iconRes: Int) {
        checkNotNull(icon).imageResource = iconRes
    }

    private val functionLabelSize get() = when {
        classicSkin -> 16f
        landscape -> 13f
        else -> 15f
    }

    // Both smiley vectors use 20/24 of the icon width for the visible face.
    private fun emojiIconSize(scale: Float) = dp(functionLabelSize * scale * 24f / 20f).roundToInt()

    private fun createLabel(def: KeyDef.Appearance.Text) = view(::AutoScaleTextView) {
        isClickable = false
        isFocusable = false
        background = null
        text = if (def.viewId == R.id.button_space) "Rime" else def.displayText
        gravity = Gravity.CENTER
        scaleMode = AutoScaleTextView.Mode.Proportional
        useLetterMetrics = def is KeyDef.Appearance.AltText && def.displayText.singleOrNull()?.isLetter() == true
        val size = when {
            compactSpace -> 16f
            def.explicitBaseSize || skin == KeyboardSkin.Classic || def.displayText.isEmpty() -> def.textSize
            def.viewId == R.id.button_space -> if (landscape) 10f else 12f
            def.textSize <= 16f -> functionLabelSize
            landscape -> 18f
            resources.configuration.smallestScreenWidthDp >= 600 -> 26f
            else -> 21f
        }
        baseSize = size
        val prefs = AppPrefs.getInstance().keyboard
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size * if (def.displayText.isEmpty()) prefs.pickerScale else prefs.labelScale)
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
        val function = def.textStyle == Typeface.BOLD || def.variant == Variant.Alternative
        val weighted = if (classicSkin) def.textStyle == Typeface.BOLD else function
        applyKeyboardFont(
            if (function) KeyboardWeight.Medium else KeyboardWeight.Regular,
            skinWeight = if (weighted)
                tuning?.functionWeight ?: skin.design.functionWeight
            else tuning?.normalWeight ?: skin.design.letterWeight
        )
        if (skin == KeyboardSkin.Apple && !compactSpace && def.viewId == R.id.button_space) {
            gravity = Gravity.END or Gravity.BOTTOM
            setTextColor(faceInk.alpha(.74f))
        } else setTextColor(faceInk)
        if (glass && theme.isDark && def.displayText.isNotEmpty()) {
            // Keep light glyphs distinct over bright wallpaper without darkening the entire key.
            setShadowLayer(dp(.9f), 0f, 0f, 0x8016181c.toInt())
        }
    }.also {
        add(it, lParams(0, 0) { centerInParent() })
        setLabelPadding(it)
    }

    private fun setLabelPadding(mainText: AutoScaleTextView) {
        val x = if (def.viewId == R.id.button_space) hMargin + dp(5) else hMargin + dp(1)
        val y = if (def.margin) vMargin + dp(1) else 0
        mainText.setPadding(x, y, x, if (skin == KeyboardSkin.Apple && !compactSpace && def.viewId == R.id.button_space) dp(4) else y)
    }

    private fun createIcon(def: KeyDef.Appearance.Image) = imageView {
        isClickable = false
        isFocusable = false
        imageTintList = ColorStateList.valueOf(faceInk)
        imageResource = def.src
        if (skin != KeyboardSkin.Classic && def.viewId == R.id.button_caps) {
            isDuplicateParentStateEnabled = true
            imageTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_activated), intArrayOf()),
                intArrayOf(if (proStyle != null || bordered) theme.genericActiveForegroundColor else theme.accentKeyTextColor, faceInk)
            )
        }
    }.also { img ->
        val size = when {
            def.viewId == R.id.button_emoji -> emojiIconSize(AppPrefs.getInstance().keyboard.labelScale)
            else -> {
                val base = when {
                    !material -> 24f
                    landscape -> 23f * .85f
                    resources.configuration.smallestScreenWidthDp >= 600 -> 29f
                    else -> 23f
                }
                dp(base * (tuning?.icons ?: 1f)).roundToInt()
            }
        }
        add(img, lParams(0, 0) {
            centerInParent()
            matchConstraintMaxWidth = size
            matchConstraintMaxHeight = matchConstraintMaxWidth
            leftMargin = hMargin
            rightMargin = hMargin
            topMargin = vMargin + dp(1)
            bottomMargin = topMargin
        })
    }
}
