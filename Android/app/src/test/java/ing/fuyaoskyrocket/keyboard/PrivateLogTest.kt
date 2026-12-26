// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.lm.LogSource
import ing.fuyaoskyrocket.keyboard.lm.ModelEvent
import ing.fuyaoskyrocket.keyboard.utils.*
import org.junit.Assert.*
import org.junit.Test

class PrivateLogTest {
    @Test fun eachSourceHasIndependentRetentionAndClearing() {
        val kinds = listOf(ModelEvent.Rank, ModelEvent.Learning, ModelEvent.Training, ModelEvent.Sync)
        val sources = kinds.map { LogSource.forEvent(it) }
        assertEquals(LogSource.entries, sources)
        for ((source, event) in sources.zip(kinds)) {
            source.buffer.add(true, event, null, null, "EXAMPLE")
        }
        for (source in sources) {
            assertEquals(1, source.buffer.lines.value.size)
            source.buffer.clear()
            assertTrue(source.buffer.lines.value.isEmpty())
        }
    }

    @Test fun dropsUntrustedPlatformMessagesAndExceptions() {
        assertNull(liveEntry("I/Other(123): Event"))
        assertNull(liveEntry("D/FuyaoKeyboard(123): 候选或私人输入"))
        assertEquals("D/FuyaoKeyboard onBindInput", liveEntry("D/FuyaoKeyboard( 123): onBindInput"))
        assertEquals("Failure", safeEvent("content://private/chats", true))
        assertEquals("Event", safeEvent("123456", false))
        val failure = IllegalStateException("候选", IllegalArgumentException("private path"))
        val text = safeTrace(failure)
        assertTrue("IllegalArgumentException" in text)
        for (output in listOf(text, crashEntries(failure.stackTraceToString()).joinToString())) {
            assertTrue("IllegalStateException" in output)
            assertFalse("候选" in output || "private path" in output)
        }
    }
}
