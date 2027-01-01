// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import ing.fuyaoskyrocket.keyboard.input.voice.publish
import java.io.File

internal const val WARMUP_RUNS = 3
internal const val TIMED_RUNS = 20

@Serializable internal data class Latency(val median: Long, val p95: Long) {
    val display get() = "${milliseconds(median)} / ${milliseconds(p95)}"
}

// Persist only timings and backend IDs. Never retain a driver string, input
// or failed attempt. A different model, app build or OS must be measured anew.
@Serializable internal data class DeviceTiming(val backend: TextBackend, val next: Latency, val rank: Latency) {
    fun valid() = listOf(next, rank).all { it.median in 1L..it.p95 && it.p95 <= 5_000_000_000L }
}

@Serializable internal data class DeviceProfile(val key: String, val order: List<DeviceTiming>) {
    fun save(directory: File) {
        val temp = File.createTempFile("timing-", ".new", directory)
        try {
            temp.writeText(Json.encodeToString(this))
            temp.publish(directory.resolve("timings.json"))
        } finally {
            temp.delete()
        }
    }

    companion object {
        fun read(directory: File, key: String): DeviceProfile? = runCatching {
            val file = directory.resolve("timings.json")
            if (file.length() !in 1L..4096L) return null
            Json.decodeFromString<DeviceProfile>(file.readText()).takeIf { profile ->
                profile.key == key && profile.order.size in 1..3 && profile.order.all { it.valid() } &&
                    profile.order.distinctBy { it.backend.device }.size == profile.order.size
            }
        }.getOrNull()
    }
}

internal fun latency(samples: LongArray): Latency {
    require(samples.isNotEmpty() && samples.all { it >= 0 })
    val ordered = samples.sortedArray()
    val lower = ordered[(ordered.size - 1) / 2]
    val upper = ordered[ordered.size / 2]
    return Latency(lower + (upper - lower) / 2, ordered[(ordered.size * 95 - 1) / 100])
}

internal sealed interface Measurement {
    val device: ModelDevice

    data class Timed(
        val execution: Execution, val next: Latency, val rank: Latency
    ) : Measurement {
        override val device get() = execution.actual
    }

    data class Unavailable(override val device: ModelDevice, val reason: String) : Measurement
}

internal data class Benchmark(
    val model: ModelDetails,
    val results: List<Measurement> = emptyList(),
    val current: ModelDevice? = null,
    val completed: Int = 0
) {
    val width get() = minOf(16, model.length)
    val total get() = 2 * (WARMUP_RUNS + TIMED_RUNS)

    fun profile(key: String): DeviceProfile? {
        if (current != null || results.map { it.device } != devices) return null
        val ranked = results.filterIsInstance<Measurement.Timed>().filter {
            it.execution.actual == it.execution.preferred
        }.map { DeviceTiming(it.execution.backend, it.next, it.rank) }.filter { it.valid() }
            .sortedWith(compareBy({ it.next.median + it.rank.median }, { it.next.p95 + it.rank.p95 }))
        return if (ranked.isEmpty()) null else DeviceProfile(key, ranked)
    }

    companion object {
        val devices = listOf(ModelDevice.Cpu, ModelDevice.Gpu, ModelDevice.Npu)
    }
}

// Measure the synchronous service call including token IPC, projection work and
// output reduction. Never use the editor, any vocabulary text, or user history.
internal suspend fun Benchmark.measure(
    execution: Execution,
    infer: (LongArray, Int, IntArray) -> FloatArray,
    progress: (Benchmark) -> Unit
): Measurement.Timed {
    require(execution.actual == current)
    val next = LongArray(TIMED_RUNS)
    val rank = LongArray(TIMED_RUNS)
    val vocabulary = model.vocabulary
    val first = if (model.unified) 512 else 4
    val single = LongArray(width) { if (it == 0) 2L else first.toLong() + it % (vocabulary - first) }
    val batch = LongArray(width * 4) { index ->
        val column = index % width
        if (column < width - 1) single[column] else first.toLong() + (index / width) % (vocabulary - first)
    }
    val targets = IntArray(batch.size) { index ->
        when (index % width) {
            width - 2 -> batch[index + 1].toInt()
            width - 1 -> first + (index + 1) % (vocabulary - first)
            else -> 0
        }
    }
    val empty = IntArray(0)
    var count = 0
    suspend fun time(ids: LongArray, rows: Int, labels: IntArray, expected: Int): Long {
        currentCoroutineContext().ensureActive()
        val start = System.nanoTime()
        val output = infer(ids, rows, labels)
        val elapsed = System.nanoTime() - start
        check(output.size == expected && output.all { it.isFinite() })
        currentCoroutineContext().ensureActive()
        progress(copy(completed = ++count))
        return elapsed
    }
    // Interleave the two shapes so neither receives all the cold calls.
    for (index in -WARMUP_RUNS until TIMED_RUNS) {
        val predict = time(single, 1, empty, vocabulary)
        val score = time(batch, 4, targets, 4)
        if (index >= 0) {
            next[index] = predict
            rank[index] = score
        }
    }
    return Measurement.Timed(execution, latency(next), latency(rank))
}
