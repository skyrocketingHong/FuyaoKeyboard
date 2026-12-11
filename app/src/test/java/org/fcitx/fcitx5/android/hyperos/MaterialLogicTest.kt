/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package org.fcitx.fcitx5.android.hyperos

import org.fcitx.fcitx5.android.hyperos.HyperOsImeBridge.MaterialLevel
import org.junit.Assert
import org.junit.Test

class MaterialLogicTest {

    private val systemMaterial = MaterialProbes(
        isHyperOs = true,
        blurSupported = true,
        blurSettingEnabled = true,
        advancedVisualRelease = MIN_ADVANCED_VISUAL_RELEASE,
        hiddenViewMethodCount = RECIPE_VIEW_METHOD_COUNT,
        hyperMaterialSetterPresent = true,
    )

    @Test
    fun materialDoesNotDependOnTheBottomBarProperty() {
        // a device may ship the blur without supporting the MIUI bottom bar
        val probes = systemMaterial.copy(isHyperOs = false)
        Assert.assertEquals(MaterialLevel.SystemMaterial, decideMaterialLevel(probes))
    }

    @Test
    fun nonHyperOsIsNone() {
        val probes = MaterialProbes(isHyperOs = false, crossWindowBlurEnabled = true)
        Assert.assertEquals(MaterialLevel.AospBlur, decideMaterialLevel(probes))
        Assert.assertEquals(
            MaterialLevel.None,
            decideMaterialLevel(probes.copy(crossWindowBlurEnabled = false))
        )
    }

    @Test
    fun hyperOsWithoutRealBlurIsApproximate() {
        val probes = MaterialProbes(isHyperOs = true)
        Assert.assertEquals(MaterialLevel.Approximate, decideMaterialLevel(probes))
    }

    @Test
    fun everyConditionHolds() {
        Assert.assertEquals(MaterialLevel.SystemMaterial, decideMaterialLevel(systemMaterial))
        val newer = systemMaterial.copy(advancedVisualRelease = MIN_ADVANCED_VISUAL_RELEASE + 1)
        Assert.assertEquals(MaterialLevel.SystemMaterial, decideMaterialLevel(newer))
    }

    @Test
    fun missingConditionFallsBack() {
        listOf(
            systemMaterial.copy(blurSupported = false),
            systemMaterial.copy(blurSettingEnabled = false),
            systemMaterial.copy(advancedVisualRelease = MIN_ADVANCED_VISUAL_RELEASE - 1),
            systemMaterial.copy(advancedVisualRelease = null),
            systemMaterial.copy(hiddenViewMethodCount = RECIPE_VIEW_METHOD_COUNT - 1),
            systemMaterial.copy(hyperMaterialSetterPresent = false),
        ).forEach { probes ->
            val withBlur = probes.copy(crossWindowBlurEnabled = true)
            Assert.assertEquals(MaterialLevel.AospBlur, decideMaterialLevel(withBlur))
            val withoutBlur = probes.copy(crossWindowBlurEnabled = false)
            Assert.assertEquals(MaterialLevel.Approximate, decideMaterialLevel(withoutBlur))
        }
    }

    @Test
    fun propertyAndSettingParsing() {
        listOf("true", "True", "1", "on", " yes ").forEach { Assert.assertTrue(isTruthy(it)) }
        listOf("false", "0", "off", "", null).forEach { Assert.assertFalse(isTruthy(it)) }

        Assert.assertEquals(6, leadingInt("6"))
        Assert.assertEquals(6, leadingInt(" 6.0.1"))
        Assert.assertNull(leadingInt("OS3"))
        Assert.assertNull(leadingInt(null))
    }

    @Test
    fun blurRadiusFollowsDensityAndStaysInBounds() {
        Assert.assertEquals(60, backgroundBlurRadius(3f))
        Assert.assertEquals(61, backgroundBlurRadius(3.05f))
        Assert.assertEquals(400, backgroundBlurRadius(30f))
        Assert.assertEquals(0, backgroundBlurRadius(-1f))
    }
}
