// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.InputView
import ing.fuyaoskyrocket.keyboard.core.LiteralDelivery
import kotlinx.coroutines.*

private class DeliveryFailure : Exception()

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
    private val output = DictationOutput(hold)
    private var job: Job? = null
    private var stopping = false
    private var closed = false

    fun compact(value: Boolean) = bar.compact(value)

    fun editorReady() = output.editorReady()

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
                coroutineScope {
                    val delivery = launch {
                        val sent = output.deliver({ bar.showDraft(output.preview) }) { delta ->
                            withTimeoutOrNull(5000) { service.submitDictation(delta) } ?: LiteralDelivery.Failed
                        }
                        if (!sent) throw DeliveryFailure()
                    }
                    val words = VoiceRuntime.exclusive(trace) {
                        mic.run(choice, {}) { text, interim ->
                            withContext(Dispatchers.Main.immediate) {
                                ensureActive()
                                if (closed || !service.voiceActive()) throw CancellationException()
                                output.recognize(text, interim)
                                bar.showDraft(output.preview)
                            }
                        }
                    }
                    val start = now()
                    output.finish(words)
                    delivery.join()
                    VoiceRuntime.submitted(trace, start)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: DeliveryFailure) {
                if (!closed) Toast.makeText(context, R.string.voice_delivery_failed, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                if (!closed) Toast.makeText(context, context.problemLabel(e.problem(Problem.Audio)), Toast.LENGTH_SHORT).show()
            } finally {
                close(prepare)
            }
        }
    }

    fun stop() {
        if (closed || stopping) return
        stopping = true
        bar.stopButton.isEnabled = false
        bar.stopButton.alpha = .45f
        mic.stop()
        if (!hold) host.showPanelRecording(false)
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
