// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigLeaf
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigValueType
import ing.fuyaoskyrocket.keyboard.rime.update.WanxiangStatus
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
        assertTrue(gate.accepts(first, InputModel.Hybrid))
        assertTrue(gate.accepts(first, InputModel.Smart))
        assertFalse(gate.accepts(first, InputModel.Traditional))
        gate.invalidate()
        gate.invalidate()
        assertFalse(gate.accepts(first, InputModel.Hybrid))
        assertTrue(gate.accepts(gate.current, InputModel.Hybrid))
    }

    @Test fun oldLocalMeansHybridAndTraditionalRetainsItsOwnGrammarChoice() {
        assertEquals(InputModel.Hybrid, InputModel.decode("Local"))
        for (mode in InputModel.entries) assertEquals(mode, InputModel.decode(InputModel.encode(mode)))
        val traditional = InputMode(InputModel.Traditional, false)
        assertFalse(traditional.model.local)
        assertFalse(traditional.wanxiang)
        assertTrue(traditional.withWanxiang(true).wanxiang)
        assertFalse(traditional.withWanxiang(true).model.local)
        val hybrid = traditional.copy(model = InputModel.Hybrid)
        assertTrue(hybrid.model.local && hybrid.wanxiang)
        val smart = hybrid.withWanxiang(false)
        assertTrue(smart.model.local && !smart.wanxiang)
        assertEquals(hybrid, smart.withWanxiang(true))
        assertEquals(traditional, smart.copy(model = InputModel.Traditional))
    }

    @Test fun onlyManagedSchemesRedeployAndMissingFilesRequireExplicitConsent() {
        val smart = InputMode(InputModel.Smart, true)
        val hybrid = smart.withWanxiang(true)
        val traditional = smart.copy(model = InputModel.Traditional)
        val unmanaged = WanxiangStatus()
        assertEquals(ModeChange.Preference, hybrid.changeNeeded(unmanaged))
        val unloaded = WanxiangStatus(canToggle = true, configured = true, installed = false)
        assertEquals(ModeChange.Redeploy, smart.changeNeeded(unloaded))
        assertEquals(ModeChange.ModelRequired, hybrid.changeNeeded(unloaded))
        assertFalse(traditional.forInstalled(unloaded).wanxiang)
        val enabled = unloaded.copy(installed = true, enabled = true, compatible = false)
        assertTrue(traditional.forInstalled(enabled).wanxiang)
        assertEquals(ModeChange.Redeploy, smart.changeNeeded(enabled))
        assertEquals(ModeChange.Preference, hybrid.changeNeeded(enabled))
        val cached = enabled.copy(enabled = false, configured = false)
        assertEquals(ModeChange.Redeploy, hybrid.changeNeeded(cached))
        assertEquals(ModeChange.Preference, smart.changeNeeded(cached))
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
