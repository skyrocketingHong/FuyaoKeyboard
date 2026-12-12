/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.hyperos

import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge.MaterialLevel
import org.junit.Assert
import org.junit.Test

class MaterialLogicTest {

    private val systemMaterial = MaterialProbes(
        isHyperOs = true,
        blurSupported = true,
        blurSettingEnabled = true,
        vendorBlurMethodsPresent = true,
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
    fun optionalVisualPropertiesDoNotGateTheCoreBlurMethods() {
        Assert.assertEquals(MaterialLevel.SystemMaterial, decideMaterialLevel(systemMaterial))
        val unknown = systemMaterial.copy(blurSupported = null, blurSettingEnabled = null)
        Assert.assertEquals(MaterialLevel.SystemMaterial, decideMaterialLevel(unknown))
    }

    @Test
    fun missingConditionFallsBack() {
        listOf(
            systemMaterial.copy(blurSupported = false),
            systemMaterial.copy(blurSettingEnabled = false),
            systemMaterial.copy(vendorBlurMethodsPresent = false),
            systemMaterial.copy(vendorBlurWhitelisted = false),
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
        Assert.assertEquals(96, backgroundBlurRadius(3f, 32))
        Assert.assertEquals(61, backgroundBlurRadius(3.05f, 20))
        Assert.assertEquals(400, backgroundBlurRadius(30f, 80))
        Assert.assertEquals(0, backgroundBlurRadius(-1f, 20))
        Assert.assertEquals(0, backgroundBlurRadius(3f, 0))
    }
}
