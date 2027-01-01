// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.lm.TextBackend.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class ModelDiagnosticsTest {
    @get:Rule val temp = TemporaryFolder()
    private val details = ModelDetails(4, 256, 128, 12, true, 1024, "a".repeat(64))
    private val execution = Execution(ModelDevice.Gpu, Vulkan, "test", emptyList(), 45)

    @Test fun latencyUsesMedianAndNearestRankP95() {
        val samples = LongArray(20) { 20L - it }
        samples[0] = 1000
        samples[9] = 12
        assertEquals(Latency(11, 19), latency(samples))
        assertEquals(Latency(12, 12), latency(longArrayOf(12)))
        assertThrows(IllegalArgumentException::class.java) { latency(longArrayOf()) }
        assertThrows(IllegalArgumentException::class.java) { latency(longArrayOf(-1)) }
    }

    @Test fun benchmarkUsesFixedValidInputsAndInterleavesBothWorkloads() = runBlocking {
        for (limit in listOf(2, 128)) {
            val state = Benchmark(details.copy(length = limit), current = ModelDevice.Gpu)
            var count = 0
            val metrics = state.measure(execution, { ids, rows, targets ->
                assertEquals(if (count % 2 == 0) 1 else 4, rows)
                assertEquals(rows * minOf(limit, 16), ids.size)
                assertTrue(ids.all { it in 0L until details.vocabulary.toLong() })
                assertEquals(if (rows == 1) 0 else ids.size, targets.size)
                assertEquals(if (rows == 1) 0 else 8, targets.count { it != 0 })
                assertTrue(targets.all { it in 0 until details.vocabulary })
                FloatArray(if (rows == 1) details.vocabulary else rows)
            }) { assertEquals(++count, it.completed) }
            assertEquals(46, count)
            assertEquals(state.total, count)
            assertEquals(ModelDevice.Gpu, metrics.device)
            assertTrue(metrics.next.p95 >= metrics.next.median)
        }
    }

    @Test fun invalidResultsAndFallbackDevicesCannotProduceTimings() {
        val state = Benchmark(details, current = ModelDevice.Gpu)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { state.measure(execution.copy(backend = Cpu), { _, _, _ -> error("wrong device") }) {} }
        }
        listOf(floatArrayOf(), FloatArray(details.vocabulary) { Float.NaN }).forEach { invalid ->
            assertThrows(IllegalStateException::class.java) {
                runBlocking { state.measure(execution, { _, _, _ -> invalid }) {} }
            }
        }
    }

    @Test fun cancellationStopsBeforeTheNextServiceCall() = runBlocking {
        var count = 0
        val job = launch {
            val state = Benchmark(details, current = ModelDevice.Gpu)
            state.measure(execution, { _, _, _ -> count++; FloatArray(details.vocabulary) }) { cancel() }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(1, count)
    }

    @Test fun strictDeviceChecksNeverMeasureTheFallback() {
        assertEquals(listOf(Htp, Nnapi, Vulkan, Cpu), ModelDevice.Npu.backends(int8 = true))
        assertEquals(listOf(Htp, Nnapi), ModelDevice.Npu.backends(int8 = true, strict = true))
        assertEquals(listOf(Vulkan), ModelDevice.Gpu.backends(int8 = true, strict = true))
        assertTrue(ModelDevice.Npu.backends(int8 = false, strict = true).isEmpty())
        assertEquals(listOf(Cpu), ModelDevice.Cpu.backends(int8 = false, strict = true))
        assertEquals(listOf(0, 1, 2, 3), TextBackend.entries.map { it.id })
        assertEquals(listOf(Htp), ModelDevice.Npu.backends(int8 = true, strict = true, specialized = true))
        assertEquals(listOf(Htp, Vulkan, Cpu), ModelDevice.Npu.backends(int8 = true, specialized = true))
        assertEquals(listOf(Cpu), ModelDevice.Auto.backends(int8 = true))
        assertTrue(ModelDevice.Auto.backends(int8 = true, strict = true).isEmpty())
    }

    private fun timed(backend: TextBackend, a: Long, b: Long, tail: Long) = Measurement.Timed(
        Execution(backend.device, backend, "not persisted", listOf(), 42),
        Latency(a, tail), Latency(b, tail)
    )

    @Test fun autoUsesOnlyCompleteSuccessfulMeasurementsAndPersistsByDeviceAndModel() {
        val cpu = timed(Cpu, 3, 5, 8)
        val gpu = timed(Vulkan, 2, 2, 6)
        val npu = timed(Htp, 1, 3, 5)
        val state = Benchmark(details, listOf(cpu, gpu, npu))
        val profile = checkNotNull(state.profile("model-a"))
        assertEquals(listOf(Htp, Vulkan, Cpu), ModelDevice.Auto.backends(true, profile = profile))
        val dir = temp.newFolder()
        profile.save(dir)
        assertFalse(dir.resolve("timings.json").readText().contains("not persisted"))
        assertEquals(profile, DeviceProfile.read(dir, "model-a"))
        assertNull(DeviceProfile.read(dir, "model-b"))
        assertNull(state.copy(current = ModelDevice.Npu).profile("model-a"))
        assertNull(state.copy(results = listOf(cpu, gpu)).profile("model-a"))
        val broken = npu.copy(execution = npu.execution.copy(preferred = ModelDevice.Gpu))
        val partial = state.copy(results = listOf(cpu, gpu, broken)).profile("model-a")
        assertEquals(listOf(Vulkan, Cpu), ModelDevice.Auto.backends(true, profile = partial))
        assertEquals(listOf(Cpu), ModelDevice.Auto.backends(false, profile = profile))
        assertEquals(listOf(Vulkan, Cpu), ModelDevice.Gpu.backends(true, profile = profile))
        val unavailable = Benchmark.devices.map { Measurement.Unavailable(it, "OFFLINE") }
        assertNull(state.copy(results = unavailable).profile("model-a"))
        dir.resolve("timings.json").writeText("broken")
        assertNull(DeviceProfile.read(dir, "model-a"))
    }

    @Test fun nnapiTimingNeverSelectsHtpOrEnablesAnUnsupportedLayout() {
        val state = Benchmark(details, listOf(timed(Cpu, 2, 4, 7),
            Measurement.Unavailable(ModelDevice.Gpu, "NO_GPU"), timed(Nnapi, 1, 2, 4)))
        val profile = checkNotNull(state.profile("model"))
        assertEquals(listOf(Nnapi, Cpu), ModelDevice.Auto.backends(true, profile = profile))
        assertEquals(listOf(Cpu), ModelDevice.Auto.backends(true, specialized = true, profile = profile))
    }

    @Test fun editorIdentityDoesNotCarryHistoryAcrossRestarts() {
        val first = ModelEditor()
        val second = ModelEditor()
        assertNotEquals(0L, first.cacheId)
        assertNotEquals(first.cacheId, second.cacheId)
        first.invalidate()
        assertFalse(first.valid)
        assertTrue(second.valid)
    }

    @Test fun boundedLogExcludesFreeTextHonorsRecordingAndClears() {
        assertEquals(listOf(ModelEvent.Next, ModelEvent.Rank), ModelEvent.entries.filter { it.detailed })
        val log = ModelLogBuffer()
        log.add(false, ModelEvent.Ready, Htp, null, "HTP")
        assertTrue(log.lines.value.isEmpty())
        repeat(215) { log.add(true, ModelEvent.Open, Vulkan, null, "EVENT_$it") }
        log.add(true, ModelEvent.Failed, Htp, null, "sample text /private/test")
        log.add(true, ModelEvent.Failed, Htp, null, "HTP_EXECUTE_6001", 1250000)
        val snapshot = log.lines.value
        assertEquals(200, snapshot.size)
        assertTrue(snapshot.first().endsWith("EVENT_17"))
        assertTrue(snapshot[198].endsWith("UNAVAILABLE"))
        assertTrue(snapshot.last().endsWith("HTP_EXECUTE_6001 1.25 ms"))
        log.clear()
        assertTrue(log.lines.value.isEmpty())
        log.add(false, ModelEvent.Failed, Htp, details, "MODEL_OPEN")
        assertTrue(log.lines.value.isEmpty())
        log.add(true, ModelEvent.Benchmark, Htp, details, "RANK_P95", 3200000)
        assertTrue(log.lines.value.single().endsWith("Benchmark Htp 4x256 INT8 RANK_P95 3.20 ms"))
        assertFalse(log.lines.value.single().contains(details.sha256))
        assertEquals("UNAVAILABLE", diagnosticCode("HTP\n/private/input"))
        assertEquals("UNAVAILABLE", diagnosticCode("E".repeat(65)))
    }
}
