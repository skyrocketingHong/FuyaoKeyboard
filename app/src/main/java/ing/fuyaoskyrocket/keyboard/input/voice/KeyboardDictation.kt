// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.InputView
import ing.fuyaoskyrocket.keyboard.input.KeyboardService.VoiceDelivery
import kotlinx.coroutines.*

/** Final phrases are immutable. Only the latest provisional phrase can be corrected. */
internal class DictationOutput {
    private var delivered = ""
    private var draft = ""
    private var draftEnd = -1
    fun pending(words: String): String {
        check(words.startsWith(delivered))
        return words.substring(delivered.length)
    }
    fun edit(words: String) = DictationEdit(draft, draftEnd, pending(words))

    fun acknowledge(words: String, interim: Boolean = false, cursor: Int = -1) {
        draft = if (interim) pending(words) else ""
        draftEnd = if (interim) cursor else -1
        if (!interim) delivered = words
    }
}

internal class DictationEdit(val previous: String, val end: Int, val phrase: String) {
    val start get() = end - previous.length
    val rewrite get() = !phrase.startsWith(previous)
    val unchanged get() = previous == phrase
    // If the editor no longer owns our original range, only append new characters.
    val append get() = phrase.drop(previous.length).trimStart { it.isLowSurrogate() }
    fun matches(cursor: Int, before: CharSequence) =
        start >= 0 && end == cursor && previous.contentEquals(before)
}

/** A live recognition callback is not an explicit request to replace the user's selection. */
internal fun deferLiveInsertion(hold: Boolean, hasSelection: Boolean, composing: Boolean) =
    !hold && (hasSelection || composing)

internal class KeyboardDictation(
    private val host: InputView, val hold: Boolean,
    private val finished: (KeyboardDictation, Boolean) -> Unit
) {
    private val service = host.service
    private val context = host.context
    private val choice = voicePrefs.choice()
    private val trace = Trace(Action.Dictate, choice, now())
    val bar = DictationBar(context, host.theme).apply {
        cancelButton.setOnClickListener { cancel() }
        stopButton.setOnClickListener { stop() }
        configure(voicePrefs.inlineWave.waveStyle())
    }
    private val mic = Microphone(service, bar.wave, trace, untilStopped = true, live = !hold)
    private val output = DictationOutput()
    private var job: Job? = null
    private var stopping = false
    private var closed = false

    fun compact(value: Boolean) = bar.compact(value)

    fun start() {
        job = service.lifecycleScope.launch {
            var prepare = false
            try {
                val ready = withContext(Dispatchers.IO) { VoiceRuntime.files.ready(choice.device) }
                if (closed || !service.voiceActive()) return@launch
                if (!ready) {
                    if (hold) Toast.makeText(context, R.string.voice_prepare, Toast.LENGTH_SHORT).show()
                    else prepare = true
                    return@launch
                }
                if (stopping) return@launch
                val words = VoiceRuntime.exclusive(trace) {
                    mic.run(choice, {}) { text, interim ->
                        withContext(Dispatchers.Main.immediate) {
                            ensureActive()
                            if (closed || !service.voiceActive()) throw CancellationException()
                            val defer = hold || !send(text, continuing = true, interim = interim)
                            bar.showDraft(if (defer) output.pending(text) else "")
                        }
                    }
                }
                val start = now()
                send(words, continuing = false)
                VoiceRuntime.submitted(trace, start)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!closed) Toast.makeText(context, context.problemLabel(e.problem(Problem.Audio)), Toast.LENGTH_SHORT).show()
            } finally {
                close(prepare)
            }
        }
    }

    private suspend fun send(words: String, continuing: Boolean, interim: Boolean = false): Boolean {
        val edit = output.edit(words)
        if (edit.unchanged) {
            if (!interim) output.acknowledge(words)
            return true
        }
        if (closed || !service.voiceActive()) throw CancellationException()
        val inserted = withTimeoutOrNull(5000) { service.submitDictation(edit, continuing) }
        if (inserted == VoiceDelivery.Deferred) return false
        if (inserted != VoiceDelivery.Sent) {
            Toast.makeText(context, R.string.voice_delivery_failed, Toast.LENGTH_SHORT).show()
            throw CancellationException()
        }
        output.acknowledge(words, interim, service.currentInputSelection.end)
        return true
    }

    fun stop() {
        if (closed || stopping) return
        stopping = true
        bar.stopButton.isEnabled = false
        bar.stopButton.alpha = .45f
        mic.stop()
    }

    fun cancel() {
        if (closed) return
        mic.stop()
        job?.cancel()
        close(false)
    }

    private fun close(prepare: Boolean) {
        if (closed) return
        closed = true
        bar.showDraft("")
        bar.wave.reset()
        finished(this, prepare)
    }
}
