/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.input.remainingBottomBarInset
import org.junit.Assert.assertEquals
import org.junit.Test

class InputBottomInsetTest {
    @Test
    fun reservesAnOverlayingNavigationBar() {
        assertEquals(24, remainingBottomBarInset(24, 24, 0))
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
