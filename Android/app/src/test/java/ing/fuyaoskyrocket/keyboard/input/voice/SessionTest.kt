package ing.fuyaoskyrocket.keyboard.input.voice

import ing.fuyaoskyrocket.keyboard.core.LiteralTarget
import ing.fuyaoskyrocket.keyboard.core.LiteralDelivery
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.yield

class SessionTest {
    @Test fun partialResultsArePreviewOnlyAndFinalCorrectionsAppendOnce() = runBlocking {
        val output = DictationOutput(hold = false)
        val commits = mutableListOf<String>()
        val sending = async { output.deliver({}) { commits.add(it); LiteralDelivery.Sent } }
        output.recognize("我门", interim = true)
        yield()
        assertEquals("我门", output.preview)
        assertTrue(commits.isEmpty())
        output.recognize("我们", interim = false)
        yield()
        assertEquals(listOf("我们"), commits)
        output.recognize("我们到了", interim = true)
        yield()
        assertEquals("到了", output.preview)
        assertEquals(listOf("我们"), commits)
        output.recognize("我们到家了", interim = false)
        output.finish("我们到家了")
        assertTrue(sending.await())
        assertEquals(listOf("我们", "到家了"), commits)
    }

    @Test fun selectingACandidateFlushesDeferredSpeechWithoutAnotherAudioCallback() = runBlocking {
        val output = DictationOutput(hold = false)
        var busy = true
        val commits = mutableListOf<String>()
        val sending = async {
            output.deliver({}) {
                if (busy) LiteralDelivery.Deferred else {
                    commits.add(it)
                    LiteralDelivery.Sent
                }
            }
        }
        output.recognize("第一句", interim = false)
        yield()
        output.recognize("第一句第二句", interim = false)
        yield()
        assertTrue(sending.isActive)
        assertTrue(commits.isEmpty())
        busy = false
        output.editorReady()
        yield()
        assertEquals(listOf("第一句第二句"), commits)
        output.editorReady()
        output.finish("第一句第二句")
        assertTrue(sending.await())
        assertEquals(1, commits.size)
    }

    @Test fun finalResultDuringDeliveryDoesNotRepeatThePrefix() = runBlocking {
        val output = DictationOutput(hold = false)
        val ack = CompletableDeferred<Unit>()
        val commits = mutableListOf<String>()
        val sending = async { output.deliver({}) { commits.add(it); ack.await(); LiteralDelivery.Sent } }
        output.recognize("one", interim = false)
        yield()
        output.recognize("one two", interim = false)
        output.finish("one two three")
        ack.complete(Unit)
        assertTrue(sending.await())
        assertEquals(listOf("one", " two three"), commits)
    }

    @Test fun holdOnlyDeliversOnceOnRelease() = runBlocking {
        val output = DictationOutput(hold = true)
        val commits = mutableListOf<String>()
        val sending = async { output.deliver({}) { commits.add(it); LiteralDelivery.Sent } }
        output.recognize("你好", interim = false)
        output.editorReady()
        yield()
        assertTrue(commits.isEmpty())
        output.finish("你好世界")
        assertTrue(sending.await())
        assertEquals(listOf("你好世界"), commits)
    }

    @Test fun stoppingWhileComposingRetainsTheFinalWordsUntilSelectionEnds() = runBlocking {
        val output = DictationOutput(hold = false)
        var busy = true
        val inserted = mutableListOf<String>()
        val sending = async {
            output.deliver({}) {
                if (busy) LiteralDelivery.Deferred else {
                    inserted.add(it)
                    LiteralDelivery.Sent
                }
            }
        }
        output.finish("最后一段")
        yield()
        assertTrue(sending.isActive)
        assertTrue(inserted.isEmpty())
        busy = false
        output.editorReady()
        assertTrue(sending.await())
        assertEquals(listOf("最后一段"), inserted)
    }

    @Test fun deferralIsDistinctFromFailureAndDoesNotAcknowledgeATranscript() = runBlocking {
        val live = LiteralTarget(live = true)
        assertTrue(live.enqueue())
        assertTrue(live.deferIfBusy(true))
        assertEquals(LiteralDelivery.Deferred, live.await())
        assertFalse(live.complete(true))
        val manual = LiteralTarget()
        assertFalse(manual.deferIfBusy(true))
        assertTrue(manual.valid)
    }

    @Test fun cancelledBeforeQueue() = runBlocking {
        val target = LiteralTarget()
        target.complete(false)
        assertFalse(target.enqueue())
        assertEquals(LiteralDelivery.Failed, target.await())
    }

    @Test fun editorReplacedAfterQueue() = runBlocking {
        val old = LiteralTarget()
        assertTrue(old.enqueue())
        val event = RimeEvent.CommitStringEvent.Data("private", -1, false, old, true)
        old.complete(false)
        val current = LiteralTarget()
        assertNotSame(current, event.target)
        assertFalse(event.target!!.valid)
        assertFalse(old.complete(true))
        assertEquals(LiteralDelivery.Failed, old.await())
        assertFalse(event.toString().contains("private"))
    }

    @Test fun finalCanOnlyBeQueuedAndAcknowledgedOnce() = runBlocking {
        val current = LiteralTarget()
        assertTrue(current.enqueue())
        assertFalse(current.enqueue())
        assertTrue(current.complete(true))
        assertFalse(current.complete(false))
        assertEquals(LiteralDelivery.Sent, current.await())
        assertFalse(current.valid)
    }
}
