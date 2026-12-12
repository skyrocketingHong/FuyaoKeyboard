// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.hyperos

import ing.fuyaoskyrocket.keyboard.data.KeyPulse

/** Optional richtap-api framework library. Called from the UI thread, in the IME's process. */
internal object HyperOsHaptics {
    private class Api {
        val effect = Class.forName("android.os.DynamicEffect")
        val player = Class.forName("android.os.HapticPlayer")
        val create = effect.getMethod("create", String::class.java)
        val constructor = player.getConstructor(effect)
        val start = player.getMethod("start")
        val encoded = runCatching { effect.getMethod("encapsulate") }.getOrNull()

        init {
            check(player.getMethod("isAvailable").invoke(null) == true)
        }
    }

    private val api by lazy { runCatching { Api() }.getOrNull() }
    private val players = LinkedHashMap<KeyPulse, Any>()
    private var unavailable = false

    val available get() = !unavailable && api != null

    fun play(pulse: KeyPulse): Boolean {
        if (unavailable) return false
        val methods = api ?: return false
        return runCatching {
            val player = players.getOrPut(pulse) {
                val effect = checkNotNull(methods.create.invoke(null, pulse.richTapPattern()))
                // A header with no events can still be accepted by HapticPlayer.start().
                methods.encoded?.let {
                    val encoded = it.invoke(effect) as IntArray
                    check(encoded.size > 6 && encoded[5] > 0)
                }
                if (players.size >= 6) players.clear()
                methods.constructor.newInstance(effect)
            }
            methods.start.invoke(player)
            true
        }.getOrElse {
            players.clear()
            unavailable = true
            false
        }
    }
}
