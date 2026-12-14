package ing.fuyaoskyrocket.keyboard.input.voice

import ing.fuyaoskyrocket.keyboard.core.LiteralTarget
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class SessionTest {
    @Test fun liveRecognitionDoesNotConsumeASelectionOrComposition() {
        assertFalse(deferLiveInsertion(hold = false, hasSelection = false, composing = false))
        assertTrue(deferLiveInsertion(hold = false, hasSelection = true, composing = false))
        assertTrue(deferLiveInsertion(hold = false, hasSelection = false, composing = true))
        assertFalse(deferLiveInsertion(hold = true, hasSelection = true, composing = false))
    }

    @Test fun liveRevisionsAreLimitedToTheLastUneditedPhrase() {
        val output = DictationOutput()
        assertEquals("我", output.edit("我").append)
        output.acknowledge("我", true, 6)
        assertEquals("门", output.edit("我门").append)
        output.acknowledge("我门", true, 7)
        val edit = output.edit("我们到了")
        assertTrue(edit.rewrite)
        assertEquals(5, edit.start)
        assertTrue(edit.matches(7, "我门"))
        assertFalse(edit.matches(8, "我门"))
        assertFalse(edit.matches(7, "我改"))
        assertEquals("到了", edit.append)
        output.acknowledge("我们到了", true, 9)
        assertTrue(output.edit("我们到了").unchanged)
        output.acknowledge("我们到了")
        assertEquals("这里", output.edit("我们到了这里").append)
        assertEquals("", output.edit("我们到了这里").previous)
    }

    @Test fun liveDictationOnlyDeliversNewConfirmedText() {
        val transcript = DictationOutput()
        assertEquals("语音", transcript.pending("语音"))
        assertEquals("语音输入", transcript.pending("语音输入"))
        transcript.acknowledge("语音输入")
        assertEquals("", transcript.pending("语音输入"))
        assertEquals(" test", transcript.pending("语音输入 test"))
        transcript.acknowledge("语音输入 test")
        assertEquals("", transcript.pending("语音输入 test"))
        assertTrue(runCatching { transcript.pending("替换") }.isFailure)
    }

    @Test fun cancelledBeforeQueue() = runBlocking {
        val target = LiteralTarget()
        target.complete(false)
        assertFalse(target.enqueue())
        assertFalse(target.await())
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
        assertFalse(old.await())
        assertFalse(event.toString().contains("private"))
    }

    @Test fun finalCanOnlyBeQueuedAndAcknowledgedOnce() = runBlocking {
        val current = LiteralTarget()
        assertTrue(current.enqueue())
        assertFalse(current.enqueue())
        assertTrue(current.complete(true))
        assertFalse(current.complete(false))
        assertTrue(current.await())
        assertFalse(current.valid)
    }
}
