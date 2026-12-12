// SPDX-License-Identifier: MIT
package dev.example.consumer

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import ing.fuyaoskyrocket.alwave.compose.CapsuleSpectrum
import ing.fuyaoskyrocket.alwave.core.SpectrumAnalyzer
import ing.fuyaoskyrocket.alwave.view.CapsuleSpectrumView

fun viewExample(context: Context) = CapsuleSpectrumView(context).apply {
    bandCount = 12
    update(FloatArray(12) { it / 12f })
}

@Composable
fun Spectrum(modifier: Modifier, targets: FloatArray) {
    CapsuleSpectrum(modifier, bandCount = targets.size) { update(targets) }
}

fun analyzeFileBlock(analyzer: SpectrumAnalyzer, pcm: ShortArray, count: Int): FloatArray {
    analyzer.pushSamples(pcm, 0, count)
    return analyzer.step(count.toDouble() / analyzer.sampleRate)
}
