// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.candidates.candidateWidth
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.CandidateGridSpans
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.canDockStrokes
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.canCloseGridFromBody
import ing.fuyaoskyrocket.keyboard.input.rowEdgeBandPx
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.window.shouldPrefetchCandidates

import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateIndexStyle
import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateStyle

import ing.fuyaoskyrocket.keyboard.input.bar.ui.*
import ing.fuyaoskyrocket.keyboard.input.candidates.candidateNumber
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.*
import org.junit.Assert.*
import org.junit.Test

class CandidateControlsTest {
    @Test fun reverseFillReusesSpansUntilWidthOrCandidatesChange() {
        var measurements = 0
        val widths = intArrayOf(2, 3, 1, 6, 4, 1)
        val grid = CandidateGridSpans(5) { position, _ ->
            measurements++
            widths[position % widths.size]
        }
        val forward = List(3000) { grid.slot(it, 360) }
        assertEquals(listOf(0, 0, 1, 2, 3, 3), forward.take(6).map { it.row })
        assertEquals(listOf(0, 2, 0, 0, 0, 4), forward.take(6).map { it.column })
        assertEquals(5, forward[3].span)
        for (position in forward.indices.reversed()) assertSame(forward[position], grid.slot(position, 360))
        assertEquals(3000, measurements)
        grid.slot(3001, 360)
        assertEquals(3002, measurements)
        grid.slot(1, 720)
        assertEquals(3004, measurements)
        widths[0] = 5
        grid.clear()
        assertEquals(1, grid.slot(1, 720).row)
        assertEquals(3006, measurements)
    }

    @Test fun dockReservesBothSideButtonsAndFallsBackIfSevenActionsCannotFit() {
        assertTrue(canDockStrokes(400 - 2 * (56 + 12), 48, 32))
        assertTrue(canDockStrokes(360 - 2 * (56 + 12), 44, 32))
        assertFalse(canDockStrokes(223, 48, 32))
        assertFalse(canDockStrokes(264, 0, 32))
    }

    @Test fun expandedBlurFitsMeasuredRowsAndTheSpaceBetweenControls() {
        assertEquals(21f, rowEdgeBandPx(42, 180, 1f), 0f)
        assertEquals(75f, rowEdgeBandPx(150, 540, 3f), 0f)
        assertEquals(48f, rowEdgeBandPx(90, 540, 3f), 0f)
        assertEquals(84f, rowEdgeBandPx(192, 540, 3f), 0f)
        assertEquals(24f, rowEdgeBandPx(126, 96, 3f), 0f)
        assertEquals(0f, rowEdgeBandPx(126, -1, 3f), 0f)
    }

    @Test fun prefetchUsesTheVisibleBodyAndHandlesFlingAndSparseFilters() {
        assertFalse(shouldPrefetchCandidates(219, 258, 300))
        assertTrue(shouldPrefetchCandidates(220, 259, 300))
        assertTrue(shouldPrefetchCandidates(260, 299, 300))
        assertTrue(shouldPrefetchCandidates(0, 3, 8))
        assertFalse(shouldPrefetchCandidates(0, 2, 3))
        assertFalse(shouldPrefetchCandidates(Int.MAX_VALUE, -1, 0))
        assertFalse(shouldPrefetchCandidates(-1, 0, 1))
    }

    @Test fun longWordsAndNumberedLabelsKeepTheSameInset() {
        for (ink in listOf(18f, 36f, 72f, 216f)) for (number in listOf(0f, 12f, 34f)) {
            val width = candidateWidth(ink, number, 10, 2)
            assertEquals(10f, (width - ink - number) / 2 - 2, 0f)
        }
    }

    @Test fun numberFormatsFollowAbsoluteIndicesAndLeaveEmptyHoldersBlank() {
        assertEquals(listOf("301", "301.", "(301)"), CandidateIndexStyle.entries.map { it.format(300) })
        assertTrue(CandidateIndexStyle.entries.all { it.format(-1).isEmpty() })
    }

    @Test fun gridUsesTheEditedOrientationWithoutShrinkingTouchTargets() {
        val style = CandidateStyle(18, 10, 10, 42, 11, CandidateIndexStyle.Plain, 3, -2, .58f, 5, 9)
        assertEquals(5, style.columns(false, 360, 44))
        assertEquals(9, style.columns(true, 800, 44))
        assertEquals(3, style.columns(true, 160, 44))
    }

    @Test fun indicesAreAbsoluteAndNeverShowAPlaceholder() {
        assertEquals("", candidateNumber(-1))
        assertEquals("1", candidateNumber(0))
        assertEquals("301", candidateNumber(300))
        assertEquals("2147483648", candidateNumber(Int.MAX_VALUE))
    }

    @Test fun stripKeepsTouchWidthAndStyle() {
        for (style in HorizontalCandidateMode.entries) {
            assertEquals(44, stripMinimum(180, 9, 44, 56, style))
        }
        assertEquals(listOf(44, 56, 90), HorizontalCandidateMode.entries.map { stripMinimum(360, 4, 44, 56, it) })
    }

    @Test fun tallQuickSettingsRowsLeaveTheShortViewportScrollable() {
        for (y in 40..119) assertFalse(canCloseGridFromBody(y.toFloat(), 40, 120, 125, scrollable = true))
        assertTrue(canCloseGridFromBody(45f, 40, 220, 110, scrollable = true))
        assertFalse(canCloseGridFromBody(115f, 40, 220, 110, scrollable = true))
        assertTrue(canCloseGridFromBody(115f, 40, 120, 125, scrollable = false))
        assertFalse(canCloseGridFromBody(120f, 40, 120, 125, scrollable = false))
    }

    @Test fun onlyTheToolbarCanPullSettingsAndBothHideButtonPositionsStayReserved() {
        for (state in IdleUi.State.entries) for (hide in listOf(0, 316)) {
            assertEquals(state == IdleUi.State.Toolbar, canPullSettings(state, 168f, hide, hide + 44))
            assertFalse(canPullSettings(state, hide.toFloat(), hide, hide + 44))
            assertFalse(canPullSettings(state, hide + 43.9f, hide, hide + 44))
        }
        assertTrue(canPullSettings(IdleUi.State.Toolbar, 44f, 0, 44))
        assertTrue(canPullSettings(IdleUi.State.Toolbar, 315.9f, 316, 360))
    }

    @Test fun claimOnlyVerticalMotionInTheRightDirection() {
        assertFalse(claimPanelDrag(2f, 8f, 8, false))
        assertFalse(claimPanelDrag(16f, 20f, 8, false))
        assertTrue(claimPanelDrag(16f, 21f, 8, false))
        assertFalse(claimPanelDrag(16f, 21f, 8, true))
        assertTrue(claimPanelDrag(1f, -10f, 8, true))
    }

    @Test fun dragResumesFromCurrentClipAndRespectsVelocity() {
        assertEquals(.5f, revealProgress(.25f, 50f, 200), 0f)
        assertEquals(0f, revealProgress(.1f, -500f, 200), 0f)
        assertEquals(1f, revealProgress(.9f, 40f, 200), 0f)
        assertFalse(finishExpanded(.27f, 0f, 50, false))
        assertTrue(finishExpanded(.28f, 0f, 50, false))
        assertTrue(finishExpanded(.1f, 60f, 50, false))
        assertFalse(finishExpanded(.9f, -60f, 50, true))
        assertFalse(finishExpanded(.72f, 0f, 50, true))
        assertTrue(finishExpanded(.8f, 0f, 50, true))
    }
}
