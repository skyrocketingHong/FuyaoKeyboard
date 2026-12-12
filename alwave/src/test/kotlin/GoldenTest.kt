package ing.fuyaoskyrocket.alwave

import ing.fuyaoskyrocket.alwave.core.SpectrumAnalyzer
import kotlinx.serialization.json.*
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class GoldenTest {
    @Test fun swiftReference() {
        for (signal in listOf("log_chirp", "pink_noise", "short_pulse")) {
            for (n in listOf(6, 36)) {
                val name = "${signal}_${n}bands"
                val json = javaClass.getResourceAsStream("/golden-vectors/$name.json")!!
                    .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
                assertEquals(n, json.getValue("bandCount").jsonPrimitive.int)
                val analyzer = SpectrumAnalyzer(n, json.getValue("sampleRate").jsonPrimitive.int)
                val dt = json.getValue("dt").jsonPrimitive.double
                val frames = json.getValue("steps").jsonArray
                assertEquals(60, frames.size)
                var error = 0.0
                frames.forEachIndexed { index, frame ->
                    val data = frame.jsonObject
                    assertEquals(index, data.getValue("stepIndex").jsonPrimitive.int)
                    val pcm = data.getValue("pcm").jsonArray
                    assertEquals(800, pcm.size)
                    analyzer.pushSamples(FloatArray(pcm.size) { pcm[it].jsonPrimitive.float })
                    val out = analyzer.step(dt)
                    val expected = data.getValue("output").jsonArray
                    assertEquals(n, expected.size)
                    for (b in out.indices) error = maxOf(error, abs(out[b] - expected[b].jsonPrimitive.double))
                }
                println("$name maxAbs=$error")
                assertTrue(name, error < 1e-5)
            }
        }
    }
}
