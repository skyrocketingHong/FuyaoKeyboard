// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime.update

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class KeyboardPackageTest {
    @get:Rule val temp = TemporaryFolder()
    private val model = "synthetic grammar"
    private val sha = MessageDigest.getInstance("SHA-256").digest(model.toByteArray()).toHexString()
    private val smart = "    - lua_filter@*fuyao_smart\n"
    private val fullPatch = "patch:\n  \"engine/filters/+\":\n    - lua_filter@*fuyao_radical\n$smart"
    private fun manifest(version: RimeReleaseVersion) =
        """{"format":1,"variant":"keyboard","version":"$version","modelSha256":"$sha","modelVersion":"20261201"}"""
    private fun keyboard(version: RimeReleaseVersion, vararg pairs: Pair<String, String>) = zipOfText(
        File(temp.newFolder(), "fuyaorime-keyboard-$version.zip"),
        KeyboardPackage.MANIFEST to manifest(version), *pairs
    )

    @Test
    fun previousSourceDefaultsToFullAndKeyboardUsesIndependentBase() {
        val config = Json.decodeFromString<ReleaseSourceConfig>(
            """{"owner":"skyrocketingHong","repo":"FuyaoRime","assetPattern":""}"""
        )
        assertFalse(config.keyboardEdition)
        assertEquals(FuyaoRimeReleaseSource.ID, config.source(null).id)
        assertEquals(FuyaoRimeReleaseSource.KEYBOARD_ID, config.copy(keyboardEdition = true).source(null).id)
        assertEquals(V2_REVISED, LocalPackageSource(File("fuyaorime-keyboard-$V2_REVISED.zip")).target)
    }

    @Test
    fun editionSwitchKeepsPatchesAndCanRollBackBeforeDeploy() {
        val dir = temp.newFolder()
        val work = temp.newFolder()
        val installer = RimeConfigInstaller()
        val personal = dir.write("default.custom.yaml", "patch:\n  menu/page_size: 8\n")
        val db = dir.write("fuyao_rime.userdb/current", "private")
        val patch = dir.write("fuyao_rime.custom.yaml", fullPatch + "  menu/page_size: 7\n")
        val marker = dir.write(RimeConfigInstaller.VERSION_MARKER_FILE, V1.toString())
        val old = dir.write(KeyboardPackage.MODEL, "previous")
        val keyboard = keyboard(V2, "default.custom.yaml" to "patch: {}",
            "fuyao_rime.custom.yaml" to fullPatch.removeSuffix(smart), "fuyao_rime.userdb/current" to "ignore")
        val modelZip = zipOfText(File(temp.root, "model.zip"),
            KeyboardPackage.MODEL to model, KeyboardPackage.MODEL_VERSION to "20261201\n")
        val pending = installer.prepare(keyboard, dir, work, V2, modelZip = modelZip)
        assertEquals(model, old.readText())
        assertFalse(marker.exists())
        assertNull(RimeConfigInstaller.readKeyboardVersion(dir))
        pending.recordVersion()
        assertEquals(V2, RimeConfigInstaller.readKeyboardVersion(dir))
        assertEquals("private", db.readText())
        assertEquals("patch:\n  menu/page_size: 8\n", personal.readText())
        assertEquals(fullPatch.removeSuffix(smart) + "  menu/page_size: 7\n", patch.readText())
        assertTrue(pending.rollback(IllegalStateException("Synthetic failure")))
        assertEquals("previous", old.readText())
        assertEquals(V1.toString(), marker.readText())
        assertNull(RimeConfigInstaller.readKeyboardVersion(dir))
        assertEquals(fullPatch + "  menu/page_size: 7\n", patch.readText())
    }

    @Test
    fun unversionedLocalImportsKeepPatchesWithoutEstablishingAnOfficialDiffBase() {
        val dir = temp.newFolder()
        val work = temp.newFolder()
        val installer = RimeConfigInstaller()
        val custom = "patch:\n  menu/page_size: 7\n"
        val patch = dir.write("default.custom.yaml", custom)
        val phrases = dir.write("custom_phrase.txt", "synthetic phrase")
        dir.write(RimeConfigInstaller.VERSION_MARKER_FILE, V1.toString())
        val full = zipOfText(File(temp.root, "fuyaorime-local.zip"),
            "fuyao_rime.schema.yaml" to "schema: {}",
            "fuyao_rime.custom.dict.yaml" to "name: fuyao_rime",
            "default.custom.yaml" to "patch: {}",
            "custom_phrase.txt" to "defaults",
            KeyboardPackage.MODEL to model)
        for (archive in listOf(full, keyboard(V2, "default.custom.yaml" to "patch: {}"))) {
            val pending = installer.prepare(archive, dir, work, V2, writeFuyaoMarker = false)
            pending.recordVersion()
            pending.commit()
            assertEquals(custom, patch.readText())
            assertEquals("synthetic phrase", phrases.readText())
            assertNull(RimeConfigInstaller.readKeyboardVersion(dir))
            assertNull(RimeConfigInstaller.readLocalVersion(dir))
        }
    }

    @Test
    fun rejectsMissingCorruptOrWrongEditionBeforeReplacingAnything() {
        val dir = temp.newFolder()
        val work = temp.newFolder()
        val installer = RimeConfigInstaller()
        val marker = dir.write(RimeConfigInstaller.VERSION_MARKER_FILE, V1.toString())
        val keyboard = keyboard(V2)
        val modelZip = zipOfText(File(temp.root, "model.zip"),
            KeyboardPackage.MODEL to "broken data", KeyboardPackage.MODEL_VERSION to "20261201")
        assertThrows(InvalidPackageException::class.java) { installer.install(keyboard, dir, work, V2) }
        assertThrows(InvalidPackageException::class.java) { installer.prepare(keyboard, dir, work, V2, modelZip = modelZip) }
        assertEquals(V1.toString(), marker.readText())
        dir.write(KeyboardPackage.MODEL, model)
        val diff = keyboard(V2, IncrementalReadme.FILE_NAME to "适用版本: $V1 -> $V2\n")
        assertThrows(InvalidPackageException::class.java) { installer.install(diff, dir, work, V2) }
        installer.install(keyboard(V1), dir, work, V1)
        assertFalse(marker.exists())
        installer.install(diff, dir, work, V2)
        assertEquals(V2, RimeConfigInstaller.readKeyboardVersion(dir))
        val ordinary = zipOfText(File(temp.root, "diff.zip"),
            IncrementalReadme.FILE_NAME to "适用版本: $V2 -> $V3\n")
        assertThrows(InvalidPackageException::class.java) { installer.install(ordinary, dir, work, V3) }
    }

    @Test
    fun standardEditionRestoresSmartFilterAndRetiresKeyboardMarker() {
        val dir = temp.newFolder()
        val work = temp.newFolder()
        dir.write(KeyboardPackage.MODEL, model)
        val installer = RimeConfigInstaller()
        val patch = dir.write("fuyao_rime.custom.yaml", fullPatch.removeSuffix(smart))
        installer.install(keyboard(V1), dir, work, V1)
        val zip = zipOfText(File(temp.root, "full.zip"), "fuyao_rime.custom.yaml" to fullPatch)
        installer.install(zip, dir, work, V1)
        assertEquals(fullPatch, patch.readText())
        assertEquals(V1, RimeConfigInstaller.readLocalVersion(dir))
        assertFalse(dir.resolve(KeyboardPackage.MANIFEST).exists())
    }

    @Test
    fun localFileMustAgreeWithItsEditionButRenamedManifestsRemainUsable() = runBlocking {
        val dir = temp.newFolder()
        val renamed = keyboard(V1).copyTo(dir.resolve("import.zip"))
        assertEquals(V1, LocalPackageSource(renamed, V2).fetchPackage(null, V2, dir, null).target)
        val missing = zipOfText(dir.resolve("fuyaorime-keyboard-$V2.zip"), "default.yaml" to "ordinary")
        val result = runCatching { LocalPackageSource(missing).fetchPackage(null, V2, dir, null) }
        assertTrue(result.exceptionOrNull() is InvalidPackageException)
    }

    @Test
    fun fetchesOnlyMatchingEditionAndReusesIdenticalModel() = runBlocking {
        val server = TestServer()
        server.start()
        try {
            val dir = temp.newFolder()
            val work = temp.newFolder()
            val base = "/https://github.com/owner/repo/releases/download/v$V2"
            val path = "$base/fuyaorime-keyboard-$V2.zip"
            val diff = "$base/fuyaorime-keyboard-$V2-diff-from-$V1.zip"
            val source = FuyaoRimeReleaseSource("owner", "repo", server.base, keyboardEdition = true)
            server.respond(diff, 200, zipOfText(File(temp.root, "diff.zip"),
                IncrementalReadme.FILE_NAME to "适用版本: $V1 -> $V2\n").readBytes())
            server.respond(path, 200, keyboard(V2).readBytes())
            val fetched = source.fetchPackage(V1, V2, work, null)
            assertTrue(fetched is FetchedPackage.Full)
            dir.write(KeyboardPackage.MODEL, model)
            assertNull(source.fetchModelIfNeeded(fetched, dir, work, null))
            assertEquals(listOf("GET $diff", "GET $path"), server.requests)
            dir.write(KeyboardPackage.MODEL, "corrupt")
            val modelPath = "$base/fuyaorime-model-$V2.zip"
            server.respond(modelPath, 200, byteArrayOf(1, 2, 3))
            assertNotNull(source.fetchModelIfNeeded(fetched, dir, work, null))
            assertEquals("GET $modelPath", server.requests.last())
        } finally {
            server.close()
        }
    }
}
