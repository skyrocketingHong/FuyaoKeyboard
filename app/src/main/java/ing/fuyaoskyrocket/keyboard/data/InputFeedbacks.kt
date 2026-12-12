/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.data

import android.media.AudioManager
import android.os.VibrationAttributes
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsHaptics
import android.os.VibrationEffect
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import ing.fuyaoskyrocket.keyboard.utils.appContext
import ing.fuyaoskyrocket.keyboard.utils.audioManager
import ing.fuyaoskyrocket.keyboard.utils.getSystemSettings
import ing.fuyaoskyrocket.keyboard.utils.vibrator

object InputFeedbacks {

    enum class InputFeedbackMode(override val stringRes: Int) : ManagedPreferenceEnum {
        FollowingSystem(R.string.following_system_settings),
        Enabled(R.string.enabled),
        Disabled(R.string.disabled);
    }

    private var systemSoundEffects = false
    private var systemHapticFeedback = false

    fun syncSystemPrefs() {
        systemSoundEffects = getSystemSettings<Int>(Settings.System.SOUND_EFFECTS_ENABLED) == 1
        // RichTap is outside Android's USAGE_TOUCH routing, so gate both paths equally.
        @Suppress("DEPRECATION")
        systemHapticFeedback = getSystemSettings<Int>(Settings.System.HAPTIC_FEEDBACK_ENABLED) == 1
    }

    private val keyboardPrefs = AppPrefs.getInstance().keyboard

    private val soundOnKeyPress by keyboardPrefs.soundOnKeyPress
    private val soundOnKeyPressVolume by keyboardPrefs.soundOnKeyPressVolume
    private val hapticOnKeyPress by keyboardPrefs.hapticOnKeyPress
    private val hapticOnKeyUp by keyboardPrefs.hapticOnKeyUp
    private val engine by keyboardPrefs.hapticEngine
    private val vibrator = appContext.vibrator
    private val hasAmplitudeControl by lazy { vibrator.hasAmplitudeControl() }
    private val touch = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)

    fun hapticFeedback(view: View, longPress: Boolean = false, keyUp: Boolean = false) {
        if (hapticOnKeyPress == InputFeedbackMode.Disabled || (keyUp && !hapticOnKeyUp)) return
        if (hapticOnKeyPress == InputFeedbackMode.FollowingSystem && !systemHapticFeedback) return
        val pulse = keyboardPrefs.haptics.pulse(longPress, keyUp)
        if (pulse.duration != 0) {
            if (engine == HapticEngine.HyperOS && HyperOsHaptics.play(
                    if (pulse.amplitude == 0) pulse.copy(amplitude = 128) else pulse
                )) return
            val amplitude = if (hasAmplitudeControl && pulse.amplitude > 0) pulse.amplitude
                else VibrationEffect.DEFAULT_AMPLITUDE
            val effect = VibrationEffect.createOneShot(pulse.duration.toLong(), amplitude)
            if (runCatching { vibrator.vibrate(effect, touch) }.isSuccess) return
        }
        val feedback = when {
            keyUp -> HapticFeedbackConstants.KEYBOARD_RELEASE
            longPress -> HapticFeedbackConstants.LONG_PRESS
            else -> HapticFeedbackConstants.KEYBOARD_TAP
        }
        // CustomGestureView disables the automatic View haptic to avoid double feedback.
        view.performHapticFeedback(feedback, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
    }

    enum class SoundEffect {
        Standard, SpaceBar, Delete, Return
    }

    private val audioManager = appContext.audioManager

    fun soundEffect(effect: SoundEffect) {
        when (soundOnKeyPress) {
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
        val volume = soundOnKeyPressVolume
        if (volume == 0) {
            audioManager.playSoundEffect(fx, -1f)
        } else {
            audioManager.playSoundEffect(fx, volume / 100f)
        }
    }

}