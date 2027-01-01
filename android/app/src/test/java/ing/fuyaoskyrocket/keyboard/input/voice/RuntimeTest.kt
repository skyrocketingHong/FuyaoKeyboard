// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RuntimeTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun compilationRecovery() = runBlocking {
        val root = temp.root
        val cache = BinaryCache(root, "sm8850")
        assertNull(cache.checked())
        cache.build({ it.writeText("compiled") }, { assertEquals("compiled", it.readText()) })
        val original = cache.checked()!!
        assertEquals(original, BinaryCache(root, "sm8850").checked())
        assertNull(BinaryCache(root, "updated model or OS").checked())
        for (error in listOf(IllegalStateException(), CancellationException())) {
            val result = runCatching { cache.build({ it.writeText("partial"); throw error }, { error("unexpected reload") }) }
            assertSame(error, result.exceptionOrNull())
            assertEquals(original, cache.checked())
        }
        assertTrue(runCatching {
            cache.build({ it.writeText("truncated") }, { fail(Problem.Htp) })
        }.isFailure)
        assertEquals(original, cache.checked())
        File(root, "graph-111").mkdirs()
        cache.sweep()
        assertFalse(File(root, "graph-111").exists())
        original.writeText("corrupt!")
        assertNull(cache.checked())
        cache.build({ it.writeText("recompiled") }, { assertEquals("recompiled", it.readText()) })
        assertEquals("recompiled", cache.checked()!!.readText())
        assertFalse(original.exists())
        cache.clear()
        assertNull(cache.checked())
    }

    @Test fun downloadedFileIsPinned() = runBlocking {
        val file = temp.newFile()
        file.writeText("abc")
        val sha = "abc".toByteArray().sha256()
        file.verify(3, sha)
        file.writeText("abd")
        assertTrue(runCatching { file.verify(3, sha) }.isFailure)
        val symlink = File(temp.root, "link")
        Files.createSymbolicLink(symlink.toPath(), file.toPath())
        assertTrue(runCatching { symlink.digest() }.isFailure)
    }

    @Test fun routing() {
        assertEquals(81, htpFor("SM8850-AC"))
        assertNull(htpFor("other"))
        assertEquals(Device.Htp, choose(Device.Auto, false))
        assertEquals(Device.Cpu, choose(Device.Auto, true))
        assertEquals(Device.Htp, choose(Device.Htp, true))
        assertEquals(Device.Cpu, choose(Device.Cpu, false))
    }

    @Test fun releasePolicies() {
        assertEquals(60000L, releaseDelay(60, 0))
        assertEquals(0L, releaseDelay(0, 0))
        assertEquals(0L, releaseDelay(30, 31000))
        assertNull(releaseDelay(-1, Long.MAX_VALUE))
        assertEquals(9000L, releaseDelay(10, 1000))
    }

    @Test fun measurements() {
        assertEquals(listOf(20.0, 10.5, 10.5, 19.0, 20.0), stats((1..20).map(Int::toDouble)))
        val trace = Trace(Action.Test, ModelChoice(Device.Auto, Language.Auto, true), 0)
        trace.inference(Device.Htp, 16000, 250.0)
        trace.inference(Device.Htp, 32000, 350.0)
        assertEquals(.2, trace.record.values.getValue(Metric.Rtf), .00001)
        assertEquals(17000.0, trace.record.values.getValue(Metric.Padding), .00001)
        trace.put(Metric.Recording, 3000)
        trace.put(Metric.Speech, 2000)
        assertEquals(.3, trace.finish().values.getValue(Metric.Rtf), .00001)
        val history = VoiceHistory(temp.root)
        history.save(trace.record)
        history.update(trace, 2_000_000, 5_000_000)
        assertEquals(3.0, history.records.value.single().values.getValue(Metric.Commit), .00001)
        repeat(25) { history.save(trace.record.copy(model = "model-$it")) }
        assertEquals(20, VoiceHistory(temp.root).records.value.size)
        assertEquals("model-5", history.records.value.first().model)
        assertFalse(Json.encodeToString(trace.record).contains(Regex("text|pcm|package|editor", RegexOption.IGNORE_CASE)))
        history.save(null)
        assertTrue(VoiceHistory(temp.root).records.value.isEmpty())
    }
}
