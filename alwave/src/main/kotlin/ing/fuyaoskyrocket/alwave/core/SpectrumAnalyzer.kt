// SPDX-License-Identifier: MIT
package ing.fuyaoskyrocket.alwave.core

import kotlin.math.*

/**
 * Single-threaded mono PCM analyzer. Use one instance per stream, 6..36 bands and
 * 16..48 kHz. Push contiguous chunks and step once per analysis interval. The latest
 * 2048 samples are Hann-windowed, with leading zeroes until the first window fills.
 * No Android context or native resources. Call [reset] on discontinuity or stop.
 */
class SpectrumAnalyzer(val bandCount: Int = 6, val sampleRate: Int = 48000) {
    init {
        require(bandCount in 6..36 && sampleRate in 16000..48000)
    }

    /** Non-negative visual gain applied before compression. Does not alter input. */
    var inputGain = 1.0
        set(value) { field = value.validGain() }
    /** Onset boost multiplier. Zero disables emphasis. */
    var reactivity = 1.0
        set(value) { field = value.validGain() }
    /** Soft deadband multiplier. Larger values suppress small changes. */
    var noiseGateScale = 1.0
        set(value) { field = value.validGain() }

    /** Time spent in the most recent windowed FFT, in nanoseconds. */
    var lastFftNanos = 0L
        private set

    private fun Double.validGain() = if (isFinite()) coerceIn(0.0, 1e6) else 1.0
    private val pcm = CircularBuffer()
    private val fft = RealFFT()
    private val layout = BandLayout(bandCount, sampleRate)
    private val chain = SpectrumChain(layout)
    private val energy = DoubleArray(bandCount)

    /** Copies normalized [-1,1] floats, replacing non-finite samples with silence. */
    fun pushSamples(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset) =
        pcm.push(samples.size, offset, length) { samples[it] }

    /** Copies signed PCM16. Offset and length count samples, not bytes. */
    fun pushSamples(samples: ShortArray, offset: Int = 0, length: Int = samples.size - offset) =
        pcm.push(samples.size, offset, length) { samples[it] / 32768f }

    /** Advance by [deltaTime] seconds. Returns a new caller-owned array of [0,1] values. */
    fun step(deltaTime: Double) = FloatArray(bandCount).also { step(deltaTime, it) }

    /** Allocation-free step in seconds. Writes the first [bandCount] values of [out]. */
    fun step(deltaTime: Double, out: FloatArray) {
        require(out.size >= bandCount)
        val start = System.nanoTime()
        val mags = fft.transform(pcm)
        lastFftNanos = System.nanoTime() - start
        layout.collect(mags, energy)
        chain.step(energy, deltaTime, inputGain, reactivity, noiseGateScale, out)
    }

    /** Wipes PCM, scratch buffers and envelope history, retaining tuning. */
    fun reset() {
        pcm.clear()
        fft.clear()
        energy.fill(0.0)
        chain.reset()
        lastFftNanos = 0
    }

    companion object {
        /** Six bars through 168 dp, then one per full 28 dp up to 36. */
        fun recommendedBandCount(widthDp: Float) = (widthDp / 28f).toInt().coerceIn(6, 36)
    }
}

private class SpectrumChain(layout: BandLayout) {
    private val gain = layout.calibrate(TuningProfile.gains)
    private val exponent = layout.calibrate(TuningProfile.exponents)
    private val punch = layout.calibrate(TuningProfile.punch)
    private val history = Array(3) { DoubleArray(layout.count) }
    private val slow = DoubleArray(layout.count)

    fun step(energy: DoubleArray, dt: Double, input: Double, attack: Double, noise: Double, out: FloatArray) =
        with(TuningProfile) {
            val seconds = if (dt.isFinite()) dt.coerceIn(.001, .2) else .001
            val alpha = 1 - exp(-seconds / slowTau)
            val low = deadbandLow * noise
            val high = deadbandHigh * noise
            for (i in energy.indices) {
                val value = (energy[i] * input * gain[i]).pow(exponent[i]).coerceIn(0.0, 1.0)
                slow[i] += (value - slow[i]) * alpha
                var reference = 0.0
                for (k in history.indices) reference += referenceKernel[k] * history[k][i]
                val rise = max(0.0, value - reference)
                val gate = (1 - slow[i] / gateLow).coerceIn(0.0, 1.0)
                val shape = if (high > low) ((rise - low) / (high - low)).coerceIn(0.0, 1.0) else 1.0
                val boost = (this@SpectrumChain.punch[i] * gate + punchBase) * attack
                out[i] = min(1.0, value + boost * rise * shape).toFloat()
                history[2][i] = history[1][i]
                history[1][i] = history[0][i]
                history[0][i] = value
            }
        }

    fun reset() {
        history.forEach { it.fill(0.0) }
        slow.fill(0.0)
    }
}
