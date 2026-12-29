// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime.update

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class WanxiangModelTest {
    @get:Rule val temp = TemporaryFolder()
    private val model = "test grammar"
    private val patch = "patch:\r\n  # \"grammar/language\": \"wanxiang-lts-zh-hans\"  # keep\r\n  menu/page_size: 7\r\n"
    private val active = patch.replace("  # \"grammar", "  \"grammar")
    private val installer = RimeConfigInstaller()

    private fun metadata(version: RimeReleaseVersion, content: String = model) = KeyboardPackage(
        1, "keyboard", version.toString(), MessageDigest.getInstance("SHA-256").digest(content.toByteArray()).toHexString(),
        "20261201", modelOptional = true, modelBytes = content.length.toLong()
    )

    private fun keyboard(vararg other: Pair<String, String>) = zipOfText(
        temp.newFolder().resolve("fuyaorime-keyboard-$V1.zip"),
        KeyboardPackage.MANIFEST to Json.encodeToString(metadata(V1)),
        WanxiangReceipt.PATCH to patch,
        "fuyao_rime.schema.yaml" to "schema: {}",
        "cn_dicts/fixture.txt" to "words", *other
    )

    private fun archive(grammar: String = model) = zipOfText(temp.newFolder().resolve("model.zip"),
        KeyboardPackage.MODEL to grammar, KeyboardPackage.MODEL_VERSION to "20261201")

    private fun commit(installation: RimeConfigInstaller.PreparedInstallation) {
        installation.recordVersion()
        installation.commit()
    }

    @Test
    fun localImportsWithoutModelHaveNoReleaseBaselineAndToggleWithoutReplacingDictionaries() {
        val root = temp.newFolder()
        val work = temp.newFolder()
        val pending = installer.prepare(keyboard(), root, work, V1, writeFuyaoMarker = false, useWanxiang = false)
        assertNull(WanxiangReceipt.read(root))
        commit(pending)
        assertNull(RimeConfigInstaller.readKeyboardVersion(root))
        val receipt = checkNotNull(WanxiangReceipt.read(root))
        assertFalse(receipt.status(root, "fuyao_rime", true).installed)
        assertFalse(root.resolve(KeyboardPackage.MODEL_VERSION).exists())
        val words = root.write("cn_dicts/fixture.txt", "personal change")
        val custom = root.resolve(WanxiangReceipt.PATCH)
        val bad = archive("test grammir")
        assertThrows(InvalidPackageException::class.java) {
            installer.prepare(null, root, work, V1, modelZip = bad, modelChange = receipt)
        }
        assertEquals(patch, custom.readText())
        commit(installer.prepare(null, root, work, V1, modelZip = archive(), modelChange = receipt))
        assertEquals(active, custom.readText())
        root.write("build/fuyao_rime.schema.yaml", "grammar:\n  collocation_max_length: 8\n  language: \"wanxiang-lts-zh-hans\"\n")
        val status = receipt.status(root, "double_pinyin", true)
        assertTrue(status.canToggle && status.enabled && status.installed && status.configured && status.local)
        assertFalse(status.compatible)
        assertEquals(model.length.toLong(), status.bytes)
        assertEquals(V1.toString(), status.releaseVersion)
        root.resolve(KeyboardPackage.MODEL).apply {
            writeText("test grammir")
            assertTrue(setLastModified(lastModified() + 2000))
        }
        val changed = receipt.status(root, "fuyao_rime", true)
        assertTrue(changed.configured)
        assertFalse(changed.installed)
        assertFalse(changed.enabled)
        root.resolve(KeyboardPackage.MODEL).writeText(model)
        commit(installer.prepare(null, root, work, V1, useWanxiang = false, modelChange = receipt))
        assertEquals(patch, custom.readText())
        assertEquals(model, root.resolve(KeyboardPackage.MODEL).readText())
        assertEquals("personal change", words.readText())
        assertEquals(receipt, WanxiangReceipt.read(root))
        assertNull(RimeConfigInstaller.readKeyboardVersion(root))
    }

    @Test
    fun optionalDeltaDoesNotRelabelOrEnableStaleGrammar() {
        val root = temp.newFolder()
        val work = temp.newFolder()
        commit(installer.prepare(keyboard(), root, work, V1, modelZip = archive()))
        val newer = metadata(V2, "replacement").copy(modelVersion = "20261210")
        val delta = zipOfText(temp.newFolder().resolve("delta.zip"),
            IncrementalReadme.FILE_NAME to "适用版本: $V1 -> $V2\n",
            KeyboardPackage.MANIFEST to Json.encodeToString(newer))
        commit(installer.prepare(delta, root, work, V2, useWanxiang = false))
        assertEquals(patch, root.resolve(WanxiangReceipt.PATCH).readText())
        val receipt = checkNotNull(WanxiangReceipt.read(root))
        val status = receipt.status(root, "fuyao_rime", false)
        assertEquals("20261201", status.installedVersion)
        assertEquals("20261210", status.version)
        assertTrue(status.compatible)
        assertFalse(status.installed)
        assertThrows(InvalidPackageException::class.java) {
            installer.prepare(null, root, work, V2, modelChange = receipt)
        }
        assertEquals(V2, RimeConfigInstaller.readKeyboardVersion(root))
    }

    @Test
    fun pairedZipOrderAndMergedDirectoryAreEquivalent() {
        val root = temp.newFolder()
        val work = temp.newFolder()
        val config = keyboard()
        val grammar = archive()
        for (pair in listOf(LocalPackageSource.pair(config, grammar), LocalPackageSource.pair(grammar, config))) {
            assertEquals(config, pair.file)
            assertEquals(grammar, pair.modelZip)
            commit(installer.prepare(pair.file, root, work, V1, modelZip = pair.modelZip))
            assertEquals(active, root.resolve(WanxiangReceipt.PATCH).readText())
        }
        val merged = keyboard(KeyboardPackage.MODEL to model, KeyboardPackage.MODEL_VERSION to "20261201")
        val other = temp.newFolder()
        commit(installer.prepare(merged, other, work, V1))
        assertEquals(active, other.resolve(WanxiangReceipt.PATCH).readText())
        assertEquals(model, other.resolve(KeyboardPackage.MODEL).readText())
        assertThrows(InvalidPackageException::class.java) { LocalPackageSource.pair(config, config) }
    }

    @Test
    fun standardEditionCanDisableItsBundledModelAndThirdPartyCannotInheritItsReceipt() {
        val root = temp.newFolder()
        val work = temp.newFolder()
        val zip = zipOfText(temp.newFolder().resolve("full.zip"),
            WanxiangReceipt.PATCH to active, KeyboardPackage.MODEL to model)
        commit(installer.prepare(zip, root, work, V1, useWanxiang = false))
        val receipt = checkNotNull(WanxiangReceipt.read(root))
        assertEquals(patch, root.resolve(WanxiangReceipt.PATCH).readText())
        commit(installer.prepare(null, root, work, V1, modelChange = receipt))
        assertEquals(active, root.resolve(WanxiangReceipt.PATCH).readText())
        assertEquals(V1, RimeConfigInstaller.readLocalVersion(root))
        val thirdParty = zipOfText(temp.newFolder().resolve("another.zip"),
            WanxiangReceipt.LOCAL to Json.encodeToString(receipt), WanxiangReceipt.PATCH to active)
        commit(installer.prepare(thirdParty, root, work, V2, writeFuyaoMarker = false, useWanxiang = false))
        assertNull(WanxiangReceipt.read(root))
        assertEquals(active, root.resolve(WanxiangReceipt.PATCH).readText())
    }

    @Test
    fun interruptedModelSwitchRestoresThePersonalPatchAndReceipt() {
        val root = temp.newFolder()
        val work = temp.newFolder()
        commit(installer.prepare(keyboard(), root, work, V1, writeFuyaoMarker = false, useWanxiang = false))
        val receipt = checkNotNull(WanxiangReceipt.read(root))
        installer.prepare(null, root, work, V1, modelChange = receipt, modelZip = archive())
        assertTrue(installer.recover(root, work))
        assertEquals(patch, root.resolve(WanxiangReceipt.PATCH).readText())
        assertFalse(root.resolve(KeyboardPackage.MODEL).exists())
        assertEquals(receipt, WanxiangReceipt.read(root))
        root.resolve(WanxiangReceipt.PATCH).writeText("patch:\n  grammar/language: third-party\n")
        assertThrows(InvalidPackageException::class.java) {
            installer.prepare(null, root, work, V1, modelChange = receipt, modelZip = archive())
        }
        assertEquals("patch:\n  grammar/language: third-party\n", root.resolve(WanxiangReceipt.PATCH).readText())
        assertFalse(root.resolve(KeyboardPackage.MODEL).exists())
    }

    @Test
    fun modelOnlyChangeValidatesThePinnedReleaseAndRollsBackOnFailedRedeploy() = runBlocking {
        val root = temp.newFolder()
        val work = temp.newFolder()
        val server = TestServer()
        server.start()
        try {
            val source = FuyaoRimeReleaseSource("owner", "repo", server.base, keyboardEdition = true)
            val store = object : LocalVersionStore {
                override fun get(sourceId: String) = null
                override fun set(sourceId: String, version: RimeReleaseVersion) = Unit
                override fun invalidate() = Unit
            }
            var deployed = true
            var acknowledged = 0
            val manager = RimeUpdateManager(this, root, work, store) { action ->
                action {
                    if (!deployed) {
                        deployed = true
                        throw IOException("Synthetic deployment failure")
                    }
                    val entry = if (WanxiangReceipt.grammarSetting(root) == true) "  language: wanxiang-lts-zh-hans" else ""
                    root.write("build/fuyao_rime.schema.yaml", "grammar:\n$entry\n")
                }
            }
            manager.installLocal(useWanxiang = false) { LocalPackageSource(keyboard()) }.join()
            val path = "/https://github.com/owner/repo/releases/download/v$V1/fuyaorime-model-$V1.zip"
            server.respond(path, 200, archive().readBytes())
            manager.setWanxiang(true, source) { acknowledged++ }.join()
            assertTrue(manager.state.value is UpdateState.Success)
            assertEquals(listOf("GET $path"), server.requests)
            deployed = false
            manager.setWanxiang(false, source) { acknowledged++ }.join()
            assertTrue(manager.state.value is UpdateState.Failed)
            assertEquals(active, root.resolve(WanxiangReceipt.PATCH).readText())
            assertEquals(1, acknowledged)
            manager.setWanxiang(false, source) { acknowledged++ }.join()
            assertEquals(false, WanxiangReceipt.deployed(root))
            manager.setWanxiang(true, source) { acknowledged++ }.join()
            assertEquals(3, acknowledged)
            assertEquals(listOf("GET $path"), server.requests)
        } finally {
            server.close()
        }
    }
}
