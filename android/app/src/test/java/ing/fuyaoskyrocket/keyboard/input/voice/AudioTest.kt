package ing.fuyaoskyrocket.keyboard.input.voice

import kotlin.math.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class AudioTest {
    @Test fun thinSpectrumKeepsTheConfiguredWidthAndBandCount() {
        val style = SpectrumStyle(true, true, 12, 3, 2, 28, 100, 100, 100, color = false, thin = true)
        assertEquals(.5f, style.capsules.width, 0f)
        assertEquals(3f, style.copy(thin = false).capsules.width, 0f)
        assertEquals(2f, style.capsules.spacing, 0f)
        assertEquals(6, style.count(45f))
        assertEquals(12, style.copy(automatic = false).count(45f))
    }

    @Test fun decimationRejectsAliasingAndPreservesTail() {
        fun rms(hz: Int): Double {
            val pcm = ShortArray(48000) { (30000 * sin(2 * PI * hz * it / 48000)).toInt().toShort() }
            val out = FloatArray(16000)
            val filter = SpeechResampler(48000)
            val n = filter.process(pcm, pcm.size, out)
            val tail = FloatArray(16)
            val left = filter.flush(tail)
            assertEquals(16000, n + left)
            return sqrt(out.sliceArray(100 until n).map { it.toDouble().pow(2) }.average())
        }
        assertTrue(rms(1000) > .60)
        assertTrue(rms(11000) < .001)
        val out = FloatArray(2)
        assertEquals(2, SpeechResampler(16000).process(shortArrayOf(-32768, 0), 2, out))
        assertArrayEquals(floatArrayOf(-1f, 0f), out, 0f)
    }

    @Test fun coldLoadAndVisualDrops() = runBlocking {
        val speech = AudioPipe(2, 100, false)
        val visual = AudioPipe(2, 1, true)
        val reused = ShortArray(2)
        repeat(100) {
            reused[0] = it.toShort()
            assertTrue(speech.send(reused, 2, it.toLong(), 0))
            assertTrue(visual.send(reused, 2, it.toLong(), 0))
        }
        assertFalse(speech.send(reused, 2, 100, 0))
        assertEquals(99, visual.dropped)
        assertEquals(99, visual.queue.receive().samples[0].toInt())
        repeat(100) { assertEquals(it, speech.queue.receive().samples[0].toInt()) }
    }

    private val trace get() = Trace(Action.Dictate, ModelChoice(Device.Auto, Language.Auto, true), 0)

    @Test fun liveModeCommitsAtPauseAndKeepsRecognizingTheNextPhrase() = runBlocking {
        val output = DictationOutput(hold = false)
        val inserted = mutableListOf<String>()
        val sending = async {
            output.deliver({}) { inserted.add(it); ing.fuyaoskyrocket.keyboard.core.LiteralDelivery.Sent }
        }
        val speech = Dictation(512, 200, .5f, true, { it.last() }, trace,
            { if (it.size <= 5120) "我门" else "我们" }, live = true, display = output::recognize)
        repeat(10) { assertTrue(speech.accept(FloatArray(512) { 1f }, 512)) }
        yield()
        assertEquals("我门", output.preview)
        assertTrue(inserted.isEmpty())
        repeat(7) { assertTrue(speech.accept(FloatArray(512), 512)) }
        yield()
        assertEquals(listOf("我们"), inserted)
        repeat(12) { assertTrue(speech.accept(FloatArray(512) { 1f }, 512)) }
        output.finish(speech.finish())
        assertTrue(sending.await())
        assertEquals(listOf("我们", "我们"), inserted)
    }

    @Test fun minuteOfSpeechHasNoTimeLimit() = runBlocking {
        val durations = mutableListOf<Int>()
        val stats = trace
        var partial = false
        val dictation = Dictation(576, 600, .5f, true, { 1f }, stats, {
            durations.add(it.size)
            "边界你好边界"
        }) { _, interim -> partial = partial || interim }
        val block = FloatArray(320) { .1f }
        repeat(3251) { assertTrue(dictation.accept(block, 320)) }
        val text = dictation.finish()
        assertTrue(partial)
        assertTrue(durations.all { it in 400..160000 })
        assertEquals(8.0, stats.record.values.getValue(Metric.Segments), 0.0)
        assertEquals(3251 * 320 - 7 * (153600 - 10240), durations.last())
        assertEquals("边界" + "你好边界".repeat(8), text)
    }

    @Test fun vadTransitionsAndFinalShortFrame() = runBlocking {
        var size = 0
        val d = Dictation(576, 200, .5f, false, { it.last() }, trace, { size = it.size; "ok" }) { _, _ -> }
        val quiet = FloatArray(512)
        repeat(20) { d.accept(quiet, 512) }
        repeat(10) { d.accept(FloatArray(512) { 1f }, 512) }
        repeat(6) { assertTrue(d.accept(quiet, 512)) }
        assertFalse(d.accept(quiet, 512))
        assertEquals((6 + 10 + 7) * 512, size)
        assertEquals("ok", d.finish())
        val tail = Dictation(512, 600, .5f, true, null, trace, { size = it.size; "end" }) { _, _ -> }
        tail.accept(quiet, 512)
        tail.accept(quiet, 35)
        assertEquals("end", tail.finish())
        assertEquals(547, size)
        assertEquals("再见再见", joinBoundary("再见", "再见", false))
        assertEquals("one more time", joinBoundary("one more", "more time", true))
    }

    @Test fun cancellationAndConcurrentEntry() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val active = launch {
            VoiceRuntime.exclusive(Trace(Action.Microphone, ModelChoice(Device.Auto, Language.Auto, true), 0)) {
                entered.complete(Unit)
                awaitCancellation()
            }
        }
        entered.await()
        assertEquals(Problem.Busy, (runCatching { VoiceRuntime.exclusive(trace) {} }.exceptionOrNull() as SpeechFailure).problem)
        active.cancelAndJoin()
        assertNull(VoiceRuntime.busy.value)
    }
}
