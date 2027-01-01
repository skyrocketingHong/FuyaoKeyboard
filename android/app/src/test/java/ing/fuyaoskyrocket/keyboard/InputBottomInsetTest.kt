/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.bottomBackdropHeight
import ing.fuyaoskyrocket.keyboard.input.keyboard.defaultKeyboardHeightPercent
import ing.fuyaoskyrocket.keyboard.input.keyboard.keyboardHeightPx
import ing.fuyaoskyrocket.keyboard.input.panelBackdropHeight
import ing.fuyaoskyrocket.keyboard.input.remainingBottomBarInset
import ing.fuyaoskyrocket.keyboard.input.remainingSideInset
import ing.fuyaoskyrocket.keyboard.input.toolbarCornerInset
import ing.fuyaoskyrocket.keyboard.input.wm.PanelBottom
import org.junit.Assert.assertEquals
import org.junit.Test

class InputBottomInsetTest {
    @Test
    fun allSkinsUseTheVisibleHeightPercentAndRespectSavedSizes() {
        assertEquals(24, defaultKeyboardHeightPercent(landscape = false))
        assertEquals(41, defaultKeyboardHeightPercent(landscape = true))
        assertEquals(216, keyboardHeightPx(900, defaultKeyboardHeightPercent(false)))
        assertEquals(159, keyboardHeightPx(390, defaultKeyboardHeightPercent(true)))
        assertEquals(270, keyboardHeightPx(900, 30))
        assertEquals(191, keyboardHeightPx(390, 49))
        assertEquals(90, keyboardHeightPx(900, 0))
        assertEquals(810, keyboardHeightPx(900, 100))
    }

    @Test
    fun disablingAutomaticAvoidanceDoesNotRemoveTheVendorBackdropOrApplyAnOffset() {
        for (landscape in listOf(false, true)) {
            assertEquals(0, remainingBottomBarInset(60, 60, 0, landscape, avoidBottomBar = false))
            assertEquals(0, remainingBottomBarInset(60, 60, 180, landscape, avoidBottomBar = false, offsetPx = 30))
            assertEquals(180, bottomBackdropHeight(60, 180, vendorLimit = 700))
        }
    }

    @Test
    fun offsetOnlyAdjustsTheUncoveredSpaceAndCannotMoveKeysOutsideTheWindow() {
        for (landscape in listOf(false, true)) {
            assertEquals(44, remainingBottomBarInset(60, 60, 12, landscape, offsetPx = -4))
            assertEquals(52, remainingBottomBarInset(60, 60, 12, landscape, offsetPx = 4))
            assertEquals(0, remainingBottomBarInset(60, 60, 12, landscape, offsetPx = -60))
            assertEquals(4, remainingBottomBarInset(60, 60, 180, landscape, offsetPx = 4))
            assertEquals(0, remainingBottomBarInset(60, 60, 180, landscape, offsetPx = -4))
        }
    }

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
    fun changingFromLocalDockToVendorDockPreservesTheLastTouchableRow() {
        val body = 540
        val title = 96
        val undo = 128
        for (local in listOf(0, 36, 150)) for (vendor in listOf(0, 20, 144)) {
            val bounds = PanelBottom(local, vendor)
            val host = title + body + local
            val viewport = host - bounds.bottomMargin
            assertEquals(host + vendor, viewport)
            assertEquals(title + body, bounds.touchEnd(host))
            assertEquals(bounds.touchEnd(host), viewport - bounds.contentInset)
            assertEquals(title + body - undo, viewport - (bounds.contentInset + undo))
            assertEquals(body, viewport - title - bounds.contentInset)
        }
        assertEquals(0, PanelBottom(60, 120).touchEnd(50))
    }

    @Test
    fun continuousPanelCannotExtendOutsideTheImeWindow() {
        assertEquals(880, panelBackdropHeight(120, 700, 180, 1000))
        assertEquals(740, panelBackdropHeight(120, 700, 180, 860))
        assertEquals(700, panelBackdropHeight(120, 700, 0, 1000))
        assertEquals(700, panelBackdropHeight(120, 700, 180, 820))
        assertEquals(0, panelBackdropHeight(120, 700, 180, 100))
    }

    @Test
    fun largeTopCornersKeepToolbarContentInsideThePanel() {
        assertEquals(0, toolbarCornerInset(0))
        assertEquals(0, toolbarCornerInset(8))
        assertEquals(26, toolbarCornerInset(96))
    }

    @Test
    fun landscapeCutoutsAndSideButtonsLeaveTheNumberPadCentered() {
        assertEquals(48, remainingSideInset(48, 24, 0, 0))
        assertEquals(48, remainingSideInset(24, 48, 0, 0))
        assertEquals(28, remainingSideInset(48, 24, 20, 0))
        assertEquals(24, remainingSideInset(48, 24, 48, 0))
        assertEquals(0, remainingSideInset(48, 24, 60, 24))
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
