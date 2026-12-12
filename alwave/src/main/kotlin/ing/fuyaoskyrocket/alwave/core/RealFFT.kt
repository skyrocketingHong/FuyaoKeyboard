// SPDX-License-Identifier: MIT
package ing.fuyaoskyrocket.alwave.core

import kotlin.math.*

internal const val N = 2048

internal class CircularBuffer {
    val data = FloatArray(N)
    var head = 0
        private set

    inline fun push(size: Int, offset: Int, length: Int, sample: (Int) -> Float) {
        require(length in 0..size && offset in 0..size - length)
        for (i in offset + max(0, length - N) until offset + length) {
            val x = sample(i)
            data[head] = if (x.isFinite()) x.coerceIn(-1f, 1f) else 0f
            head = (head + 1) and (N - 1)
        }
    }

    fun clear() {
        data.fill(0f)
        head = 0
    }
}

internal class RealFFT {
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val magnitudes = FloatArray(N / 2)

    fun transform(pcm: CircularBuffer): FloatArray {
        for (i in 0 until N) {
            re[reverse[i]] = pcm.data[(pcm.head + i) and (N - 1)] * hann[i]
        }
        im.fill(0f)
        var half = 1
        while (half < N) {
            val stride = N / (2 * half)
            for (j in 0 until half) {
                val wr = cosine[j * stride]
                val wi = sine[j * stride]
                var i = j
                while (i < N) {
                    val k = i + half
                    val tr = wr * re[k] - wi * im[k]
                    val ti = wr * im[k] + wi * re[k]
                    re[k] = re[i] - tr
                    im[k] = im[i] - ti
                    re[i] += tr
                    im[i] += ti
                    i += 2 * half
                }
            }
            half *= 2
        }
        // vDSP packs Nyquist into the imaginary part of DC.
        im[0] = re[N / 2]
        for (i in magnitudes.indices) {
            val r = re[i].toDouble()
            val j = im[i].toDouble()
            magnitudes[i] = sqrt(r * r + j * j).toFloat() * (4f / N)
        }
        return magnitudes
    }

    fun clear() {
        re.fill(0f)
        im.fill(0f)
        magnitudes.fill(0f)
    }

    private companion object {
        val hann = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
        val reverse = IntArray(N) { Integer.reverse(it) ushr (32 - Integer.numberOfTrailingZeros(N)) }
        val cosine = FloatArray(N / 2) { cos(-2 * PI * it / N).toFloat() }
        val sine = FloatArray(N / 2) { sin(-2 * PI * it / N).toFloat() }
    }
}
