/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

import ing.fuyaoskyrocket.keyboard.input.keyboardIcon
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.View
import android.widget.ImageView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.FloatRange
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.updateLayoutParams
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.classicDimension
import ing.fuyaoskyrocket.keyboard.data.theme.hasKeyBorders
import ing.fuyaoskyrocket.keyboard.data.theme.hasKeyRipple
import ing.fuyaoskyrocket.keyboard.data.theme.keyVerticalMarginDp
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.ThemePrefs.PunctuationPosition
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardSkin
import ing.fuyaoskyrocket.keyboard.input.AutoScaleTextView
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance.Border
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance.Variant
import ing.fuyaoskyrocket.keyboard.utils.styledFloat
import ing.fuyaoskyrocket.keyboard.utils.unset
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.centerHorizontally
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
import splitties.views.existingOrNewId
import splitties.views.imageResource
import splitties.views.padding
import kotlin.math.min
import kotlin.math.roundToInt

abstract class KeyView(ctx: Context, val theme: Theme, val def: KeyDef.Appearance) :
    CustomGestureView(ctx) {

    val bordered: Boolean
    val borderStroke: Boolean
    val rippled: Boolean
    val radius: Float
    val hMargin: Int
    val vMargin: Int

    private val skin = theme.keyboardSkin
    private val classicSkin = skin == KeyboardSkin.Classic
    protected val material = skin == KeyboardSkin.Material
    protected val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val gridCell = def is KeyDef.Appearance.Text && def.displayText.isEmpty()
    private val pill = material && (def.viewId == R.id.button_space || def.viewId == R.id.button_return ||
            (def is KeyDef.Appearance.Text && def.textSize == 16f && def.textStyle == Typeface.BOLD))
    private val topInset = when {
        !material || gridCell -> 0
        !def.margin && landscape -> dp(3.5f).roundToInt()
        else -> 0
    }
    private val bottomInset = when {
        !material -> 0
        gridCell -> 0
        !def.margin -> if (landscape) topInset else dp(7)
        else -> dp(if (landscape) 6 else 10)
    }
    internal var showsPreview = false

    init {
        val prefs = ThemeManager.prefs
        bordered = theme.hasKeyBorders
        borderStroke = classicSkin && prefs.keyBorderStroke.getValue()
        rippled = !material && theme.hasKeyRipple
        val radiusDp = when {
            classicSkin -> prefs.keyRadius.getValue()
            pill -> 18
            else -> skin.keyRadiusDp
        }
        radius = dp(radiusDp.toFloat())
        val hMarginPref =
            if (landscape) prefs.keyHorizontalMarginLandscape else prefs.keyHorizontalMargin
        hMargin = when {
            material -> dp(2.5f).roundToInt()
            def.margin -> dp(theme.classicDimension(hMarginPref))
            else -> 0
        }
        vMargin = if (def.margin && !material) dp(theme.keyVerticalMarginDp(landscape)) else 0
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
        // key border
        if (material) {
            // The touch target spans the full row. Only the key face is inset.
            if (!pill) applyMaterialFace(hMargin, 0)
        } else if ((bordered && def.border != Border.Off) || def.border == Border.On) {
            val bkgColor = when {
                !classicSkin && def.viewId == R.id.button_space -> theme.spaceBarColor
                def.variant == Variant.Alternative -> theme.altKeyBackgroundColor
                def.variant == Variant.Accent -> theme.accentKeyBackgroundColor
                else -> theme.keyBackgroundColor
            }
            val borderOrShadowWidth = dp(1)
            // background: key border
            appearanceView.background = when {
                !classicSkin -> insetRadiusDrawable(hMargin, vMargin, radius, bkgColor)
                borderStroke -> borderedKeyBackgroundDrawable(
                    bkgColor, theme.keyShadowColor, radius, borderOrShadowWidth, hMargin, vMargin
                )
                else -> shadowedKeyBackgroundDrawable(
                    bkgColor, theme.keyShadowColor, radius, borderOrShadowWidth, hMargin, vMargin
                )
            }
            if (!classicSkin) appearanceView.setPadding(0, 0, 0, 0)
            // foreground: press highlight or ripple
            setupPressHighlight()
        } else {
            // normal press highlight for keys without special background
            // special background is handled in `onSizeChanged()`
            if (def.border != Border.Special) {
                setupPressHighlight()
            }
        }
        add(appearanceView, lParams(matchParent, matchParent) {
            topMargin = topInset
            bottomMargin = bottomInset
        })
    }

    private fun applyMaterialFace(horizontal: Int, vertical: Int) {
        val color = when {
            def.viewId == R.id.button_space -> theme.spaceBarColor
            def.variant == Variant.Accent -> theme.accentKeyBackgroundColor
            pill -> theme.altKeyBackgroundColor
            def.border == Border.Off || (!bordered && def.border != Border.On) -> Color.TRANSPARENT
            def.variant == Variant.Alternative -> theme.altKeyBackgroundColor
            else -> theme.keyBackgroundColor
        }
        fun face(tint: Int) = insetRadiusDrawable(horizontal, vertical, radius, tint)
        appearanceView.background = if (def.viewId == R.id.button_caps) {
            StateListDrawable().apply {
                val active = if (bordered) theme.genericActiveBackgroundColor else theme.accentKeyBackgroundColor
                addState(intArrayOf(android.R.attr.state_activated), face(active))
                addState(intArrayOf(), face(color))
            }
        } else if (color == Color.TRANSPARENT) null else face(color)
        appearanceView.padding = 0
        setupPressHighlight(face(theme.keyPressHighlightColor))
    }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        if (!material || !showsPreview) return
        val preview = pressed && AppPrefs.getInstance().keyboard.popupOnKeyPress.getValue()
        appearanceView.background?.alpha = if (preview) 0 else 255
        appearanceView.foreground?.alpha = if (preview) 0 else 255
        appearanceView.alpha = if (preview) 0.3f else 1f
    }

    internal fun showSwipeHints(swipe: FuyaoKeySwipe) {
        val position = ThemeManager.prefs.punctuationPosition.getValue()
        if (position == PunctuationPosition.None) return
        if (this is AltTextKeyView) useSwipeHints()
        val compact = material || landscape ||
                position == PunctuationPosition.TopRight || this is ImageTextKeyView || this is ImageKeyView
        val hintHeight = dp(if (material) 10 else 11)
        fun badge(action: KeyAction, top: Boolean): View {
            val icon = when (action) {
                KeyAction.Copy -> R.drawable.ic_baseline_content_copy_24
                KeyAction.Paste -> R.drawable.ic_baseline_content_paste_24
                KeyAction.Tab -> R.drawable.ic_baseline_keyboard_tab_24
                else -> null
            }
            val hint = if (icon != null) {
                imageView {
                    configure(theme, icon, Variant.AltForeground)
                    if (material) imageTintList = ColorStateList.valueOf(theme.candidateCommentColor)
                    contentDescription = action.swipeLabel(context)
                }
            } else {
                view(::AutoScaleTextView) {
                    text = action.swipeLabel(context)
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (material) 9f else 10f)
                    setTextColor(if (material) theme.candidateCommentColor else theme.altKeyTextColor)
                    scaleMode = AutoScaleTextView.Mode.Proportional
                    gravity = android.view.Gravity.CENTER
                }
            }
            appearanceView.apply {
                add(hint, lParams(hintHeight, hintHeight) {
                    if (compact) {
                        rightToRight = parentId
                        rightMargin = hMargin + dp(if (material) 2 else 3)
                    } else {
                        centerHorizontally()
                    }
                    if (top) {
                        topToTop = parentId
                        topMargin = vMargin + dp(1)
                    } else {
                        bottomToBottom = parentId
                        bottomMargin = vMargin + dp(1)
                    }
                })
            }
            return hint
        }
        val upper = badge(swipe.up, true)
        if (swipe.down == null || swipe.down == swipe.up) return
        val lower = badge(swipe.down, false)
        if (!compact && this is TextKeyView) {
            mainText.scaleMode = AutoScaleTextView.Mode.Proportional
            mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
                topToTop = unset
                bottomToBottom = unset
                topToBottom = upper.existingOrNewId
                bottomToTop = lower.existingOrNewId
                height = 0
            }
        }
    }

    private fun setupPressHighlight(mask: Drawable? = null) {
        appearanceView.foreground = if (rippled) {
            RippleDrawable(
                ColorStateList.valueOf(theme.keyPressHighlightColor), null,
                // ripple should be masked with an opaque color
                mask ?: highlightMaskDrawable(Color.WHITE)
            )
        } else if (bordered && borderStroke) {
            StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    borderedKeyBackgroundDrawable(
                        Color.TRANSPARENT, theme.keyShadowColor,
                        radius, dp(2), hMargin, vMargin
                    )
                )
            }
        } else {
            StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    // use mask drawable as highlight directly
                    mask ?: highlightMaskDrawable(theme.keyPressHighlightColor)
                )
            }
        }
    }

    private fun highlightMaskDrawable(@ColorInt color: Int): Drawable {
        return if (bordered) insetRadiusDrawable(hMargin, vMargin, radius, color)
        else InsetDrawable(ColorDrawable(color), hMargin, vMargin, hMargin, vMargin)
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
        if (layoutMarginLeft != 0f || layoutMarginRight != 0f) {
            val w = right - left
            val h = bottom - top
            val layoutWidth = (w * (1f - layoutMarginLeft - layoutMarginRight)).roundToInt()
            appearanceView.updateLayoutParams<LayoutParams> {
                leftMargin = (w * layoutMarginLeft).roundToInt()
                rightMargin = (w * layoutMarginRight).roundToInt()
            }
            // sets `measuredWidth` and `measuredHeight` of `AppearanceView`
            // https://developer.android.com/guide/topics/ui/how-android-draws#measure
            appearanceView.measure(
                MeasureSpec.makeMeasureSpec(layoutWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((h - topInset - bottomInset).coerceAtLeast(0), MeasureSpec.EXACTLY)
            )
        }
        super.onLayout(changed, left, top, right, bottom)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (pill) {
            val side = if (def.viewId == R.id.button_space) hMargin else maxOf(hMargin, (w - dp(58)) / 2)
            applyMaterialFace(side, ((h - topInset - bottomInset - dp(36)) / 2).coerceAtLeast(0))
        }
        if (material || bordered) return
        when (def.viewId) {
            R.id.button_space -> {
                val bkgRadius = dp(3f)
                val minHeight = dp(26)
                val hInset = dp(10)
                val vInset = if (h < minHeight) 0 else min((h - minHeight) / 2, dp(16))
                appearanceView.background = insetRadiusDrawable(
                    hInset, vInset, bkgRadius, theme.spaceBarColor
                )
                // InsetDrawable sets padding to container view; remove padding to prevent text from bing clipped
                appearanceView.padding = 0
                // apply press highlight for background area
                setupPressHighlight(
                    insetRadiusDrawable(
                        hInset, vInset, bkgRadius,
                        if (rippled) Color.WHITE else theme.keyPressHighlightColor
                    )
                )
            }
            R.id.button_return -> {
                val drawableSize = min(min(w, h), dp(35))
                val hInset = (w - drawableSize) / 2
                val vInset = (h - drawableSize) / 2
                appearanceView.background = insetOvalDrawable(
                    hInset, vInset, theme.accentKeyBackgroundColor
                )
                appearanceView.padding = 0
                setupPressHighlight(
                    insetOvalDrawable(
                        hInset, vInset, if (rippled) Color.WHITE else theme.keyPressHighlightColor
                    )
                )
            }
        }
    }
}

@SuppressLint("ViewConstructor")
open class TextKeyView(ctx: Context, theme: Theme, def: KeyDef.Appearance.Text) :
    KeyView(ctx, theme, def) {
    val mainText = view(::AutoScaleTextView) {
        isClickable = false
        isFocusable = false
        background = null
        text = def.displayText
        val size = when {
            !material || def.displayText.isEmpty() -> def.textSize
            def.textSize >= 30f -> if (landscape) 26f else 30f
            def.textSize <= 16f -> if (landscape) 15f * 0.85f else 15f
            landscape -> 18f
            resources.configuration.smallestScreenWidthDp >= 600 -> 26f
            else -> 21f
        }
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
        if (material) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        else setTypeface(typeface, def.textStyle)
        setTextColor(
            when (def.variant) {
                Variant.Normal -> theme.keyTextColor
                Variant.AltForeground, Variant.Alternative -> theme.altKeyTextColor
                Variant.Accent -> theme.accentKeyTextColor
            }
        )
    }

    init {
        appearanceView.apply {
            add(mainText, lParams(wrapContent, wrapContent) {
                centerInParent()
            })
        }
    }
}

@SuppressLint("ViewConstructor")
class AltTextKeyView(ctx: Context, theme: Theme, def: KeyDef.Appearance.AltText) :
    TextKeyView(ctx, theme, def) {
    val altText = view(::AutoScaleTextView) {
        isClickable = false
        isFocusable = false
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (material) 9f else 10.666667f)
        if (!material) setTypeface(typeface, Typeface.BOLD)
        text = def.altText
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
        setTextColor(
            when (def.variant) {
                Variant.Normal, Variant.AltForeground, Variant.Alternative ->
                    if (material) theme.candidateCommentColor else theme.altKeyTextColor
                Variant.Accent -> theme.accentKeyTextColor
            }
        )
    }

    init {
        appearanceView.apply {
            add(altText, lParams(wrapContent, wrapContent))
        }
        applyLayout(resources.configuration.orientation)
    }

    private fun applyTopRightAltTextPosition() {
        mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            // reset
            topMargin = 0
            bottomToTop = unset
            // set
            topToTop = parentId
            bottomToBottom = parentId
        }
        altText.visibility = View.VISIBLE
        altText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            // reset
            bottomToBottom = unset; bottomMargin = 0
            // set
            topToTop = parentId; topMargin = vMargin
            leftToLeft = unset
            rightToRight = parentId; rightMargin = hMargin + dp(if (material) 2 else 4)
        }
    }

    private fun applyBottomAltTextPosition() {
        mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            // reset
            bottomToBottom = unset
            // set
            topToTop = parentId; topMargin = vMargin
            bottomToTop = altText.existingOrNewId
        }
        altText.visibility = View.VISIBLE
        altText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            // reset
            topToTop = unset; topMargin = 0
            rightMargin = 0
            // set
            leftToLeft = parentId
            rightToRight = parentId
            bottomToBottom = parentId; bottomMargin = vMargin + dp(2)
        }
    }

    private fun applyNoAltTextPosition() {
        mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            // reset
            topMargin = 0
            bottomToTop = unset
            // set
            topToTop = parentId
            bottomToBottom = parentId
        }
        altText.visibility = View.GONE
    }

    private var usingSwipeHints = false

    internal fun useSwipeHints() {
        usingSwipeHints = true
        applyNoAltTextPosition()
    }

    private fun applyLayout(orientation: Int) {
        if (usingSwipeHints) return
        when (ThemeManager.prefs.punctuationPosition.getValue()) {
            PunctuationPosition.Bottom -> if (material || orientation == Configuration.ORIENTATION_LANDSCAPE)
                applyTopRightAltTextPosition() else applyBottomAltTextPosition()
            PunctuationPosition.TopRight -> applyTopRightAltTextPosition()
            PunctuationPosition.None -> applyNoAltTextPosition()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        if (ThemeManager.prefs.punctuationPosition.getValue() == PunctuationPosition.TopRight) {
            return
        }
        applyLayout(newConfig.orientation)
    }
}

@SuppressLint("ViewConstructor")
class ImageKeyView(ctx: Context, theme: Theme, def: KeyDef.Appearance.Image) :
    KeyView(ctx, theme, def) {
    val img = imageView {
        configure(theme, def.src, def.variant)
        if (material && def.viewId == R.id.button_caps) {
            isDuplicateParentStateEnabled = true
            imageTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_activated), intArrayOf()),
                intArrayOf(if (bordered) theme.genericActiveForegroundColor else theme.accentKeyTextColor, theme.keyTextColor)
            )
        }
    }

    fun setIcon(@DrawableRes icon: Int) {
        img.imageResource = theme.keyboardIcon(icon)
    }

    init {
        val size = when {
            !material -> wrapContent
            landscape -> dp(23f * .85f).roundToInt()
            resources.configuration.smallestScreenWidthDp >= 600 -> dp(29)
            else -> dp(23)
        }
        appearanceView.apply {
            add(img, lParams(size, size) {
                centerInParent()
            })
        }
    }
}

private fun ImageView.configure(theme: Theme, @DrawableRes src: Int, variant: Variant) = apply {
    isClickable = false
    isFocusable = false
    imageTintList = ColorStateList.valueOf(
        when (variant) {
            Variant.Normal -> theme.keyTextColor
            Variant.AltForeground, Variant.Alternative -> theme.altKeyTextColor
            Variant.Accent -> theme.accentKeyTextColor
        }
    )
    imageResource = theme.keyboardIcon(src)
}

@SuppressLint("ViewConstructor")
class ImageTextKeyView(ctx: Context, theme: Theme, def: KeyDef.Appearance.ImageText) :
    TextKeyView(ctx, theme, def) {
    val img = imageView {
        configure(theme, def.src, def.variant)
    }

    init {
        appearanceView.apply {
            add(img, lParams(dp(13), dp(13)))
        }
        mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            centerHorizontally()
            bottomToBottom = parentId
            bottomMargin = vMargin + dp(4)
            topToTop = unset
        }
        img.updateLayoutParams<ConstraintLayout.LayoutParams> {
            centerHorizontally()
            topToTop = parentId
        }
        if (material) {
            mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
                bottomMargin = 0
                centerInParent()
            }
            img.updateLayoutParams<ConstraintLayout.LayoutParams> {
                leftToLeft = parentId
                rightToRight = unset
                leftMargin = hMargin + dp(2)
                topMargin = dp(1)
                width = dp(10)
                height = dp(10)
            }
        } else updateMargins(resources.configuration.orientation)
    }

    private fun updateMargins(orientation: Int) {
        when (orientation) {
            Configuration.ORIENTATION_LANDSCAPE -> {
                mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
                    bottomMargin = vMargin + dp(2)
                }
                img.updateLayoutParams<ConstraintLayout.LayoutParams> {
                    topMargin = vMargin + dp(4)
                }
            }
            else -> {
                mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
                    bottomMargin = vMargin + dp(4)
                }
                img.updateLayoutParams<ConstraintLayout.LayoutParams> {
                    topMargin = vMargin + dp(8)
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        if (!material) updateMargins(newConfig.orientation)
    }
}
