package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.data.KeyPulseTiming
import ing.fuyaoskyrocket.keyboard.data.HapticRequest

import kotlinx.serialization.json.*
import ing.fuyaoskyrocket.keyboard.data.HapticEngine
import ing.fuyaoskyrocket.keyboard.data.HapticRoute
import ing.fuyaoskyrocket.keyboard.data.KeyHaptics
import ing.fuyaoskyrocket.keyboard.data.KeyPulse
import ing.fuyaoskyrocket.keyboard.data.dispatch
import ing.fuyaoskyrocket.keyboard.data.systemKeyHapticsEnabled
import org.junit.Assert.*
import org.junit.Test

class KeyHapticsTest {
    @Test fun releasesAndAutoRepeatDoNotExtendAPulseOrDelayANewKey() {
        val timing = KeyPulseTiming()
        timing.record(100L, HapticRequest(HapticRoute.AndroidFallback, KeyPulse(70, 98, 63)))
        assertTrue(timing.overlaps(130L, release = true, repeating = false))
        assertTrue(timing.overlaps(150L, release = false, repeating = true))
        assertFalse(timing.overlaps(150L, release = false, repeating = false))
        assertFalse(timing.overlaps(170L, release = false, repeating = true))
        timing.record(180L, HapticRequest(HapticRoute.Platform))
        assertFalse(timing.overlaps(181L, release = true, repeating = false))
    }

    @Test fun keyboardSettingOverridesTouchAndMissingSettingsDoNotSuppressKeys() {
        assertTrue(systemKeyHapticsEnabled(-1, -1))
        assertTrue(systemKeyHapticsEnabled(1, 0))
        assertFalse(systemKeyHapticsEnabled(0, 1))
        assertFalse(systemKeyHapticsEnabled(-1, 0))
        assertTrue(systemKeyHapticsEnabled(-1, 1))
    }

    @Test fun sendsOneRequestToTheSelectedBackendAndFallsBackOnlyOnRejection() {
        val pulse = KeyHaptics.Light.pulse(false, false)
        val calls = mutableListOf<String>()
        fun send(engine: HapticEngine, acceptRichTap: Boolean) = pulse.dispatch(
            engine,
            richTap = { assertEquals(pulse, it); calls.add("richTap"); acceptRichTap },
            android = { assertEquals(pulse, it); calls.add("android"); true },
            platform = { error("Duplicated haptic feedback") }
        )
        assertEquals(HapticRoute.RichTap, send(HapticEngine.HyperOS, true).route)
        assertEquals(listOf("richTap"), calls)
        calls.clear()
        assertEquals(HapticRoute.AndroidFallback, send(HapticEngine.HyperOS, false).route)
        assertEquals(listOf("richTap", "android"), calls)
        calls.clear()
        assertEquals(HapticRoute.Android, send(HapticEngine.Android, true).route)
        assertEquals(listOf("android"), calls)
    }

    @Test fun systemPresetUsesTheViewAndRejectedEffectsReportTheFallback() {
        val system = KeyHaptics.Default.pulse(false, false).dispatch(
            HapticEngine.HyperOS, { error("No HE pulse") }, { error("No one-shot") }, { true }
        )
        assertEquals(HapticRoute.Platform, system.route)
        assertNull(system.pulse)
        val rejected = KeyPulse(7, 125, 60).dispatch(HapticEngine.Android, { false }, { false }, { false })
        assertEquals(HapticRoute.Unavailable, rejected.route)
        val minimum = KeyPulse(1, 0, 40).dispatch(HapticEngine.HyperOS, { true }, { false }, { false })
        assertEquals(KeyPulse(4, 128, 40), minimum.pulse)
    }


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
