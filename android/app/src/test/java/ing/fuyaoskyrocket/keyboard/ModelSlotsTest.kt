// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.lm.ModelChoice
import ing.fuyaoskyrocket.keyboard.lm.ModelSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModelSlotsTest {
    private val active = File("regular/model-1")
    private val previous = File("regular/model-2")
    private val debug = File("debug/model-3")
    private val debugPrevious = File("debug/model-4")
    private val choices = listOf(active, previous, debug, debugPrevious).associateWith { dir ->
        ModelChoice(dir.name.last().toString().repeat(64), "1.0.0", dir.parent == "debug", 1)
    }
    private val models = ModelSlots(listOf(active, previous), listOf(debug, debugPrevious), choices::get)

    @Test fun followAndPinResolveIndependentlyOfVersionLabels() {
        assertEquals(listOf(active, previous), models.selected(""))
        assertEquals(listOf(previous), models.selected(choices.getValue(previous).id))
        assertEquals(listOf(debug), models.selected(choices.getValue(debug).id))
        assertEquals(4, models.choices.size)
        assertTrue(models.selected("0".repeat(64)).isEmpty())
        assertTrue(models.selected("../../other").isEmpty())
    }

    @Test fun debugImportsNeverRotateRegularModels() {
        val stage = File("debug/model-5")
        val choice = ModelChoice("5".repeat(64), "1.0.0-preview.1", true, 600)
        val next = models.installing(stage, choice)
        assertEquals(listOf(stage, debug), next)
        val updated = ModelSlots(models.regular, next, (choices + (stage to choice))::get)
        assertEquals(listOf(active, previous), updated.selected(""))
        assertEquals(listOf(previous), updated.selected(choices.getValue(previous).id))
        assertTrue(updated.selected(choices.getValue(debugPrevious).id).isEmpty())
        assertEquals(next, ModelSlots(emptyList(), next, choices::get).selected(""))
    }

    @Test fun reimportKeepsDistinctRollback() {
        val stage = File("regular/model-6")
        assertEquals(listOf(stage, previous), models.installing(stage, choices.getValue(active)))
        assertEquals(listOf(stage, active), models.installing(stage, choices.getValue(previous)))
        val duplicates = ModelSlots(listOf(active, active), emptyList(), choices::get)
        assertEquals(listOf(choices.getValue(active)), duplicates.choices)
    }

    @Test fun reviewedPreviewPinsByDigestAcrossLegacyBetaAndReleaseSlots() {
        val pre1 = choices.getValue(active).copy(version = "7.0.0-preview.1")
        val pre2 = choices.getValue(debug).copy(version = "7.0.0-preview.2", debug = false, step = 1000, preview = true)
        val old = choices + mapOf(active to pre1, debug to pre2)
        val beta = ModelSlots(listOf(active, previous), listOf(debug), old::get)
        assertEquals(listOf(debug), beta.selected(pre2.id))
        val incoming = File("regular/model-6")
        val next = beta.installing(incoming, pre2)
        assertEquals(listOf(incoming, previous), next)
        val updated = old + (incoming to pre2)
        for (debugSlots in listOf(emptyList(), listOf(debug))) {
            val installed = ModelSlots(next, debugSlots, updated::get)
            assertEquals(next, installed.selected(""))
            assertEquals(listOf(incoming), installed.selected(pre2.id))
            assertEquals(1, installed.choices.count { it.id == pre2.id })
            assertEquals(listOf(previous), installed.selected(choices.getValue(previous).id))
        }
    }
}
