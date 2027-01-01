// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import ing.fuyaoskyrocket.keyboard.core.LiteralDelivery
import kotlinx.coroutines.channels.Channel

/**
 * Recognition publishes cumulative text. Keep only the latest confirmed snapshot, but advance
 * the cursor only after the editor acknowledges the submitted prefix. All calls run on Main.
 */
internal class DictationOutput(private val hold: Boolean) {
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private var confirmed = ""
    private var displayed = ""
    private var delivered = 0
    private var finished = false

    val preview get() = displayed.drop(delivered)

    fun recognize(words: String, interim: Boolean) {
        displayed = words
        if (interim || hold) return
        confirm(words)
    }

    fun finish(words: String) {
        displayed = words
        finished = true
        confirm(words)
    }

    private fun confirm(words: String) {
        check(words.startsWith(confirmed))
        confirmed = words
        editorReady()
    }

    fun editorReady() {
        if (confirmed.length > delivered || finished) changes.trySend(Unit)
    }

    // Keep waiting for an idle editor outside the audio pipeline and the Rime input queue.
    suspend fun deliver(refresh: () -> Unit, submit: suspend (String) -> LiteralDelivery): Boolean {
        while (true) {
            changes.receive()
            val snapshot = confirmed
            if (snapshot.length > delivered) {
                when (submit(snapshot.substring(delivered))) {
                    LiteralDelivery.Deferred -> continue
                    LiteralDelivery.Failed -> return false
                    LiteralDelivery.Sent -> {
                        delivered = snapshot.length
                        refresh()
                    }
                }
            }
            if (finished && delivered == confirmed.length) return true
        }
    }
}
