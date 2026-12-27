// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigLeaf
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigValueType
import org.junit.Assert.*
import org.junit.Test

class ModelPolicyTest {
    @Test fun firstCommitCanRequestPredictionBeforeLanguageIsKnownButCannotLearn() {
        val editor = ModelEditor { error("Checking the binding must not read the editor") }
        editor.bind(true)
        val commit = RimeEvent.CommitStringEvent.Data("我", -1, true, modelEditor = editor)
        val previous = TextModels.status.value
        try {
            TextModels.status.value = ModelStatus()
            assertSame(editor, commit.boundEditor)
            assertNull(commit.learningTicket)

            val details = ModelDetails(6, 384, 256, 8192, true, 10L, "test",
                devices = mapOf(ModelDevice.Cpu to ModelVariant(10L, "test")))
            TextModels.status.value = ModelStatus(details)
            assertSame(editor, commit.boundEditor)
            assertEquals(commit.bindingTicket, commit.learningTicket)
            val stale = commit.copy(bindingTicket = commit.bindingTicket - 1)
            assertNull(stale.boundEditor)
            assertNull(stale.learningTicket)
            editor.invalidate()
            assertNull(commit.boundEditor)
            assertNull(commit.learningTicket)
        } finally {
            TextModels.status.value = previous
        }
    }

    @Test fun lateResultsAndQueuedLearningNeverSurviveAToggle() {
        val gate = ModelGate()
        val first = gate.current
        assertTrue(gate.accepts(first, InputModel.Local))
        assertFalse(gate.accepts(first, InputModel.Traditional))
        gate.invalidate()
        gate.invalidate()
        assertFalse(gate.accepts(first, InputModel.Local))
        assertTrue(gate.accepts(gate.current, InputModel.Local))
    }

    private fun support(id: String, dictionary: String, vararg extra: Pair<String, String>) =
        SchemaSupport.detect(id, listOf("/schema/schema_id" to id, "/translator/dictionary" to dictionary,
            "/engine/translators/@1" to "script_translator", *extra)
            .map { (key, value) -> RimeConfigLeaf(key, RimeConfigValueType.STRING, value) })

    @Test fun usesDeployedTranslatorAndAlgebraNotTheKeyboardLayout() {
        for ((id, dict) in listOf("fuyao_rime" to "fuyao_rime.custom", "rime_ice" to "rime_ice", "wanxiang" to "wanxiang")) {
            assertEquals(SchemaSupport.FullPinyin, support(id, dict, "/speller/algebra/@0" to "derive/^l/n/"))
            assertEquals(SchemaSupport.Text, support(id, dict, "/speller/algebra/@0" to "xform/ang/g/"))
            assertEquals(SchemaSupport.Text, support(id, dict, "/speller/alphabet" to "123456789"))
            assertEquals(SchemaSupport.Text, support(id, dict, "/translator/prism" to "double_pinyin"))
            assertEquals(SchemaSupport.Text, support(id, "custom"))
        }
        for (id in listOf("double_pinyin_flypy", "t9", "wubi86", "cangjie5", "other")) {
            assertEquals(SchemaSupport.Text, support(id, "fuyao_rime"))
        }
        assertEquals(SchemaSupport.Native, support("other", ""))
        assertEquals(SchemaSupport.Native, SchemaSupport.detect("fuyao_rime", null))
    }
}
