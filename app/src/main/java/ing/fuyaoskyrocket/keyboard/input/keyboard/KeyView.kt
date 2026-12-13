/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

import ing.fuyaoskyrocket.keyboard.data.theme.GboardProStyle

import ing.fuyaoskyrocket.keyboard.data.theme.appleGlass

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.annotation.FloatRange
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.graphics.ColorUtils
import androidx.core.view.updateLayoutParams
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.ThemePrefs.PunctuationPosition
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
import ing.fuyaoskyrocket.keyboard.input.keyboardIcon
import ing.fuyaoskyrocket.keyboard.utils.alpha
import ing.fuyaoskyrocket.keyboard.utils.styledFloat
import ing.fuyaoskyrocket.keyboard.utils.unset
import kotlin.math.roundToInt
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.parentId
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.imageResource

abstract class KeyView internal constructor(
    ctx: Context, val theme: Theme, val def: KeyDef.Appearance, row: KeyRowGeometry
) :
    CustomGestureView(ctx) {

    val bordered: Boolean
    private val rippled: Boolean
    val radius: Float
    private val requestedHMargin: Int
    private val requestedVMargin: Int
    protected var hMargin: Int
        private set
    protected var vMargin: Int
        private set

    private val gridCell = def is KeyDef.Appearance.Text && def.displayText.isEmpty()
    internal val skin = row.skin
    private val classicSkin = skin == KeyboardSkin.Classic
    private var hintScale = AppPrefs.getInstance().keyboard.hintScale
    protected val material = skin == KeyboardSkin.Material
    protected val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val pill = material && (def.viewId == R.id.button_return ||
            (def is KeyDef.Appearance.Text && def.textSize == 16f && def.textStyle == Typeface.BOLD))
    private val numberRow = material && !def.margin && !gridCell
    private val proStyle = row.proStyle
    private val proShape: ProShape? = proStyle?.let { proShape(it, def.proRole()) }
    private val topInset = if (numberRow && landscape) dp(3.5f).roundToInt()
        else row.top + dp(proShape?.top ?: 0f).roundToInt()
    private val bottomInset = if (numberRow) (if (landscape) topInset else dp(7))
        else row.bottom + dp(proShape?.bottom ?: 0f).roundToInt()
    private val groupInset = if (def.viewId == R.id.button_caps || def.viewId == R.id.button_backspace)
        row.groupInset else 0
    protected val glass = ThemeManager.prefs.blurKeyboard.getValue()
    private val role = when {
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

    internal val faceInk = when {
        proStyle == GboardProStyle.Nothing -> Color.WHITE
        proStyle != null && proStyle != GboardProStyle.Expressive -> theme.keyTextColor
        proStyle != null && role == GlassRole.Action -> theme.accentKeyTextColor
        proStyle != null -> if (def.variant == Variant.Alternative) theme.altKeyTextColor else theme.keyTextColor
        appleGlass && role == GlassRole.Action -> Color.WHITE
        glass && !gridCell && !paletteCap && role != GlassRole.Action ->
            if (theme.isDark) Color.WHITE else 0xff101216.toInt()
        def.variant == Variant.Alternative || def.variant == Variant.AltForeground -> theme.altKeyTextColor
        def.variant == Variant.Accent -> theme.accentKeyTextColor
        else -> theme.keyTextColor
    }

    private var capFill: CapFill? = null
    private var proPaints: ProPaints? = null
    private val classicFace: ClassicFace?
    private val castsShadow get() = classicFace == ClassicFace.Raised

    internal val faceBounds: Rect
        get() {
            updateBounds()
            val bottom = if (castsShadow)
                maxOf(vMargin, dp(1)) else vMargin
            return Rect(bounds.left + hMargin, bounds.top + vMargin, bounds.right - hMargin, bounds.bottom - bottom)
        }

    internal fun previewVisible(visible: Boolean) {
        appearanceView.visibility = if (visible) View.INVISIBLE else View.VISIBLE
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
        rippled = classicSkin && prefs.keyRippleEffect.getValue() && KeyboardMotion.shouldAnimate()
        radius = when {
            classicSkin -> dp(prefs.keyRadius.getValue().toFloat())
            pill -> Float.MAX_VALUE
            else -> dp(skin.keyRadiusDp)
        }
        val hMarginPref =
            if (landscape) prefs.keyHorizontalMarginLandscape else prefs.keyHorizontalMargin
        requestedHMargin = when {
            material -> dp(proShape?.side ?: 2.5f).roundToInt()
            skin == KeyboardSkin.Apple -> dp(3)
            def.margin -> dp(theme.classicDimension(hMarginPref))
            else -> 0
        }
        requestedVMargin = if (def.margin && classicSkin) dp(theme.keyVerticalMarginDp(landscape)) else 0
        hMargin = requestedHMargin
        vMargin = requestedVMargin
    }

    private val cachedLocation = intArrayOf(0, 0)
    private val cachedBounds = Rect()
    private var boundsValid = false
    val bounds: Rect
        get() = cachedBounds.also {
            if (!boundsValid) updateBounds()
        }

    /**
     * KeyView content left margin, in percentage of parent width
     */
    @FloatRange(0.0, 1.0)
    var layoutMarginLeft = 0f

    /**
     * KeyView content right margin, in percentage of parent width
     */
    @FloatRange(0.0, 1.0)
    var layoutMarginRight = 0f

    /**
     * [KeyView] contains 2 parts: `TouchEventView` and `AppearanceView`.
     *
     * `TouchEventView` is the outer [CustomGestureView] that handles touch events.
     *
     * `AppearanceView` in the inner [ConstraintLayout], it can be smaller than its parent,
     * and holds the [bounds] for popup.
     */
    protected val appearanceView = constraintLayout {
        // sync any state from parent
        isDuplicateParentStateEnabled = true
    }

    init {
        // trigger setEnabled(true)
        isEnabled = true
        isClickable = true
        isHapticFeedbackEnabled = false
        if (def.viewId > 0) {
            id = def.viewId
        }
        // The touch target spans the full row. Only the key face is inset.
        when {
            classicSkin -> applyClassicFace()
            proStyle != null && proShape != null -> applyProFace(proStyle, proShape)
            else -> applyModernFace()
        }
        add(appearanceView, lParams(matchParent, matchParent) {
            topMargin = topInset
            bottomMargin = bottomInset
            if (def.viewId == R.id.button_caps) rightMargin = groupInset
            if (def.viewId == R.id.button_backspace) leftMargin = groupInset
        })
    }

    private fun applyClassicFace(w: Int = width, h: Int = height) {
        val face = classicFace ?: return
        val special = face == ClassicFace.Space || face == ClassicFace.Return
        if (special && (w <= 0 || h <= 0)) return
        appearanceView.drawClassicKey(face, theme, def.variant, radius, hMargin, vMargin, pressTint, rippled, w, h)
    }

    private fun applyProFace(style: GboardProStyle, shape: ProShape) {
        val surface = when {
            def.viewId == R.id.button_space -> theme.spaceBarColor
            def.variant == Variant.Accent -> theme.accentKeyBackgroundColor
            def.border == Border.Off || (!bordered && def.border != Border.On && !pill) -> Color.TRANSPARENT
            def.variant == Variant.Alternative || pill -> theme.altKeyBackgroundColor
            else -> theme.keyBackgroundColor
        }
        fun drawable(colors: ProPaints): Drawable = InsetDrawable(
            ProKeyDrawable(colors, shape, radius, resources.displayMetrics.density,
                style == GboardProStyle.LiquidGlass, theme.isDark), hMargin, 0, hMargin, 0)
        val colors = proPaints(theme, style, def.proRole(), surface, glass)
        previewSurface = colors.rest.first()
        proPaints = colors
        appearanceView.background = if (def.viewId == R.id.button_caps) {
            StateListDrawable().apply {
                val active = theme.genericActiveBackgroundColor
                addState(intArrayOf(android.R.attr.state_activated), drawable(ProPaints(
                    intArrayOf(active), intArrayOf(ColorUtils.compositeColors(theme.keyPressHighlightColor, active)))))
                addState(intArrayOf(), drawable(colors))
            }
        } else drawable(colors)
        appearanceView.setPadding(0, 0, 0, 0)
    }


    private fun applyModernFace() {
        val color = when {
            def.viewId == R.id.button_space -> theme.spaceBarColor
            def.variant == Variant.Accent -> theme.accentKeyBackgroundColor
            pill -> theme.altKeyBackgroundColor
            def.border == Border.Off || (!bordered && def.border != Border.On) -> Color.TRANSPARENT
            def.variant == Variant.Alternative -> theme.altKeyBackgroundColor
            else -> theme.keyBackgroundColor
        }
        fun face(tint: Int, active: Boolean = false): Drawable {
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
            val cap = GlassKeyCapDrawable(stops, radius, theme.isDark, resources.displayMetrics.density, glass)
            return InsetDrawable(cap, hMargin, 0, hMargin, 0)
        }
        appearanceView.background = if (def.viewId == R.id.button_caps) {
            StateListDrawable().apply {
                val active = if (bordered) theme.genericActiveBackgroundColor else theme.accentKeyBackgroundColor
                addState(intArrayOf(android.R.attr.state_activated), face(active, active = true))
                addState(intArrayOf(), face(color))
            }
        } else if (color == Color.TRANSPARENT &&
            (def.border == Border.Off || !glass)) null else face(color)
        appearanceView.setPadding(0, 0, 0, 0)
        val lip = if (capFill != null) dp(if (theme.isDark) .75f else .85f).roundToInt() else 0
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

    private var upperHint: View? = null
    private var lowerHint: View? = null
    private var preferCorner = false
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
        if (swipe == null && def !is KeyDef.Appearance.AltText) return
        val position = ThemeManager.prefs.punctuationPosition.getValue()
        if (position == PunctuationPosition.None) return
        if (classicSkin) {
            // Upstream uses a single bold alternate label. Fuyao swipes remain on the key.
            val letter = def as? KeyDef.Appearance.AltText ?: return
            val label = swipe?.up?.swipeLabel(context) ?: letter.altText
            preferCorner = landscape || position == PunctuationPosition.TopRight
            val ink = if (glass) hintColor() else theme.altKeyTextColor
            if (preferCorner) upperHint = addHint(label, true, ink)
            else lowerHint = addHint(label, false, ink)
            return
        }
        if (swipe != null) {
            val ink = hintColor()
            upperHint = addHint(swipe.up.swipeLabel(context), true, ink)
            swipe.down?.takeUnless { it == swipe.up }?.let { lowerHint = addHint(it.swipeLabel(context), false, ink) }
            return
        }
        val text = (def as KeyDef.Appearance.AltText).altText
        if (text.singleOrNull()?.isDigit() != true &&
            AppPrefs.getInstance().keyboard.swipeSymbolDirection.getValue() == SwipeSymbolDirection.Disabled
        ) return
        upperHint = addHint(text, true, hintColor())
    }

    private fun hintBase(top: Boolean) = if (classicSkin) CLASSIC_HINT_DP else if (top) 9.25f else 9f

    internal fun previewSizes(label: Float, hint: Float) {
        hintScale = hint
        (upperHint as? AutoScaleTextView)?.setTextSize(TypedValue.COMPLEX_UNIT_DIP, hintBase(true) * hint)
        (lowerHint as? AutoScaleTextView)?.setTextSize(TypedValue.COMPLEX_UNIT_DIP, hintBase(false) * hint)
        if (this is TextKeyView) mainText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, baseSize * label)
        requestLayout()
    }

    private fun addHint(label: String, top: Boolean, ink: Int): View {
        val hint = view(::AutoScaleTextView) {
            applyKeyboardFont { if (classicSkin) setTypeface(typeface, Typeface.BOLD) }
            text = label
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, hintBase(top) * hintScale)
            setTextColor(ink)
            scaleMode = AutoScaleTextView.Mode.Proportional
            gravity = Gravity.CENTER
        }
        appearanceView.apply {
            add(hint, lParams(wrapContent, wrapContent) {
                if (top) topToTop = parentId else bottomToBottom = parentId
            })
        }
        return hint
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val targetWidth = MeasureSpec.getSize(widthMeasureSpec)
        val params = appearanceView.layoutParams as LayoutParams
        if (layoutMarginLeft != 0f || layoutMarginRight != 0f) {
            params.leftMargin = (targetWidth * layoutMarginLeft).roundToInt()
            params.rightMargin = (targetWidth * layoutMarginRight).roundToInt()
        }
        val width = targetWidth - params.leftMargin - params.rightMargin
        val height = MeasureSpec.getSize(heightMeasureSpec) - topInset - bottomInset
        if (classicSkin) fitClassicSpacing(width, height)
        if (upperHint != null || lowerHint != null || this is ImageTextKeyView) {
            val bottom = if (castsShadow) maxOf(vMargin, dp(1)) else vMargin
            val lineHeight = (this as? TextKeyView)?.mainText?.paint?.fontSpacing ?: dp(24f)
            val layout = if (classicSkin) classicHintLayout(
                width - 2 * hMargin, height - vMargin - bottom,
                resources.displayMetrics.density, hintScale, preferCorner
            ) else hintLayout(
                width - 2 * hMargin, height - vMargin - bottom,
                lineHeight, resources.displayMetrics.density, hintScale,
                shortcut = this is ImageTextKeyView, preferCorner = preferCorner
            )
            if (appliedLayout != layout) {
                appliedLayout = layout
                applyHintLayout(layout, bottom)
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun fitClassicSpacing(width: Int, height: Int) {
        val x = fitKeyMargin(requestedHMargin, width, dp(16))
        val y = fitKeyMargin(requestedVMargin, height, dp(16))
        if (hMargin == x && vMargin == y) return
        hMargin = x
        vMargin = y
        appliedLayout = null
        applyClassicFace()
        if (this is TextKeyView) setLabelPadding()
        if (this is ImageKeyView) img.updateLayoutParams<ConstraintLayout.LayoutParams> {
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
        if (this is ImageTextKeyView) {
            img.visibility = if (layout.shortcutSize > 0) VISIBLE else GONE
            img.updateLayoutParams<ConstraintLayout.LayoutParams> {
                width = layout.shortcutSize
                height = width
                leftMargin = hMargin + layout.side
                topMargin = vMargin + layout.edge
            }
        }
        val side = hMargin + layout.labelHorizontalInset
        val vertical = layout.labelVerticalInset
        if (this is TextKeyView) {
            val top = if (classicSkin) vMargin else vMargin + vertical
            mainText.setPadding(side, top, side, bottom + vertical)
        } else if (this is ImageKeyView) {
            img.updateLayoutParams<ConstraintLayout.LayoutParams> {
                leftMargin = side
                rightMargin = side
                topMargin = vMargin + vertical
                bottomMargin = bottom + vertical
            }
        }
    }

    private fun setupPressHighlight(mask: Drawable) {
        appearanceView.foreground = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), mask)
        }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        appearanceView.alpha = if (enabled) 1f else styledFloat(android.R.attr.disabledAlpha)
    }

    fun updateBounds() {
        val (x, y) = cachedLocation.also { appearanceView.getLocationInWindow(it) }
        cachedBounds.set(x, y, x + appearanceView.width, y + appearanceView.height)
        boundsValid = true
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        boundsValid = false
        super.onLayout(changed, left, top, right, bottom)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (classicFace == ClassicFace.Space || classicFace == ClassicFace.Return) applyClassicFace(w, h)
    }
}

@SuppressLint("ViewConstructor")
open class TextKeyView internal constructor(
    ctx: Context, theme: Theme, def: KeyDef.Appearance.Text,
    row: KeyRowGeometry = KeyRowGeometry(KeyboardSkin.Material)
) : KeyView(ctx, theme, def, row) {
    internal var baseSize = 0f
        private set
    val mainText = view(::AutoScaleTextView) {
        isClickable = false
        isFocusable = false
        background = null
        text = if (def.viewId == R.id.button_space) "Rime" else def.displayText
        gravity = Gravity.CENTER
        scaleMode = AutoScaleTextView.Mode.Proportional
        useLetterMetrics = def is KeyDef.Appearance.AltText && def.displayText.singleOrNull()?.isLetter() == true
        val size = when {
            def.explicitBaseSize || skin == KeyboardSkin.Classic || def.displayText.isEmpty() -> def.textSize
            def.viewId == R.id.button_space -> if (landscape) 10f else 12f
            def.textSize <= 16f -> if (landscape) 13f else 15f
            landscape -> 18f
            resources.configuration.smallestScreenWidthDp >= 600 -> 26f
            else -> 21f
        }
        baseSize = size
        val prefs = AppPrefs.getInstance().keyboard
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size * if (def.displayText.isEmpty()) prefs.pickerScale else prefs.labelScale)
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
        val function = def.textStyle == Typeface.BOLD || def.variant == Variant.Alternative
        applyKeyboardFont(if (function) KeyboardWeight.Medium else KeyboardWeight.Regular) {
            if (skin != KeyboardSkin.Classic) {
                val weight = when {
                    skin == KeyboardSkin.Apple -> if (function) 500 else 420
                    function -> 600
                    else -> 500
                }
                typeface = Typeface.create(Typeface.SANS_SERIF, weight, false)
            } else setTypeface(typeface, def.textStyle)
        }
        if (skin == KeyboardSkin.Apple && def.viewId == R.id.button_space) {
            gravity = Gravity.END or Gravity.BOTTOM
            setTextColor(faceInk.alpha(.74f))
        } else setTextColor(faceInk)
        if (glass && theme.isDark && def.displayText.isNotEmpty()) {
            // Keep light glyphs distinct over bright wallpaper without darkening the entire key.
            setShadowLayer(dp(.9f), 0f, 0f, 0x8016181c.toInt())
        }
    }

    init {
        appearanceView.apply {
            add(mainText, lParams(0, 0) {
                centerInParent()
            })
        }
        setLabelPadding()
    }

    internal fun setLabelPadding() {
        val x = if (def.viewId == R.id.button_space) hMargin + dp(5) else hMargin + dp(1)
        val y = if (def.margin) vMargin + dp(1) else 0
        mainText.setPadding(x, y, x, if (skin == KeyboardSkin.Apple && def.viewId == R.id.button_space) dp(4) else y)
    }
}

@SuppressLint("ViewConstructor")
class ImageKeyView internal constructor(ctx: Context, theme: Theme, def: KeyDef.Appearance.Image, row: KeyRowGeometry) :
    KeyView(ctx, theme, def, row) {
    val img = imageView {
        configure(theme, def.src, faceInk)
        if (skin != KeyboardSkin.Classic && def.viewId == R.id.button_caps) {
            isDuplicateParentStateEnabled = true
            imageTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_activated), intArrayOf()),
                intArrayOf(if (bordered) theme.genericActiveForegroundColor else theme.accentKeyTextColor, faceInk)
            )
        }
    }

    fun setIcon(@DrawableRes icon: Int) {
        img.imageResource = theme.keyboardIcon(icon)
    }

    init {
        val size = when {
            !material -> dp(24)
            landscape -> dp(23f * .85f).roundToInt()
            resources.configuration.smallestScreenWidthDp >= 600 -> dp(29)
            else -> dp(23)
        }
        appearanceView.apply {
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
}

private fun ImageView.configure(theme: Theme, @DrawableRes src: Int, ink: Int) = apply {
    isClickable = false
    isFocusable = false
    imageTintList = ColorStateList.valueOf(ink)
    imageResource = theme.keyboardIcon(src)
}

@SuppressLint("ViewConstructor")
class ImageTextKeyView internal constructor(ctx: Context, theme: Theme, def: KeyDef.Appearance.ImageText, row: KeyRowGeometry) :
    TextKeyView(ctx, theme, def, row) {
    val img = imageView {
        configure(theme, def.src, faceInk)
    }

    init {
        // The small Emoji shortcut stays clear of both swipe hints on short rows.
        appearanceView.apply {
            add(img, lParams(wrapContent, wrapContent) {
                leftToLeft = parentId
                topToTop = parentId
            })
        }
    }
}
