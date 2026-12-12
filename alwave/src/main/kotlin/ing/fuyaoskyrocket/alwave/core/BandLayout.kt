// SPDX-License-Identifier: MIT
package ing.fuyaoskyrocket.alwave.core

import kotlin.math.*

internal object TuningProfile {
    val baseEdges = doubleArrayOf(20.0, 81.0, 170.0, 527.0, 1500.0, 4500.0, 10000.0)
    val gains = doubleArrayOf(.706, .706, .433, .433, .339, .300)
    val exponents = doubleArrayOf(1.15, .85, .75, .85, .70, .75)
    val punch = doubleArrayOf(3.45, 2.07, 3.45, 11.5, 1.38, 1.38)
    val referenceKernel = doubleArrayOf(.5, .3, .2)
    val windowCalibration = doubleArrayOf(1.828, 1.765, 1.324, 1.351, 1.369, 1.424)
    const val punchBase = 1.05
    const val gateLow = .35
    const val slowTau = .8
    const val deadbandLow = .01
    const val deadbandHigh = .06
    const val multiBandLowEdge = 40.0
    const val subBandTrim = .85
}

internal class BandLayout(val count: Int, rate: Int) {
    private val base = TuningProfile.baseEdges.copyOf().apply { this[6] = min(last(), rate / 2.0) }
    private val resolution = rate.toDouble() / N
    val edges = DoubleArray(count + 1)
    private val parent = IntArray(count)
    private val coarse = DoubleArray(6)
    private val coarseIndex = IntArray(N / 2)
    private val weight = DoubleArray(N / 2)
    private val starts = IntArray(count + 1)
    private val factors = DoubleArray(count)
    private val anchors = DoubleArray(6) { log2(sqrt(base[it] * base[it + 1])) }

    private fun bin(hz: Double) = ceil(hz / resolution - 1e-9).toInt()

    init {
        val low = base.copyOf()
        if (count > 6) {
            low[0] = TuningProfile.multiBandLowEdge
            repeat(8) {
                val width = log2(base[6] / low[0]) / count
                low[0] = (base[1] / 2.0.pow(width)).coerceIn(TuningProfile.multiBandLowEdge, 60.0)
            }
        }
        val available = IntArray(6) { bin(base[it + 1]) - bin(low[it]) }
        // At 16 kHz even 60..81 Hz spans several bins. Keep the kick in bar one.
        val capacity = available.copyOf().apply { if (rate < 20000) this[0] = 1 }
        val octave = DoubleArray(6) { log2(base[it + 1] / low[it]) }
        val total = octave.sum()
        val ideal = DoubleArray(6) { count * octave[it] / total }
        val allocation = IntArray(6) { ideal[it].toInt().coerceIn(1, capacity[it]) }
        val carry = DoubleArray(6) { ideal[it] % 1 }
        var delta = count - allocation.sum()
        while (delta != 0) {
            val direction = delta.sign
            val best = allocation.indices.filter {
                if (delta > 0) allocation[it] < capacity[it] else allocation[it] > 1
            }.maxBy { carry[it] * direction }
            allocation[best] += direction
            carry[best] -= direction
            delta -= direction
        }
        var index = 0
        for (p in 0..5) {
            val n = allocation[p]
            val hi = base[p + 1]
            var boundary = bin(low[p])
            for (j in 0 until n) {
                if (j > 0) {
                    val hz = low[p] * (hi / low[p]).pow(j.toDouble() / n)
                    boundary = bin(hz).coerceIn(boundary + 1, bin(hi) - (n - j))
                }
                edges[index] = if (j == 0) low[p] else boundary * resolution
                parent[index++] = p
            }
        }
        edges[count] = base.last()
        for (i in starts.indices) starts[i] = bin(edges[i])
        val scale = 2 * sqrt(8.0 / 3)
        for (i in parent.indices) {
            val p = parent[i]
            val whole = edges[i] == base[p] && edges[i + 1] == base[p + 1]
            val density = available[p].toDouble() / (starts[i + 1] - starts[i])
            factors[i] = scale / TuningProfile.windowCalibration[p] *
                if (whole) -1.0 else density * TuningProfile.subBandTrim
        }
        // The reference coarse pass weights an out-of-band bin by the PREVIOUS width,
        // even when that bin advances the band. Sub-bands instead use half-open intervals.
        var p = 0
        for (k in weight.indices) {
            val hz = k * resolution
            val lo = base[p]
            val hi = base[p + 1]
            weight[k] = if (hz < lo || hz > hi) {
                while (p < 5 && hz >= base[p + 1]) p++
                1.0 / (hi - lo)
            } else 1.0
            coarseIndex[k] = p
        }
    }

    fun collect(mags: FloatArray, out: DoubleArray) {
        coarse.fill(0.0)
        for (k in mags.indices) coarse[coarseIndex[k]] += mags[k] * weight[k]
        for (i in parent.indices) {
            if (factors[i] < 0) {
                out[i] = -factors[i] * coarse[parent[i]]
            } else {
                var sum = 0.0
                for (k in starts[i] until starts[i + 1]) sum += mags[k]
                out[i] = factors[i] * sum
            }
        }
    }

    fun calibrate(values: DoubleArray) = DoubleArray(count) { i ->
        val x = log2(sqrt(edges[i] * edges[i + 1]))
        val j = anchors.indexOfFirst { it > x }
        when (j) {
            -1 -> values.last()
            0 -> values.first()
            else -> {
                val t = (x - anchors[j - 1]) / (anchors[j] - anchors[j - 1])
                values[j - 1] + (values[j] - values[j - 1]) * t * t * (3 - 2 * t)
            }
        }
    }
}
