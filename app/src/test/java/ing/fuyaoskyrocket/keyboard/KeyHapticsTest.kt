package ing.fuyaoskyrocket.keyboard

import kotlinx.serialization.json.*
import ing.fuyaoskyrocket.keyboard.data.KeyHaptics
import org.junit.Assert.*
import org.junit.Test

class KeyHapticsTest {
    @Test fun releaseUsesALighterTapEvenAfterAHold() {
        val feel = KeyHaptics.Light
        val release = feel.pulse(true, true)
        assertTrue(release.duration < feel.pressMs)
        assertTrue(release.amplitude < feel.pressAmplitude)
        assertEquals(feel.holdMs, feel.pulse(true, false).duration)
        assertEquals(0, KeyHaptics.Default.pulse(false, true).duration)
    }

    @Test fun richTapHasOneBoundedEventAndFourOrderedPoints() {
        for (ms in listOf(-1, 1, 4, 9, 100, 5000)) {
            val pulse = KeyHaptics(ms, 500, 0, 0, -1).pulse(false, false)
            val he = Json.parseToJsonElement(pulse.richTapPattern()).jsonObject
            assertEquals(1, he.getValue("Metadata").jsonObject.getValue("Version").jsonPrimitive.int)
            val event = he.getValue("Pattern").jsonArray.single().jsonObject.getValue("Event").jsonObject
            val params = event.getValue("Parameters").jsonObject
            assertEquals(100, params.getValue("Intensity").jsonPrimitive.int)
            assertEquals(0, params.getValue("Frequency").jsonPrimitive.int)
            val times = params.getValue("Curve").jsonArray.map { it.jsonObject.getValue("Time").jsonPrimitive.int }
            assertEquals(4, times.size)
            assertTrue(times.zipWithNext().all { (a, b) -> b > a })
            assertEquals(0, times.first())
            assertEquals(ms.coerceIn(4, 100), times.last())
            assertEquals(times.last(), event.getValue("Duration").jsonPrimitive.int)
        }
    }
}
