// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import kotlin.math.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.BufferOverflow
import java.util.concurrent.ArrayBlockingQueue

/** Single producer. Each consumer returns its own block only after reading it. */
internal class AudioPipe(size: Int, capacity: Int, latest: Boolean) {
    class Block(size: Int) {
        val samples = ShortArray(size)
        var length = 0
        var end = 0L
        var time = 0L
    }

    private val free = ArrayBlockingQueue<Block>(capacity + 2).apply {
        repeat(capacity + 2) { add(Block(size)) }
    }
    var dropped = 0
        private set
    val queue = Channel<Block>(capacity, if (latest) BufferOverflow.DROP_OLDEST else BufferOverflow.SUSPEND) {
        dropped++
        recycle(it)
    }

    fun send(input: ShortArray, length: Int, end: Long, time: Long): Boolean {
        val block = free.poll() ?: return false
        input.copyInto(block.samples, endIndex = length)
        block.length = length
        block.end = end
        block.time = time
        if (queue.trySend(block).isSuccess) return true
        recycle(block)
        return false
    }

    fun recycle(block: Block) {
        block.samples.fill(0)
        free.offer(block)
    }
}

/** Streaming 3:1 decimator. Blackman-windowed sinc, 7 kHz cutoff, 1 ms group delay.
 * Pad only the filter tail at stop. 16 kHz input goes straight through. */
internal class SpeechResampler(private val rate: Int) {
    init { require(rate == 16000 || rate == 48000) }
    private val ring = FloatArray(kernel.size)
    private var head = 0
    private var received = 0L
    private fun filter(sample: Float): Float {
        ring[head] = sample
        head = (head + 1) % ring.size
        val t = received++ - delay
        if (t < 0 || t % 3 != 0L) return Float.NaN
        var v = 0f
        var i = head
        for (coef in kernel) {
            v += ring[i] * coef
            if (++i == ring.size) i = 0
        }
        return v.coerceIn(-1f, 1f)
    }

    fun process(pcm: ShortArray, count: Int, out: FloatArray): Int {
        var written = 0
        for (i in 0 until count) {
            val sample = pcm[i] / 32768f
            val value = if (rate == 16000) sample else filter(sample)
            if (!value.isNaN()) out[written++] = value
        }
        return written
    }

    fun flush(out: FloatArray): Int {
        var written = 0
        if (rate == 48000) repeat(delay) {
            val value = filter(0f)
            if (!value.isNaN()) out[written++] = value
        }
        ring.fill(0f)
        return written
    }

    private companion object {
        const val delay = 48
        val kernel = FloatArray(delay * 2 + 1) { i ->
            val x = (i - delay).toDouble()
            val cutoff = 14000.0 / 48000
            val sinc = if (x == 0.0) cutoff else sin(PI * x * cutoff) / (PI * x)
            (sinc * (.42 + .5 * cos(PI * x / delay) + .08 * cos(2 * PI * x / delay))).toFloat()
        }.apply {
            val sum = sum()
            for (i in indices) this[i] /= sum
        }
    }
}

internal fun joinBoundary(previous: String, next: String, overlaps: Boolean): String {
    if (next.isBlank()) return previous
    if (previous.isEmpty()) return next
    var shared = 0
    if (overlaps) {
        for (n in minOf(previous.length, next.length, 24) downTo 1) {
            // 640 ms cannot establish a long repeated sentence as a duplicate.
            if (n > 5 && next.take(n).any { it.code > 127 }) continue
            if (n == 1 && next[0].isLetterOrDigit() && next[0].code < 128) continue
            if (previous.regionMatches(previous.length - n, next, 0, n, ignoreCase = true)) {
                shared = n
                break
            }
        }
    }
    val space = shared == 0 && previous.last().code < 128 &&
        next.first().code < 128 && next.first().isLetterOrDigit()
    return previous + (if (space) " " else "") + next.drop(shared)
}

/** One Silero decision per 512 samples. Keep 192 ms before speech and 640 ms at hard cuts. */
internal class Dictation(
    windowSize: Int, private val silenceMs: Int, private val threshold: Float, private val continuous: Boolean,
    private val score: ((FloatArray) -> Float)?, private val trace: Trace,
    private val recognize: suspend (FloatArray) -> String,
    private val live: Boolean = false,
    private val display: suspend (String, Boolean) -> Unit
) {
    private val window = FloatArray(windowSize)
    private val prefix = windowSize - 512
    private var cursor = prefix
    private val audio = FloatArray(512 * 300)
    private var used = 0
    private var speaking = false
    private var silence = 0
    private var overlap = false
    private var partialAt = 0
    private var partialInterval = if (live) 512 * 10 else 512 * 50
    private var text = ""
    private var ended = false

    suspend fun accept(samples: FloatArray, count: Int): Boolean {
        for (i in 0 until count) {
            if (ended) break
            window[cursor++] = samples[i]
            if (cursor == window.size) process(512)
        }
        return !ended
    }

    private suspend fun process(n: Int) {
        val active = score == null || score.invoke(window) >= threshold
        if (active) {
            speaking = true
            silence = 0
            trace.add(Metric.Speech, n / 16.0)
        } else if (speaking) silence += n
        window.copyInto(audio, used, prefix, prefix + n)
        used += n
        window.copyInto(window, 0, 512, window.size)
        cursor = prefix
        when {
            !speaking -> {
                val keep = min(used, 3072)
                audio.copyInto(audio, 0, used - keep, used)
                used = keep
            }
            silence >= silenceMs * 16 -> finalizePhrase(false)
            used >= audio.size -> finalizePhrase(true)
            used - partialAt >= partialInterval -> {
                val begin = now()
                val preview = recognize(audio.copyOf(used))
                // A full offline decode can outlast the next 320 ms of audio on a slower CPU.
                if (live) partialInterval = maxOf(512 * 10, (elapsed(begin) * 32).toInt().coerceAtMost(audio.size))
                partialAt = used
                if (preview.isNotBlank()) {
                    trace.first(Metric.FirstPartial)
                    display(joinBoundary(text, preview, overlap), true)
                }
            }
        }
    }

    private suspend fun finalizePhrase(hardCut: Boolean) {
        if (used >= 400 && speaking && (!overlap || used > 10240)) {
            val result = recognize(audio.copyOf(used))
            text = joinBoundary(text, result, overlap)
            trace.add(Metric.Segments, 1.0)
            if (overlap) trace.add(Metric.Overlap, 640.0)
            display(text, false)
        }
        ended = !continuous
        overlap = hardCut && continuous
        speaking = overlap
        if (overlap) audio.copyInto(audio, 0, used - 10240, used)
        used = if (overlap) 10240 else 0
        partialAt = used
        silence = 0
    }

    suspend fun finish(): String {
        if (!ended && cursor > prefix) {
            window.fill(0f, cursor)
            process(cursor - prefix)
        }
        if (!ended && speaking) finalizePhrase(false)
        return text
    }

    fun clear() {
        audio.fill(0f)
        window.fill(0f)
        text = ""
    }
}
