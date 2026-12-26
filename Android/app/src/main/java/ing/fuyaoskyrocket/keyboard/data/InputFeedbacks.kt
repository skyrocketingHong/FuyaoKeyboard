/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.data

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.media.AudioManager
import android.os.VibrationEffect
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import ing.fuyaoskyrocket.keyboard.utils.appContext
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsHaptics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object InputFeedbacks {

    enum class InputFeedbackMode(override val stringRes: Int) : ManagedPreferenceEnum {
        FollowingSystem(R.string.following_system_settings),
        Enabled(R.string.enabled),
        Disabled(R.string.disabled);
    }

    private var systemSoundEffects = false
    private var systemHapticFeedback = true
    private val keyboardRequest = MutableStateFlow<HapticRequest?>(null)
    internal val lastKeyboardRequest = keyboardRequest.asStateFlow()

    // An unavailable setting on an OEM build must not disable all key feedback or crash the IME.
    private fun systemSetting(name: String) = try {
        Settings.System.getInt(appContext.contentResolver, name, -1)
    } catch (_: RuntimeException) {
        -1
    }

    @Suppress("DEPRECATION")
    private val touchSwitch = Settings.System.HAPTIC_FEEDBACK_ENABLED
    private const val keyboardSwitch = "keyboard_vibration_enabled"
    private const val intensitySetting = "haptic_feedback_intensity"
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = syncSystemPrefs()
    }

    fun syncSystemPrefs() {
        systemSoundEffects = systemSetting(Settings.System.SOUND_EFFECTS_ENABLED) == 1
        systemHapticFeedback = systemKeyHapticsEnabled(
            systemSetting(keyboardSwitch), systemSetting(touchSwitch), systemSetting(intensitySetting)
        )
    }

    private val keyboardPrefs get() = AppPrefs.getInstance().keyboard
    private val vibrator by lazy {
        runCatching {
            appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator?.takeIf { it.hasVibrator() }
        }.getOrNull()
    }
    private val hasAmplitudeControl by lazy { runCatching { vibrator?.hasAmplitudeControl() == true }.getOrDefault(false) }
    private val touch get() = HyperOsHaptics.touch
    private val timing = KeyPulseTiming()

    internal data class Capabilities(
        val linear: Boolean, val touchApi: Boolean, val keyboardId: Int?, val intensity: Boolean,
        val richTap: Boolean, val vibrator: Boolean, val amplitude: Boolean
    ) {
        val native get() = touchApi && keyboardId != null
    }

    internal fun capabilities() = with(HyperOsHaptics.system) {
        Capabilities(linear, hasTouchApi, keyboardId, supportsIntensity || hasAmplitudeControl || primitives.isNotEmpty(),
            HyperOsHaptics.richTap.available, vibrator != null, hasAmplitudeControl)
    }

    internal fun acquireHaptics() {
        if (!HyperOsHaptics.acquire()) return
        for (key in listOf(keyboardSwitch, touchSwitch, intensitySetting)) {
            runCatching {
                appContext.contentResolver.registerContentObserver(Settings.System.getUriFor(key), false, observer)
            }
        }
        syncSystemPrefs()
    }

    internal fun releaseHaptics() {
        if (HyperOsHaptics.release()) runCatching { appContext.contentResolver.unregisterContentObserver(observer) }
    }

    internal fun hapticFeedback(view: View, event: KeyFeedbackEvent = KeyFeedbackEvent.Press) {
        // Do not overwrite the last key-down receipt with a disabled release.
        if (!view.isShown || !view.isAttachedToWindow ||
            event == KeyFeedbackEvent.Release && !keyboardPrefs.hapticOnKeyUp.getValue() ||
            event == KeyFeedbackEvent.Repeat && !keyboardPrefs.hapticOnRepeat.getValue()) return
        val now = SystemClock.uptimeMillis()
        if (timing.suppress(now, event)) return
        val request = play(view, event)
        timing.record(now, request)
        keyboardRequest.value = request
    }

    internal fun preview(view: View, longPress: Boolean): HapticRequest {
        syncSystemPrefs()
        return play(view, KeyFeedbackEvent.preview(longPress))
    }

    private fun play(view: View, event: KeyFeedbackEvent): HapticRequest {
        val prefs = keyboardPrefs
        val engine = prefs.hapticEngine.getValue()
        val percent = if (prefs.customIntensity.getValue()) {
            (if (event == KeyFeedbackEvent.Hold) prefs.holdPercent else prefs.pressPercent)
                .getValue().coerceIn(0, 100)
        } else null
        return dispatchHaptic(
            engine, prefs.hapticOnKeyPress.getValue(), systemHapticFeedback, event,
            tuning = { prefs.haptics },
            percent = percent,
            richTapAvailable = { HyperOsHaptics.richTap.available },
            richTap = { HyperOsHaptics.richTap.play(it, touch) },
            native = { strength ->
                val system = HyperOsHaptics.system
                if (system.play(strength)) system.keyboardId else null
            },
            platform = {
                // Only bypass this View's automatic-feedback switch, never the global policy.
                runCatching {
                    view.performHapticFeedback(event.viewFeedback, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
                }.getOrDefault(false)
            },
            predefined = { predefined(event) },
            android = { vibrate(it) },
            scaled = { scaledFeedback(it, event) }
        )
    }

    private val primitives by lazy {
        val ids = intArrayOf(VibrationEffect.Composition.PRIMITIVE_TICK, VibrationEffect.Composition.PRIMITIVE_CLICK)
        runCatching {
            val support = vibrator?.arePrimitivesSupported(*ids)
            ids.filterIndexed { index, _ -> support?.get(index) == true }
        }.getOrDefault(emptyList())
    }

    private fun scaledFeedback(percent: Int, event: KeyFeedbackEvent): HapticRequest? {
        val motor = vibrator ?: return null
        val id = if (event == KeyFeedbackEvent.Hold) primitives.lastOrNull() else primitives.firstOrNull()
        if (id != null) {
            val scale = percent / if (event == KeyFeedbackEvent.Release) 200f else 100f
            val accepted = runCatching {
                motor.vibrate(VibrationEffect.startComposition().addPrimitive(id, scale).compose(), touch)
            }.isSuccess
            if (accepted) return HapticRequest(HapticRoute.Android, percent = percent, effectId = id)
        }
        if (!hasAmplitudeControl) return null
        val pulse = vibrate(scaledTouchPulse(percent, event)) ?: return null
        return HapticRequest(HapticRoute.Android, pulse, percent)
    }

    private val supportedEffects by lazy {
        val ids = intArrayOf(VibrationEffect.EFFECT_TICK, VibrationEffect.EFFECT_CLICK)
        runCatching {
            val support = vibrator?.areEffectsSupported(*ids)
            ids.filterIndexed { index, _ -> support?.get(index) == android.os.Vibrator.VIBRATION_EFFECT_SUPPORT_YES }
        }.getOrDefault(emptyList())
    }

    private fun predefined(event: KeyFeedbackEvent): Int? {
        val motor = vibrator ?: return null
        val id = if (event == KeyFeedbackEvent.Hold) supportedEffects.lastOrNull() else supportedEffects.firstOrNull()
        if (id == null) return null
        return runCatching {
            motor.vibrate(VibrationEffect.createPredefined(id), touch)
            id
        }.getOrNull()
    }

    private fun vibrate(pulse: KeyPulse): KeyPulse? {
        val motor = vibrator ?: return null
        return runCatching {
            val amplitude = if (hasAmplitudeControl) pulse.amplitude else VibrationEffect.DEFAULT_AMPLITUDE
            val effect = VibrationEffect.createOneShot(pulse.duration.toLong(), amplitude)
            motor.vibrate(effect, touch)
            pulse.copy(amplitude = amplitude)
        }.getOrNull()
    }

    enum class SoundEffect {
        Standard, SpaceBar, Delete, Return
    }

    private val audioManager by lazy { appContext.getSystemService(AudioManager::class.java) }

    fun soundEffect(effect: SoundEffect) {
        when (keyboardPrefs.soundOnKeyPress.getValue()) {
            InputFeedbackMode.Enabled -> {}
            InputFeedbackMode.Disabled -> return
            InputFeedbackMode.FollowingSystem -> if (!systemSoundEffects) return
        }
        val fx = when (effect) {
            SoundEffect.Standard -> AudioManager.FX_KEYPRESS_STANDARD
            SoundEffect.SpaceBar -> AudioManager.FX_KEYPRESS_SPACEBAR
            SoundEffect.Delete -> AudioManager.FX_KEYPRESS_DELETE
            SoundEffect.Return -> AudioManager.FX_KEYPRESS_RETURN
        }
        val volume = keyboardPrefs.soundOnKeyPressVolume.getValue()
        if (volume == 0) {
            audioManager?.playSoundEffect(fx, -1f)
        } else {
            audioManager?.playSoundEffect(fx, volume / 100f)
        }
    }

}
