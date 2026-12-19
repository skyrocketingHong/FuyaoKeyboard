// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val WARMUP_RUNS = 3
internal const val TIMED_RUNS = 20

internal data class Latency(val median: Long, val p95: Long) {
    val display get() = "${milliseconds(median)} / ${milliseconds(p95)}"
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
    val single = LongArray(width) { if (it == 0) 2L else 4L + it % (vocabulary - 4) }
    val batch = LongArray(width * 4) { index ->
        val column = index % width
        if (column < width - 1) single[column] else 4L + (index / width) % (vocabulary - 4)
    }
    val targets = IntArray(batch.size) { index ->
        when (index % width) {
            width - 2 -> batch[index + 1].toInt()
            width - 1 -> 4 + (index + 1) % (vocabulary - 4)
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
