package ing.fuyaoskyrocket.keyboard.input.voice

import ing.fuyaoskyrocket.keyboard.core.LiteralTarget
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class SessionTest {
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
