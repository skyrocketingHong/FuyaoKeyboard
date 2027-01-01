package ing.fuyaoskyrocket.keyboard

import android.os.VibrationAttributes
import android.view.HapticFeedbackConstants
import ing.fuyaoskyrocket.keyboard.data.*
import ing.fuyaoskyrocket.keyboard.data.InputFeedbacks.InputFeedbackMode
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsSystemHaptics
import ing.fuyaoskyrocket.keyboard.hyperos.RichTapHaptics
import kotlinx.serialization.json.*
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
        event: KeyFeedbackEvent = KeyFeedbackEvent.Press,
        scalable: Boolean = false
    ): HapticRequest {
        calls.clear()
        fun attempt(name: String): Boolean {
            calls.add(name)
            return name == accept
        }
        return dispatchHaptic(engine, mode, systemEnabled, event, { tuning }, percent, { richTapAvailable },
            richTap = { attempt("richTap") },
            native = { if (attempt("native:$it")) 268435478 else null },
            platform = { attempt("view") },
            predefined = { if (attempt("predefined")) 2 else null },
            android = { pulse -> pulse.takeIf { attempt("android") } },
            scaled = { level -> if (scalable && attempt("scale:$level"))
                HapticRequest(HapticRoute.Android, scaledTouchPulse(level, event), level) else null })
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

    @Test fun automaticRequestsOnlyTheNativeKeyboardPresetWhenAccepted() {
        val result = send(HapticEngine.Automatic, "native:null")
        assertEquals(HapticRequest(HapticRoute.HyperOs, effectId = 268435478), result)
        assertEquals(listOf("native:null"), calls)
    }

    @Test fun adjustableTouchUsesOneScaledRequestWithoutLayeringThePreset() {
        for (engine in listOf(HapticEngine.Automatic, HapticEngine.HyperOsSystem)) {
            val levels = listOf(1, 25, 50, 75, 100).map { level ->
                val request = send(engine, "scale:$level", percent = level, scalable = true)
                assertEquals(listOf("scale:$level"), calls)
                checkNotNull(request.pulse).amplitude
            }
            assertEquals(listOf(3, 64, 128, 191, 255), levels)
            assertEquals(HapticRoute.Muted, send(engine, "none", percent = 0, scalable = true).route)
            assertTrue(calls.isEmpty())
            assertEquals(HapticRoute.HyperOs, send(engine, "native:50", percent = 50, scalable = true).route)
            assertEquals(listOf("scale:50", "native:50"), calls)
        }
    }

    @Test fun customIntensityKeepsThePresetAndFallsBackToSystemStrengthFirst() {
        val engine = HapticEngine.HyperOsSystem
        val custom = send(engine, "native:50", percent = 50)
        assertEquals(50, custom.percent)
        assertNull(custom.pulse)
        assertEquals(listOf("native:50"), calls)
        val fallback = send(engine, "native:null", percent = 50)
        assertEquals(HapticRoute.HyperOs, fallback.route)
        assertNull(fallback.percent)
        assertEquals(HapticFallback.Intensity, fallback.fallback)
        assertEquals(listOf("native:50", "native:null"), calls)
    }

    @Test fun missingOrDeclinedNativeApiContinuesToAndroidOnlyOnce() {
        for (engine in listOf(HapticEngine.Automatic, HapticEngine.HyperOsSystem)) {
            val result = send(engine, "view")
            assertEquals(HapticRoute.Platform, result.route)
            assertEquals(HapticFallback.HyperOs, result.fallback)
            assertEquals(listOf("native:null", "view"), calls)
        }
    }

    class LegacyPlayer {
        fun start() = Unit
        fun start(times: Int) = times
    }

    class TouchPlayer {
        fun start(attributes: VibrationAttributes) = attributes.usage == VibrationAttributes.USAGE_TOUCH
    }

    @Test fun richTapRequiresAnExplicitTouchOverloadAndFallsBackToNative() {
        val method = RichTapHaptics.touchStart(LegacyPlayer::class.java)
        assertNull(method)
        assertNotNull(RichTapHaptics.touchStart(TouchPlayer::class.java))
        val result = send(HapticEngine.RichTap, "native:null", percent = 0, richTapAvailable = method != null)
        assertEquals(HapticRoute.HyperOs, result.route)
        assertEquals(HapticFallback.RichTap, result.fallback)
        assertEquals(listOf("native:null"), calls)
    }

    @Test fun disablingKeyFeedbackStopsEveryBackend() {
        for (engine in HapticEngine.entries) {
            val result = send(engine, "none", mode = InputFeedbackMode.Disabled)
            assertEquals(HapticRoute.Disabled, result.route)
            assertTrue(calls.isEmpty())
        }
    }

    @Test fun systemOptOutCannotFallThroughToAOneShot() {
        for (mode in listOf(InputFeedbackMode.FollowingSystem, InputFeedbackMode.Enabled)) {
            for (engine in HapticEngine.entries) {
                val result = send(engine, "none", mode = mode, systemEnabled = systemKeyHapticsEnabled(0, 1))
                assertEquals(HapticRoute.SystemDisabled, result.route)
                assertTrue(calls.isEmpty())
            }
        }
    }

    @Test fun zeroStrengthIsSilenceEvenWhenTheRequestedBackendIsMissing() {
        for (engine in HapticEngine.entries - HapticEngine.AndroidSystem) {
            for (event in KeyFeedbackEvent.entries) {
                val result = send(engine, "none", percent = 0, richTapAvailable = false,
                    tuning = KeyHaptics.Light.copy(pressAmplitude = 0, holdAmplitude = 0), event = event)
                assertEquals(HapticRoute.Muted, result.route)
                assertTrue(calls.isEmpty())
            }
        }
    }

    @Test fun automaticUsesPublicEffectsBeforeTheLastResortPulse() {
        val preset = send(HapticEngine.Automatic, "predefined")
        assertEquals(HapticRoute.Predefined, preset.route)
        assertEquals(2, preset.effectId)
        assertNull(preset.pulse)
        assertEquals(listOf("native:null", "view", "predefined"), calls)
        val last = send(HapticEngine.Automatic, "android", tuning = KeyHaptics.Crisp, event = KeyFeedbackEvent.Hold)
        assertEquals(KeyHaptics.Light.pulse(true, false), last.pulse)
        assertEquals(listOf("native:null", "view", "predefined", "android"), calls)
    }

    @Test fun androidModesDoNotInheritNativeStrengthOrInvokeVendorCode() {
        assertEquals(HapticRoute.Platform, send(HapticEngine.AndroidSystem, "view", percent = 0).route)
        assertEquals(listOf("view"), calls)
        val pulse = send(HapticEngine.AndroidCustom, "android", percent = 0, tuning = KeyHaptics.Crisp)
        assertEquals(KeyHaptics.Crisp.pulse(false, false), pulse.pulse)
        assertEquals(listOf("android"), calls)
        assertEquals(HapticRoute.Unavailable, send(HapticEngine.AndroidCustom, "none").route)
        assertEquals(listOf("android", "view", "predefined"), calls)
    }

    @Test fun pressAndHoldRemainResponsiveDuringARepeatBurst() {
        val timing = KeyPulseTiming()
        for (time in 100L..140L) {
            assertFalse(timing.suppress(time, KeyFeedbackEvent.Press))
            timing.record(time, HapticRequest(HapticRoute.HyperOs))
            assertFalse(timing.suppress(time, KeyFeedbackEvent.Hold))
            assertTrue(timing.suppress(time, KeyFeedbackEvent.Repeat))
        }
        assertTrue(timing.suppress(239L, KeyFeedbackEvent.Repeat))
        timing.record(239L, HapticRequest(HapticRoute.Unavailable))
        assertFalse(timing.suppress(240L, KeyFeedbackEvent.Repeat))
    }

    @Test fun engineNamesAndLegacyPulseValuesSurviveMigration() {
        assertEquals(HapticEngine.Automatic, HapticEngine.fromStored(null))
        assertEquals(HapticEngine.Automatic, HapticEngine.fromStored("unknown"))
        assertEquals(HapticEngine.AndroidCustom, HapticEngine.fromStored("Android"))
        assertEquals(HapticEngine.RichTap, HapticEngine.fromStored("HyperOS"))
        HapticEngine.entries.forEach { assertEquals(it, HapticEngine.fromStored(it.name)) }
        val custom = KeyHaptics(15, 212, 31, 101, 83)
        assertEquals(custom, custom.bounded())
        assertEquals(RichTapPreset.Custom, RichTapPreset.matching(custom))
        assertEquals(RichTapPreset.Soft, RichTapPreset.matching(KeyHaptics.Soft))
        assertEquals(KeyHaptics(100, 0, 0, 255, 100), KeyHaptics(130, -5, -10, 256, 120).bounded())
    }

    object FrameworkConstants {
        const val MIUI_KEYBOARD = 268435479
        const val FLAG_MIUI_HAPTIC_KEYBOARD_ID = 22
        const val FLAG_MIUI_HAPTIC_KEYBOARD = 268435478
    }

    object ChangedFrameworkConstants {
        const val FLAG_MIUI_HAPTIC_KEYBOARD = 268435490
    }

    @Test fun readsTheRuntimeFrameworkFieldInsteadOfMiuixOrAnOrdinal() {
        assertEquals(268435478, HyperOsSystemHaptics.keyboardFlag(FrameworkConstants::class.java))
        assertEquals(268435490, HyperOsSystemHaptics.keyboardFlag(ChangedFrameworkConstants::class.java))
    }

    @Test fun previewsAndPhysicalKeysUseTheSameEventAndRouting() {
        for ((hold, event) in listOf(false to KeyFeedbackEvent.Press, true to KeyFeedbackEvent.Hold)) {
            val preview = KeyFeedbackEvent.preview(hold)
            assertEquals(event, preview)
            for (engine in HapticEngine.entries) {
                val key = send(engine, "android", event = event)
                val attempts = calls.toList()
                assertEquals(key, send(engine, "android", event = preview))
                assertEquals(attempts, calls)
            }
        }
        assertEquals(HapticFeedbackConstants.KEYBOARD_PRESS, KeyFeedbackEvent.Press.viewFeedback)
        assertEquals(HapticFeedbackConstants.LONG_PRESS, KeyFeedbackEvent.Hold.viewFeedback)
        assertEquals(HapticFeedbackConstants.KEYBOARD_RELEASE, KeyFeedbackEvent.Release.viewFeedback)
    }
}
