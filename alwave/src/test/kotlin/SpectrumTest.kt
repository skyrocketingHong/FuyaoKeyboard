package ing.fuyaoskyrocket.alwave

import ing.fuyaoskyrocket.alwave.core.*
import ing.fuyaoskyrocket.alwave.physics.*
import ing.fuyaoskyrocket.alwave.geometry.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class SpectrumTest {
    @Test fun sineAndPackedNyquist() {
        val buffer = CircularBuffer()
        buffer.push(N, 0, N) { sin(2 * PI * 50 * it / N).toFloat() }
        val fft = RealFFT()
        val mags = fft.transform(buffer)
        assertEquals(50, mags.indices.maxBy { mags[it] })
        assertEquals(1f, mags[50], .0001f)
        buffer.push(N, 0, N) { if (it % 2 == 0) 1f else 0f }
        assertEquals(sqrt(2f), fft.transform(buffer)[0], .0001f)
    }

    @Test fun layouts() {
        for (rate in listOf(16000, 44100, 48000)) for (n in 6..36) {
            val edges = BandLayout(n, rate).edges
            assertTrue(edges.last() <= rate / 2)
            assertEquals(n + 1, edges.size)
            assertEquals(81.0, edges[1], .001)
            for (i in 0 until n) assertTrue(ceil(edges[i] * N / rate) < ceil(edges[i+1] * N / rate))
            val analyzer = SpectrumAnalyzer(n, rate)
            analyzer.pushSamples(FloatArray(N) { (.1 * (sin(it * 140 * PI / rate) + sin(it * 6000 * PI / rate))).toFloat() })
            val energy = analyzer.step(.02)
            assertTrue(energy.all { it in 0f..1f })
            assertTrue(energy.first() > .1f && energy.takeLast(n/2).max() > .1f)
        }
        assertEquals(52.0, BandLayout(12, 48000).edges[0], 1.0)
        assertEquals(listOf(6, 6, 7, 8, 36), listOf(0f, 195f, 196f, 224f, 5000f).map {
            SpectrumAnalyzer.recommendedBandCount(it)
        })
    }

    @Test fun wrapChunksResetAndInvalidData() {
        val samples = ShortArray(5000) { (sin(.01 * it) * 700).toInt().toShort() }
        val a = SpectrumAnalyzer()
        val b = SpectrumAnalyzer()
        for (i in samples.indices step 113) a.pushSamples(samples, i, min(113, samples.size - i))
        b.pushSamples(FloatArray(samples.size) { samples[it] / 32768f }, samples.size - N, N)
        assertArrayEquals(a.step(.02), b.step(.02), 0f)
        a.reset()
        a.pushSamples(floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY))
        a.pushSamples(ShortArray(0))
        assertTrue(a.step(Double.NaN).all { it == 0f })
        assertThrows(IllegalArgumentException::class.java) { a.pushSamples(samples, 9, Int.MAX_VALUE) }
        assertThrows(IllegalArgumentException::class.java) { a.step(.02, FloatArray(1)) }
        a.pushSamples(FloatArray(N) { if (it == 1024) 1f else 0f })
        assertTrue(a.step(.02).max() > 0f)
    }

    @Test fun tuning() {
        val a = SpectrumAnalyzer()
        fun peak(gain: Double, gate: Double): Float {
            a.reset()
            a.inputGain = gain
            a.noiseGateScale = gate
            a.pushSamples(FloatArray(N) { (.008 * sin(2 * PI * 1000 * it / 48000)).toFloat() })
            return a.step(.016).max()
        }
        assertEquals(0f, peak(0.0, 1.0))
        assertTrue(peak(2.0, 1.0) > peak(1.0, 1.0))
        assertTrue(peak(1.0, 0.0) > peak(1.0, 10.0))
    }

    @Test fun springs() {
        for (fps in listOf(60, 90, 120)) for (z in listOf(.83, 1.0, 1.5)) {
            val f = CapsuleSpringFollower()
            val spring = CapsuleSpring(damping = z)
            f.update(FloatArray(6) { 1f })
            f.step(10.0, spring)
            assertTrue(f[0] in .01..0.8)
            f.update(FloatArray(6))
            val previous = f[0]
            f.step(.0001, spring)
            assertTrue(f[0] > previous)
            f.update(FloatArray(6) { 1f })
            var peak = 0.0
            repeat(fps * 2) {
                f.step(1.0 / fps, spring)
                peak = max(peak, f[0])
            }
            assertEquals(1.0, f[0], .00001)
            assertEquals(z < 1, peak > 1.0)
            repeat(fps * 2) { f.step(1.0 / fps, CapsuleSpring(.60, 1.0), paused = true) }
            assertEquals(0.0, f[0], .0001)
            assertTrue(f.step(.01, spring))
            f.reset()
            assertFalse(f.step(.01, spring))
        }
    }

    @Test fun geometry() {
        for (w in listOf(0, 1, 16, 300)) {
            val m = CapsuleMetrics(w, 100, 6, 1f, CapsuleStyle())
            assertTrue(m.first - m.barWidth(1f) * .5f >= -.00001f)
            assertEquals(w.toFloat(), 2 * m.first + 5 * m.stride, .001f)
            assertEquals(m.base, m.barHeight(0f))
            assertEquals(90f, m.barHeight(1f), .0001f)
        }
    }
}
