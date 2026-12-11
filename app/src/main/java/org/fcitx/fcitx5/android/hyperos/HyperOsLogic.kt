/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package org.fcitx.fcitx5.android.hyperos

import org.fcitx.fcitx5.android.hyperos.HyperOsImeBridge.MaterialLevel

// Pure logic of HyperOsImeBridge: no framework access, so it is unit-tested on the host JVM.

internal const val NOT_SET = "not set"
internal const val UNKNOWN = "unknown"

internal fun formatValue(value: String?): String = value?.takeIf { it.isNotBlank() } ?: NOT_SET

internal fun formatPx(value: Int?): String = value?.let { "$it px" } ?: UNKNOWN

internal fun formatPxPair(first: Int?, second: Int?): String =
    if (first == null || second == null) UNKNOWN else "$first px / $second px"

internal fun formatAndroidVersion(release: String, apiLevel: Int): String = "$release (API $apiLevel)"

private val LEADING_INT = Regex("^\\s*-?\\d+")
private val TRUTHY = setOf("1", "y", "yes", "on", "true")

/** Integer a system property or setting starts with, like `SystemProperties.getInt()`; `null` when there is none. */
internal fun leadingInt(value: String?): Int? =
    value?.let { LEADING_INT.find(it)?.value?.trim()?.toIntOrNull() }

/** Same spellings as `SystemProperties.getBoolean()`. */
internal fun isTruthy(value: String?): Boolean = value?.lowercase()?.trim() in TRUTHY

/** Number of `View` methods the material recipe calls. */
internal const val RECIPE_VIEW_METHOD_COUNT = 8

/** Lowest `persist.sys.advanced_visual_release` that ships the keyboard material. */
internal const val MIN_ADVANCED_VISUAL_RELEASE = 6

/** Lowest `ro.mi.os.version.code` that has `setMiBackgroundBlendColors`. */
internal const val MIN_BLEND_COLOR_OS_VERSION_CODE = 3

private const val MIN_BACKGROUND_BLUR_RADIUS = 0
private const val MAX_BACKGROUND_BLUR_RADIUS = 400

internal data class MaterialProbes(
    val isHyperOs: Boolean,
    val blurSupported: Boolean = false,
    val blurSettingEnabled: Boolean = false,
    /** `persist.sys.advanced_visual_release`, `null` when it is not set. */
    val advancedVisualRelease: Int? = null,
    /** How many of the recipe's [RECIPE_VIEW_METHOD_COUNT] `View` methods resolve. */
    val hiddenViewMethodCount: Int = 0,
    /** Whether the static `InputMethodServiceInjector.setHyperMaterialEnabled` resolves. */
    val hyperMaterialSetterPresent: Boolean = false,
    /** `null` when the WindowManager could not be asked. */
    val crossWindowBlurEnabled: Boolean? = null,
)

/**
 * Whether the system grants the effect is only visible on a device; the cloud-controlled package
 * blacklist and corner whitelist of the system cannot be read and play no part here.
 *
 * The material does not depend on the bottom-bar property: a device may support the blur without
 * supporting the MIUI bottom bar, so the blur probes alone decide the first two levels.
 */
internal fun decideMaterialLevel(probes: MaterialProbes): MaterialLevel = when {
    probes.blurSupported && probes.blurSettingEnabled &&
        (probes.advancedVisualRelease ?: 0) >= MIN_ADVANCED_VISUAL_RELEASE &&
        probes.hiddenViewMethodCount >= RECIPE_VIEW_METHOD_COUNT &&
        probes.hyperMaterialSetterPresent -> MaterialLevel.SystemMaterial
    probes.crossWindowBlurEnabled == true -> MaterialLevel.AospBlur
    // HyperOS without any real blur still gets the translucent panel of the skin
    probes.isHyperOs -> MaterialLevel.Approximate
    else -> MaterialLevel.None
}

internal fun backgroundBlurRadius(density: Float): Int =
    (20 * density + 0.5f).toInt().coerceIn(MIN_BACKGROUND_BLUR_RADIUS, MAX_BACKGROUND_BLUR_RADIUS)

// 0xFF000000 and 0x66000000
private const val OPAQUE_ALPHA = -0x1000000
private const val TRANSLUCENT_ALPHA = 0x66000000

/** Arguments of `customizeBottomViewColor(boolean, int, int, int)`. */
internal data class BottomBarColorArgs(
    /** Its meaning is unknown; it is `true` in every non-floating case. */
    val flag: Boolean,
    val background: Int,
    val inverseOpaque: Int,
    val inverseTranslucent: Int,
)

internal fun inverseColor(color: Int): Int = color.inv() and 0xFFFFFF

internal fun bottomBarColorArgs(backgroundColor: Int, transparent: Boolean): BottomBarColorArgs {
    if (transparent) return BottomBarColorArgs(true, 0, 0, 0)
    val inverse = inverseColor(backgroundColor)
    return BottomBarColorArgs(true, backgroundColor, inverse or OPAQUE_ALPHA, inverse or TRANSLUCENT_ALPHA)
}

/** Argument of `setMiuiPhraseThemeFollowInputMethod(int)`. */
internal fun phraseThemeArg(isDark: Boolean): Int = if (isDark) 2 else 1
