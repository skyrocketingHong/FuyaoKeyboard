// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.utils.Logcat
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class LogcatTest {
    @Test fun clearingOnlyLimitsTheLiveProcessAndKeepsCrashSnapshotsSeparate() {
        val cutoff = Instant.ofEpochSecond(1800000000, 12345)
        val live = Logcat.command(123, snapshot = false, since = cutoff)
        assertEquals(listOf("logcat", "--pid=123", "-v", "brief", "-T", "1800000000.000012345"), live)
        val crash = Logcat.command(456, snapshot = true, since = cutoff)
        assertEquals(listOf("logcat", "--pid=456", "-v", "brief", "-d"), crash)
        assertEquals(listOf("logcat", "--pid=123", "-v", "brief"),
            Logcat.command(123, snapshot = false, since = null))
        assertThrows(IllegalArgumentException::class.java) { Logcat.command(0, snapshot = true) }
    }
}
