// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.lm.*
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelImportTest {
    @get:Rule val temp = TemporaryFolder()

    private fun archive(descriptor: String) = temp.newFile().apply {
        ZipOutputStream(outputStream()).use { zip ->
            for ((name, value) in mapOf("manifest.json" to descriptor, "vocabulary.json" to "[]", "unused" to "x")) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.encodeToByteArray())
                zip.closeEntry()
            }
        }
    }

    @Test fun distinguishInvalidJsonUnsupportedRuntimeAndBetaOnlyBeforeLoadingWeights() {
        val manifest = """{"format":6,"opset":18,"input":"test","output":"test","active_vocab":16384,
            "modelVersion":"7.0.0-preview.2","runtime":"unsupported","ranker":"v61","maxCandidates":16,
            "architecture":{"vocab_size":16384,"context_length":256,"layers":6,"width":512},
            "parameters":29109232,"files":{},"debugOnly":true,"sourceJob":"test","sourceStep":1}"""
        fun problem(text: String, beta: Boolean) = assertThrows(ModelImportFailure::class.java) {
            importStep(ImportProblem.Damaged) { extractModel(archive(text), temp.newFolder(), allowDebug = beta) }
        }.problem
        assertEquals(ImportProblem.Damaged, problem("{", false))
        assertEquals(ImportProblem.BetaRequired, problem(manifest, false))
        assertEquals(ImportProblem.Incompatible, problem(manifest, true))
    }

    @Test fun preserveTrialAccessAndCancellationAcrossNestedStages() {
        val trial = assertThrows(ModelImportFailure::class.java) {
            importStep(ImportProblem.Damaged) {
                importStep(ImportProblem.Trial) { throw IOException("private") }
            }
        }
        assertEquals(ImportProblem.Trial, trial.problem)
        assertFalse(trial.message.orEmpty().contains("private"))
        assertEquals(ImportProblem.Access, assertThrows(ModelImportFailure::class.java) {
            importStep(ImportProblem.Damaged) { throw IOException() }
        }.problem)
        assertThrows(CancellationException::class.java) {
            importStep(ImportProblem.Damaged) { throw CancellationException() }
        }
    }

    /** Use explicitly supplied trusted Android exports only. No device, editor or inference service. */
    @Test fun realV7PackagesRespectReleaseAndBetaBoundaries() {
        val regular = System.getenv("FUYAO_TEST_V7_PREVIEW")
        val debug = System.getenv("FUYAO_TEST_V7_DEBUG")
        assumeTrue(regular != null || debug != null)
        val one = File(checkNotNull(regular))
        val two = File(checkNotNull(debug))
        fun read(zip: File, beta: Boolean, version: String, preview: Boolean): File {
            val stage = temp.newFolder()
            extractModel(zip, stage, allowDebug = beta)
            val choice = ModelPackage.describe(stage, allowDebug = beta)
            assertFalse(choice.debug)
            assertEquals(preview, choice.preview)
            assertEquals(version, choice.version)
            val pack = runBlocking { ModelPackage.read(stage, allowDebug = beta) }
            assertEquals(choice.id, pack.details.sha256)
            assertEquals(version, pack.details.modelVersion)
            assertTrue(pack.codec?.paths?.enhanced == true)
            return stage
        }
        read(one, false, "7.0.0-preview.1", false).deleteRecursively()
        read(one, true, "7.0.0-preview.1", false).deleteRecursively()
        read(two, false, "7.0.0-preview.2", true).deleteRecursively()
        val stage = read(two, true, "7.0.0-preview.2", true)
        // Reopen the same files with the stricter setting used by Release and backup restore.
        val reopened = runBlocking { ModelPackage.read(stage, allowDebug = false) }
        assertEquals("7.0.0-preview.2", reopened.details.modelVersion)
        val raw = stage.resolve("manifest.json").readText()
        val changed = raw + " "
        assertEquals(ImportProblem.BetaRequired, assertThrows(ModelImportFailure::class.java) {
            extractModel(archive(changed), temp.newFolder(), allowDebug = false)
        }.problem)
        stage.resolve("manifest.json").writeText(changed)
        assertTrue(ModelPackage.describe(stage, allowDebug = true).debug)
        assertEquals(ImportProblem.BetaRequired, assertThrows(ModelImportFailure::class.java) {
            ModelPackage.describe(stage, allowDebug = false)
        }.problem)
        assertEquals(ImportProblem.BetaRequired, assertThrows(ModelImportFailure::class.java) {
            runBlocking { ModelPackage.read(stage, allowDebug = false) }
        }.problem)
        stage.resolve("manifest.json").writeText(raw)
        RandomAccessFile(stage.resolve("search.bin"), "rw").use { file ->
            val first = file.read()
            file.seek(0)
            file.write(first xor 1)
        }
        assertEquals(ImportProblem.Damaged, assertThrows(ModelImportFailure::class.java) {
            importStep(ImportProblem.Damaged) { runBlocking { ModelPackage.read(stage, allowDebug = false) } }
        }.problem)
    }
}
