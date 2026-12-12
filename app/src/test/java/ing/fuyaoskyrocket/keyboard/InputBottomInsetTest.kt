/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.bottomBackdropHeight
import ing.fuyaoskyrocket.keyboard.input.remainingBottomBarInset
import ing.fuyaoskyrocket.keyboard.input.toolbarCornerInset
import org.junit.Assert.assertEquals
import org.junit.Test

class InputBottomInsetTest {
    @Test
    fun sharedGestureAndNavigationAreaIsPaintedOnlyOnce() {
        for (gap in listOf(0, 18, 60)) {
            val inner = remainingBottomBarInset(60, 60, gap, landscape = true)
            val outer = bottomBackdropHeight(60, gap)
            assertEquals(60, inner + outer)
            assertEquals(gap, outer)
        }
    }

    @Test
    fun extensionIsLimitedToANavigationStripInsideTheWindow() {
        assertEquals(0, bottomBackdropHeight(0, 60))
        assertEquals(0, bottomBackdropHeight(60, -1))
        assertEquals(0, bottomBackdropHeight(60, 220))
        assertEquals(0, remainingBottomBarInset(0, 60, 60))
        assertEquals(60, bottomBackdropHeight(60, 60))
    }

    @Test
    fun vendorControlsAndGestureHandleShareOneBottomBackground() {
        assertEquals(180, bottomBackdropHeight(60, 180, vendorLimit = 700))
        assertEquals(0, remainingBottomBarInset(60, 60, 180))
        assertEquals(0, bottomBackdropHeight(60, 720, vendorLimit = 700))
        assertEquals(0, bottomBackdropHeight(60, 180))
    }

    @Test
    fun largeTopCornersKeepToolbarContentInsideThePanel() {
        assertEquals(0, toolbarCornerInset(0))
        assertEquals(0, toolbarCornerInset(8))
        assertEquals(26, toolbarCornerInset(96))
    }

    @Test
    fun landscapeReservesRootGestureSpaceWhenTheInputFrameConsumesTheInset() {
        assertEquals(30, remainingBottomBarInset(0, 30, 0, landscape = true))
        assertEquals(16, remainingBottomBarInset(0, 30, 14, landscape = true))
        assertEquals(0, remainingBottomBarInset(30, 30, 40, landscape = true))
    }

    @Test
    fun landscapeUsesTheLargerReportedInsetWithoutAddingThem() {
        assertEquals(32, remainingBottomBarInset(32, 20, 0, landscape = true))
        assertEquals(32, remainingBottomBarInset(20, 32, 0, landscape = true))
    }

    @Test
    fun reservesAnOverlayingNavigationBar() {
        assertEquals(24, remainingBottomBarInset(24, 24, 0))
        assertEquals(60, remainingBottomBarInset(0, 60, 0))
    }

    @Test
    fun subtractsClearanceWhenTheSystemAlreadyReservesSpace() {
        assertEquals(8, remainingBottomBarInset(24, 24, 16))
        assertEquals(0, remainingBottomBarInset(24, 24, 24))
    }

    @Test
    fun respectsInsetsThatTheParentAlreadyReduced() {
        assertEquals(8, remainingBottomBarInset(8, 24, 16))
        assertEquals(0, remainingBottomBarInset(0, 24, 16))
    }
}
