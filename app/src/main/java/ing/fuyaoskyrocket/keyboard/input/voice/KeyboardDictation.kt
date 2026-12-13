// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import ing.fuyaoskyrocket.alwave.view.CapsuleSpectrumView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.InputView
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.panelLabel
import kotlinx.coroutines.*
import splitties.dimensions.dp

/** Each finalized recognition result already contains the preceding phrases.
 * Never replace editor text: the user may have typed or removed it in the meantime. */
internal class DictationOutput {
    private var delivered = ""
    fun pending(words: String): String {
        check(words.startsWith(delivered))
        return words.substring(delivered.length)
    }
    fun acknowledge(words: String) { delivered = words }
}

internal class KeyboardDictation(
    private val host: InputView, val hold: Boolean,
    private val finished: (KeyboardDictation, Boolean) -> Unit
) {
    private val service = host.service
    private val context = host.context
    private val choice = voicePrefs.choice()
    private val trace = Trace(Action.Dictate, choice, now())
    private val spectrum = voicePrefs.waveStyle()
    private val wave = CapsuleSpectrumView(context).apply {
        isPaused = true
        isVisible = spectrum.enabled
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> spectrum.applyTo(this, host.theme) }
    }
    private val mic = Microphone(service, wave, trace, untilStopped = true)
    private val output = DictationOutput()
    private var job: Job? = null
    private var stopping = false
    private var closed = false
    private var compact = false

    private val cancelButton = ToolButton(context, R.drawable.gb_key_back, host.theme, false).apply {
        contentDescription = context.getString(android.R.string.cancel)
        setOnClickListener { cancel() }
    }
    private val stopButton = ToolButton(context, R.drawable.ic_voice_stop, host.theme, false).apply {
        contentDescription = context.getString(R.string.voice_stop)
        setOnClickListener { stop() }
    }
    private val preview = context.panelLabel(host.theme, "", 15f).apply {
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        isVisible = false
    }
    val bar = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(cancelButton, dp(44), -1)
        addView(wave, LayoutParams(0, -1, 1f))
        addView(preview, LayoutParams(0, -1, 1.6f))
        addView(stopButton, dp(44), -1)
    }

    fun compact(value: Boolean) {
        compact = value
        cancelButton.isVisible = !value
        if (!spectrum.enabled && preview.text.isEmpty()) preview.setText(R.string.voice_live)
        preview.isVisible = (!value || !spectrum.enabled) && preview.text.isNotEmpty()
    }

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
                            if (!hold && !interim && host.rimeConnection.runImmediately { inputPanelCached.preedit.isEmpty() }) {
                                send(text, continuing = true)
                            }
                            val draft = output.pending(text)
                            preview.text = draft.takeLast(14).trimStart { it.isLowSurrogate() }
                            compact(compact)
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

    private suspend fun send(words: String, continuing: Boolean) {
        val delta = output.pending(words)
        if (delta.isBlank()) return
        if (closed || !service.voiceActive()) throw CancellationException()
        if (withTimeoutOrNull(5000) { service.submitVoice(delta, continuing) } != true) {
            Toast.makeText(context, R.string.voice_delivery_failed, Toast.LENGTH_SHORT).show()
            throw CancellationException()
        }
        output.acknowledge(words)
    }

    fun stop() {
        if (closed || stopping) return
        stopping = true
        stopButton.isEnabled = false
        stopButton.alpha = .45f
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
        preview.text = ""
        wave.reset()
        finished(this, prepare)
    }
}
