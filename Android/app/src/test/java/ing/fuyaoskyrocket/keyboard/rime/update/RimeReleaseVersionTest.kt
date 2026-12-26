/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RimeReleaseVersionTest {

    @Test
    fun parsesDayAndRevision() {
        assertEquals(RimeReleaseVersion(20261210, 1), RimeReleaseVersion.parse("20261210"))
        assertEquals(RimeReleaseVersion(20261210, 2), RimeReleaseVersion.parse("20261210-v2"))
        assertEquals(RimeReleaseVersion(20261210, 9999), RimeReleaseVersion.parse("20261210-v9999"))
        assertEquals(RimeReleaseVersion(20240229, 1), RimeReleaseVersion.parse("20240229"))
        // an explicit first revision is the same version as the day alone
        assertEquals(RimeReleaseVersion.parse("20261210"), RimeReleaseVersion.parse("20261210-v1"))
    }

    @Test
    fun rejectsMalformedText() {
        val malformed = listOf(
            "", "2026121", "202612100", "20261210-v0", "20261210-v12345", "20261210-v1a", "20261301",
            "20260229", "20261210-", "20261210-v", "20261210-V2", "v20261210", " 20261210", "20261210 ",
            "20261210\n", "2026-12-10", "00000000", "20261210-v01", "２０２６１２１０"
        )
        malformed.forEach { assertNull("'$it' should not parse", RimeReleaseVersion.parse(it)) }
    }

    @Test
    fun ordersByDayThenRevision() {
        assertTrue(RimeReleaseVersion(20261210) < RimeReleaseVersion(20261210, 2))
        assertTrue(RimeReleaseVersion(20261210, 2) < RimeReleaseVersion(20261211))
        assertTrue(V1 < V2_REVISED && V2_REVISED < V3)
        assertEquals(listOf(V1, V2, V2_REVISED, V3), listOf(V3, V2_REVISED, V1, V2).sorted())
        assertEquals(0, V2.compareTo(RimeReleaseVersion(20261210, 1)))
    }

    @Test
    fun canonicalTextOmitsTheFirstRevision() {
        assertEquals("20261210", V2.toString())
        assertEquals("20261210-v2", V2_REVISED.toString())
        assertEquals("20261210", RimeReleaseVersion(20261210, 1).toString())
        assertEquals(V2_REVISED, RimeReleaseVersion.parse(V2_REVISED.toString()))
    }

    @Test
    fun constructorRejectsInvalidValues() {
        assertThrows(IllegalArgumentException::class.java) { RimeReleaseVersion(20261301) }
        assertThrows(IllegalArgumentException::class.java) { RimeReleaseVersion(0) }
        assertThrows(IllegalArgumentException::class.java) { RimeReleaseVersion(20261210, 0) }
        assertThrows(IllegalArgumentException::class.java) { RimeReleaseVersion(20261210, 10000) }
    }

    @Test
    fun todayIsTheCurrentDate() {
        val now = LocalDate.now()
        assertEquals(now.year * 10000 + now.monthValue * 100 + now.dayOfMonth, RimeReleaseVersion.today().day)
        assertEquals(RimeReleaseVersion.of(now), RimeReleaseVersion.today())
    }
}
