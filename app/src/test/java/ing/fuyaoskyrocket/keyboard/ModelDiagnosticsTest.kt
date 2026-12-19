// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.lm.TextBackend.*
import org.junit.Assert.*
import org.junit.Test

class ModelDiagnosticsTest {
    @Test fun strictDeviceChecksNeverMeasureTheFallback() {
        assertEquals(listOf(Htp, Nnapi, Vulkan, Cpu), ModelDevice.Npu.backends(int8 = true))
        assertEquals(listOf(Htp, Nnapi), ModelDevice.Npu.backends(int8 = true, strict = true))
        assertEquals(listOf(Vulkan), ModelDevice.Gpu.backends(int8 = true, strict = true))
        assertTrue(ModelDevice.Npu.backends(int8 = false, strict = true).isEmpty())
        assertEquals(listOf(Cpu), ModelDevice.Cpu.backends(int8 = false, strict = true))
        assertEquals(listOf(0, 1, 2, 3), TextBackend.entries.map { it.id })
    }

    @Test fun boundedLogExcludesFreeTextHonorsRecordingAndClears() {
        val log = ModelLogBuffer()
        log.add(false, ModelEvent.Ready, Htp, null, "HTP")
        assertTrue(log.lines.value.isEmpty())
        repeat(215) { log.add(true, ModelEvent.Open, Vulkan, null, "EVENT_$it") }
        log.add(true, ModelEvent.Failed, Htp, null, "sample text /private/test")
        log.add(true, ModelEvent.Failed, Htp, null, "HTP_EXECUTE_6001", 1250000)
        val snapshot = log.lines.value
        assertEquals(200, snapshot.size)
        assertTrue(snapshot.first().endsWith("EVENT_17"))
        assertTrue(snapshot[198].endsWith("UNAVAILABLE"))
        assertTrue(snapshot.last().endsWith("HTP_EXECUTE_6001 1.25 ms"))
        log.clear()
        assertTrue(log.lines.value.isEmpty())
    }
}
