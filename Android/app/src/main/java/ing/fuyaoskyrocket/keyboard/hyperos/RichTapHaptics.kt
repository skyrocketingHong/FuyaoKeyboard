// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.hyperos

import android.os.VibrationAttributes
import ing.fuyaoskyrocket.keyboard.data.KeyPulse

/** Optional richtap-api framework library. Called from the UI thread, in the IME's process. */
internal class RichTapHaptics {
    companion object {
        // The no-attributes overload was recorded as MEDIA by HyperOS. Never start a
        // media vibration for a key, even if that is the only available vendor API.
        internal fun touchStart(player: Class<*>) = runCatching {
            player.getMethod("start", VibrationAttributes::class.java)
        }.recoverCatching {
            player.getMethod("start", Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE,
                VibrationAttributes::class.java)
        }.getOrNull()?.takeIf { it.returnType == Void.TYPE || it.returnType == java.lang.Boolean.TYPE }
    }

    private class Api {
        private val effect = Class.forName("android.os.DynamicEffect")
        private val player = Class.forName("android.os.HapticPlayer")
        private val create = effect.getMethod("create", String::class.java)
        private val constructor = player.getConstructor(effect)
        private val start = checkNotNull(touchStart(player))
        private val encoded = runCatching { effect.getMethod("encapsulate") }.getOrNull()
        private val effects = if (encoded == null) runCatching { effect.getField("mEffects") }.getOrNull() else null

        init {
            check(player.getMethod("isAvailable").invoke(null) == true)
        }

        fun createPlayer(pulse: KeyPulse): Any {
            val value = checkNotNull(create.invoke(null, pulse.richTapPattern()))
            // A header with no events may still be accepted by HapticPlayer.start().
            encoded?.let {
                val data = it.invoke(value) as IntArray
                check(data.size > 6 && data[5] > 0)
            }
            effects?.let { check((it.get(value) as Collection<*>).isNotEmpty()) }
            return constructor.newInstance(value)
        }

        fun submit(instance: Any, frequency: Int, touch: VibrationAttributes): Boolean {
            // HE already carries the intensity. Keep the optional global multiplier at unity.
            val result = if (start.parameterCount == 1) start.invoke(instance, touch)
                else start.invoke(instance, 1, 0, 255, frequency, touch)
            return result != false
        }
    }

    private val api by lazy { runCatching { Api() }.getOrNull() }
    private val players = LinkedHashMap<KeyPulse, Any>()
    val available get() = api != null

    fun play(pulse: KeyPulse, touch: VibrationAttributes): Boolean {
        if (touch.usage != VibrationAttributes.USAGE_TOUCH) return false
        val methods = api ?: return false
        return runCatching {
            val player = players.getOrPut(pulse) {
                if (players.size >= 6) players.clear()
                methods.createPlayer(pulse)
            }
            methods.submit(player, pulse.frequency, touch)
        }.getOrDefault(false).also {
            // A bad effect should not disable other presets until the process restarts.
            if (!it) players.remove(pulse)
        }
    }
}
