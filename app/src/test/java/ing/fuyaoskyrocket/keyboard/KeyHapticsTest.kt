package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.data.KeyPulseTiming
import ing.fuyaoskyrocket.keyboard.data.HapticRequest

import kotlinx.serialization.json.*
import ing.fuyaoskyrocket.keyboard.data.HapticEngine
import ing.fuyaoskyrocket.keyboard.data.HapticRoute
import ing.fuyaoskyrocket.keyboard.data.KeyHaptics
import ing.fuyaoskyrocket.keyboard.data.KeyPulse
import ing.fuyaoskyrocket.keyboard.data.KeyFeedbackEvent
import ing.fuyaoskyrocket.keyboard.data.InputFeedbacks.InputFeedbackMode
import ing.fuyaoskyrocket.keyboard.data.dispatchHaptic
import ing.fuyaoskyrocket.keyboard.data.systemKeyHapticsEnabled
import org.junit.Assert.*
import org.junit.Test

class KeyHapticsTest {
    @Test fun releasesAndAutoRepeatDoNotExtendAPulseOrDelayANewKey() {
        val timing = KeyPulseTiming()
        timing.record(100L, HapticRequest(HapticRoute.Android, KeyPulse(70, 98, 63)))
        assertTrue(timing.suppress(130L, KeyFeedbackEvent.Release))
        assertTrue(timing.suppress(150L, KeyFeedbackEvent.Repeat))
        assertFalse(timing.suppress(150L, KeyFeedbackEvent.Press))
        assertFalse(timing.suppress(170L, KeyFeedbackEvent.Release))
        assertFalse(timing.suppress(200L, KeyFeedbackEvent.Repeat))
        timing.record(210L, HapticRequest(HapticRoute.Platform))
        assertFalse(timing.suppress(211L, KeyFeedbackEvent.Press))
        assertTrue(timing.suppress(211L, KeyFeedbackEvent.Release))
    }

    @Test fun systemOptOutStopsAllFallbacksAndMissingSettingsDoNotSuppressKeys() {
        assertTrue(systemKeyHapticsEnabled(-1, -1))
        assertFalse(systemKeyHapticsEnabled(1, 0))
        assertFalse(systemKeyHapticsEnabled(0, 1))
        assertFalse(systemKeyHapticsEnabled(1, 1, 0))
        assertFalse(systemKeyHapticsEnabled(-1, 0))
        assertTrue(systemKeyHapticsEnabled(-1, 1))
    }

    private val calls = mutableListOf<String>()

    private fun send(
        engine: HapticEngine,
        accept: String,
        percent: Int? = null,
        richTapAvailable: Boolean = true,
        tuning: KeyHaptics = KeyHaptics.Light,
        mode: InputFeedbackMode = InputFeedbackMode.FollowingSystem,
        systemEnabled: Boolean = true,
        event: KeyFeedbackEvent = KeyFeedbackEvent.Press
    ): HapticRequest {
        calls.clear()
        fun attempt(name: String): Boolean {
            calls.add(name)
            return name == accept
        }
        return dispatchHaptic(engine, mode, systemEnabled, event, tuning, percent, richTapAvailable,
            richTap = { attempt("richTap") },
            native = { if (attempt("native:$it")) 268435478 else null },
            platform = { attempt("view") },
            predefined = { if (attempt("predefined")) 2 else null },
            android = { pulse -> pulse.takeIf { attempt("android") } })
    }

    @Test fun sendsOneRequestToTheSelectedBackendAndFallsBackOnlyOnRejection() {
        assertEquals(HapticRoute.RichTap, send(HapticEngine.RichTap, "richTap").route)
        assertEquals(listOf("richTap"), calls)
        assertEquals(HapticRoute.Platform, send(HapticEngine.RichTap, "view").route)
        assertEquals(listOf("richTap", "native:null", "view"), calls)
        assertEquals(HapticRoute.Android, send(HapticEngine.AndroidCustom, "android").route)
        assertEquals(listOf("android"), calls)
    }

    @Test fun systemPresetUsesTheViewAndRejectedEffectsReportTheFallback() {
        val system = send(HapticEngine.AndroidCustom, "view", tuning = KeyHaptics.Default)
        assertEquals(HapticRoute.Platform, system.route)
        assertNull(system.pulse)
        val rejected = send(HapticEngine.RichTap, "none")
        assertEquals(HapticRoute.Unavailable, rejected.route)
        val minimum = send(HapticEngine.RichTap, "richTap", tuning = KeyHaptics.Light.copy(pressMs = 1))
        assertEquals(KeyPulse(4, 98, 63), minimum.pulse)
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
