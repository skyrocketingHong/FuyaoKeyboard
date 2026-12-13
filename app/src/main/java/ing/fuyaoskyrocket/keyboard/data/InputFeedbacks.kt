/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.data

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
    fun syncSystemPrefs() {
        systemSoundEffects = systemSetting(Settings.System.SOUND_EFFECTS_ENABLED) == 1
        systemHapticFeedback = systemKeyHapticsEnabled(
            systemSetting("keyboard_vibration_enabled"),
            systemSetting(Settings.System.HAPTIC_FEEDBACK_ENABLED)
        )
    }

    private val keyboardPrefs get() = AppPrefs.getInstance().keyboard
    private val vibrator by lazy {
        appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
    }
    private val hasAmplitudeControl by lazy { vibrator?.hasAmplitudeControl() == true }
    private val touch get() = HyperOsHaptics.touch

    internal fun acquireHaptics() = HyperOsHaptics.acquire()
    internal fun releaseHaptics() = HyperOsHaptics.release()

    private val timing = KeyPulseTiming()

    fun hapticFeedback(view: View, longPress: Boolean = false, keyUp: Boolean = false, repeating: Boolean = false) {
        // Do not overwrite the last key-down receipt with a disabled release.
        if (!view.isShown || keyUp && !keyboardPrefs.hapticOnKeyUp.getValue()) return
        val now = SystemClock.uptimeMillis()
        if (timing.overlaps(now, keyUp, repeating)) return
        val request = play(view, longPress, keyUp)
        timing.record(now, request)
        keyboardRequest.value = request
    }

    internal fun preview(view: View, longPress: Boolean): HapticRequest {
        syncSystemPrefs()
        return play(view, longPress, keyUp = false)
    }

    private fun play(view: View, longPress: Boolean, keyUp: Boolean): HapticRequest {
        val prefs = keyboardPrefs
        when (prefs.hapticOnKeyPress.getValue()) {
            InputFeedbackMode.Disabled -> return HapticRequest(HapticRoute.Disabled)
            InputFeedbackMode.FollowingSystem -> if (!systemHapticFeedback) {
                return HapticRequest(HapticRoute.SystemDisabled)
            }
            InputFeedbackMode.Enabled -> Unit
        }
        val pulse = prefs.haptics.pulse(longPress, keyUp)
        return pulse.dispatch(
            engine = prefs.hapticEngine.getValue(),
            richTap = { HyperOsHaptics.richTap.play(it, touch) },
            android = { vibrate(it) },
            platform = {
                val feedback = when {
                    keyUp -> HapticFeedbackConstants.KEYBOARD_RELEASE
                    longPress -> HapticFeedbackConstants.LONG_PRESS
                    else -> HapticFeedbackConstants.KEYBOARD_PRESS
                }
                // Suppress automatic View haptics while allowing this explicit key request.
                try {
                    view.performHapticFeedback(feedback, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
                } catch (_: RuntimeException) {
                    false
                }
            }
        )
    }

    private fun vibrate(pulse: KeyPulse): Boolean {
        return try {
            val motor = vibrator ?: return false
            if (!motor.hasVibrator()) return false
            val amplitude = if (hasAmplitudeControl && pulse.amplitude > 0) pulse.amplitude
                else VibrationEffect.DEFAULT_AMPLITUDE
            val effect = VibrationEffect.createOneShot(pulse.duration.toLong(), amplitude)
            motor.vibrate(effect, touch)
            true
        } catch (_: RuntimeException) {
            false
        }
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
