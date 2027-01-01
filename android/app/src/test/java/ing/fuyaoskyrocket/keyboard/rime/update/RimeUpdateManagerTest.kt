/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class RimeUpdateManagerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private class MemoryStore : LocalVersionStore {
        val versions = HashMap<String, RimeReleaseVersion>()

        override fun get(sourceId: String): RimeReleaseVersion? = versions[sourceId]

        override fun set(sourceId: String, version: RimeReleaseVersion) {
            versions[sourceId] = version
        }

        override fun invalidate() = versions.clear()
    }

    /** Serves fixed packages and records what it was asked for. */
    private class FakeSource(
        private val full: File,
        private val diff: File? = null,
        override val id: String = "fake"
    ) : RimeConfigSource {
        var latest: RimeReleaseVersion = V2
        var lookupGate: CompletableDeferred<Unit>? = null
        val requests = ArrayList<Pair<RimeReleaseVersion?, RimeReleaseVersion>>()

        override val displayName = id

        override suspend fun fetchLatestVersion(): RimeReleaseVersion {
            lookupGate?.await()
            return latest
        }

        override suspend fun fetchPackage(
            local: RimeReleaseVersion?,
            latest: RimeReleaseVersion,
            workDir: File,
            progress: DownloadProgress?
        ): FetchedPackage {
            requests += local to latest
            progress?.onProgress(25, 100)
            return if (diff != null && local != null) {
                FetchedPackage.Diff(diff, latest, local)
            } else {
                FetchedPackage.Full(full, latest)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store = MemoryStore()
    private var deploys = 0
    private var deployError: Exception? = null
    private var deployGate: CompletableDeferred<Unit>? = null
    private lateinit var rimeDir: File
    private lateinit var manager: RimeUpdateManager
    private val marker: File get() = File(rimeDir, RimeConfigInstaller.VERSION_MARKER_FILE)

    @Before
    fun setUp() {
        rimeDir = temp.newFolder("rime")
        manager = RimeUpdateManager(scope, rimeDir, temp.newFolder("work"), store) { action ->
            action {
                deployGate?.await()
                deployError?.let {
                    deployError = null
                    throw it
                }
                deploys++
            }
        }
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun fullZip(): File = zipOfText(File(temp.newFolder(), "full.zip"), "default.yaml" to "full")

    private fun diffZip(from: RimeReleaseVersion = V1, to: RimeReleaseVersion = V2): File = zipOfText(
        File(temp.newFolder(), "diff.zip"),
        "INCREMENTAL-README.txt" to "适用版本: $from -> $to\n",
        "default.yaml" to "diff"
    )

    private fun await(job: Job) = runBlocking { withTimeout(60_000) { job.join() } }

    @Test
    fun jyutpingRejectsRepackedOrIncompleteFilesBeforeWritingAnything() {
        val name = "fuyao_jyutping.schema.yaml"
        val dict = "fuyao_jyutping.dict.yaml"
        marker.writeText(V1.toString())
        rimeDir.write("default.custom.yaml", "user entries")
        val before = treeOf(rimeDir)
        val packages = listOf(
            zipOfText(temp.newFile(), name to "unexpected", dict to "unexpected"),
            zipOfText(temp.newFile(), name to "incomplete"),
            zipOfText(temp.newFile(), name to "unexpected", dict to "unexpected", "default.yaml" to "replacement"),
            zipOfText(temp.newFile("FuyaoJyutping-1.zip"), "default.yaml" to "replacement")
        )
        for (file in packages) {
            await(manager.installLocal { LocalPackageSource(file) })
            assertTrue(manager.state.value is UpdateState.Failed)
            assertEquals(before, treeOf(rimeDir))
            assertTrue(store.versions.isEmpty())
        }
        assertEquals(0, deploys)
    }

    /** Optional integration fixture from FuyaoRime. Never check a real dictionary into this app. */
    @Test
    fun jyutpingAddsOnlyItsPairAndRestoresTheBaseOnFailure() {
        val path = System.getenv("FUYAO_JYUTPING_PACKAGE")
        org.junit.Assume.assumeTrue(!path.isNullOrEmpty())
        fun install() = await(manager.installLocal { LocalPackageSource(File(checkNotNull(path))) })
        val schema = "fuyao_jyutping.schema.yaml"
        val dict = "fuyao_jyutping.dict.yaml"
        deployError = IOException("rejected")
        install()
        assertTrue(manager.state.value is UpdateState.Failed)
        assertTrue(treeOf(rimeDir).isEmpty())
        install()
        assertTrue(manager.state.value is UpdateState.Success)
        assertTrue(rimeDir.resolve("default.custom.yaml").readText().contains("schema: fuyao_jyutping"))
        assertEquals(setOf(schema, dict, "default.custom.yaml"), treeOf(rimeDir).keys)
        assertTrue(rimeDir.resolve(schema).delete())
        assertTrue(rimeDir.resolve(dict).delete())
        marker.writeText(V1.toString())
        store.versions[FuyaoRimeReleaseSource.ID] = V1
        rimeDir.write("default.custom.yaml", "patch:\n  schema_list: [{schema: fuyao_rime}]\n")
        rimeDir.write("fuyao_rime.schema.yaml", "original")
        rimeDir.write("fuyao_rime.userdb/CURRENT", "db")
        rimeDir.write(KeyboardPackage.MANIFEST, "keyboard receipt")
        rimeDir.write(WanxiangReceipt.LOCAL, "grammar receipt")
        val before = treeOf(rimeDir)
        deployError = IOException("rejected")
        install()
        assertTrue(manager.state.value is UpdateState.Failed)
        assertEquals(before, treeOf(rimeDir))
        install()
        assertTrue(manager.state.value is UpdateState.Success)
        assertEquals(before, treeOf(rimeDir) - setOf(schema, dict))
        assertEquals(mapOf(FuyaoRimeReleaseSource.ID to V1), store.versions)
        rimeDir.write(schema, "edited")
        install()
        assertTrue(manager.state.value is UpdateState.Failed)
        assertEquals("edited", rimeDir.resolve(schema).readText())
        assertEquals(before, treeOf(rimeDir) - setOf(schema, dict))
    }

    @Test
    fun firstInstallCanRetryAfterDeploymentRejectsThePackage() {
        val zip = zipOfText(File(temp.newFolder(), "first.zip"), "fuyao_rime.schema.yaml" to "schema")
        val source = FakeSource(zip, id = FuyaoRimeReleaseSource.ID)
        val schema = File(rimeDir, "fuyao_rime.schema.yaml")
        deployError = IOException("no enabled schema")
        await(manager.update(source, forceFull = true))
        assertTrue(manager.state.value is UpdateState.Failed)
        assertFalse(schema.exists())
        assertFalse(marker.exists())
        assertTrue(store.versions.isEmpty())

        await(manager.update(source, forceFull = true))
        assertEquals(UpdateState.Success(V2, wasDiff = false), manager.state.value)
        assertEquals(listOf(null to V2, null to V2), source.requests)
        assertEquals(V2.toString(), marker.readText())
        assertTrue(schema.isFile)
    }

    @Test
    fun updateInstallsRecordsTheVersionAndRedeploys() {
        marker.writeText("20261201")
        store.versions["fake"] = V1
        val source = FakeSource(fullZip())
        await(manager.update(source))
        assertEquals(UpdateState.Success(V2, wasDiff = false), manager.state.value)
        assertEquals(listOf(V1 to V2), source.requests)
        assertEquals(V2, store.versions["fake"])
        assertFalse(marker.exists())
        assertEquals("full", File(rimeDir, "default.yaml").readText())
        assertEquals(1, deploys)
    }

    @Test
    fun diffUpdateInstallsAsADiff() {
        marker.writeText("20261201")
        store.versions["fake"] = V1
        val source = FakeSource(fullZip(), diffZip())
        await(manager.update(source))
        assertEquals(UpdateState.Success(V2, wasDiff = true), manager.state.value)
        assertEquals("diff", File(rimeDir, "default.yaml").readText())
        assertFalse(marker.exists())
        assertEquals(V2, store.versions["fake"])
        assertEquals(1, deploys)
    }

    @Test
    fun redeployFailureRestoresFilesAndTheMarkerThenRedeploysThePreviousConfig() {
        val config = File(rimeDir, "default.yaml").apply { writeText("previous") }
        val removed = File(rimeDir, "outdated.yaml").apply { writeText("keep on rollback") }
        val added = File(rimeDir, "new.yaml")
        marker.writeText(V1.toString())
        store.versions[FuyaoRimeReleaseSource.ID] = V1
        val update = zipOfText(
            File(temp.newFolder(), "diff.zip"),
            IncrementalReadme.FILE_NAME to "适用版本: $V1 -> $V2\n已从配置包移除\n  - outdated.yaml\n",
            "default.yaml" to "new config",
            "new.yaml" to "new file"
        )
        deployError = IOException("deploy failed")
        await(manager.update(FakeSource(fullZip(), update, id = FuyaoRimeReleaseSource.ID)))
        val state = manager.state.value as UpdateState.Failed
        assertEquals("deploy failed", state.error.message)
        assertEquals("previous", config.readText())
        assertEquals("keep on rollback", removed.readText())
        assertFalse(added.exists())
        assertEquals(V1.toString(), marker.readText())
        assertEquals(V1, store.versions[FuyaoRimeReleaseSource.ID])
        assertEquals(1, deploys)
        assertFalse(state.isInProgress)
    }

    @Test
    fun checkComparesWithoutInstalling() {
        val source = FakeSource(fullZip())
        await(manager.check(source))
        assertEquals(UpdateState.UpdateAvailable(null, V2), manager.state.value)
        store.versions["fake"] = V2
        await(manager.check(source))
        assertEquals(UpdateState.UpToDate(V2), manager.state.value)
        store.versions["fake"] = V3
        await(manager.check(source))
        assertEquals(UpdateState.LocalNewer(V3, V2), manager.state.value)
        store.versions["fake"] = V1
        await(manager.check(source))
        assertEquals(UpdateState.UpdateAvailable(V1, V2), manager.state.value)
        assertTrue(source.requests.isEmpty())
        assertEquals(0, deploys)
        assertTrue(rimeDir.listFiles().isNullOrEmpty())
    }

    @Test
    fun updateWithoutAnythingToDoInstallsNothing() {
        val source = FakeSource(fullZip())
        store.versions["fake"] = V2
        await(manager.update(source))
        assertEquals(UpdateState.UpToDate(V2), manager.state.value)
        store.versions["fake"] = V3
        await(manager.update(source))
        assertEquals(UpdateState.LocalNewer(V3, V2), manager.state.value)
        assertTrue(source.requests.isEmpty())
        assertEquals(0, deploys)
        assertTrue(rimeDir.listFiles().isNullOrEmpty())
    }

    @Test
    fun fuyaorimeUsesItsOnDiskMarkerEvenWhenTheStoreIsStale() {
        marker.writeText("20261201")
        store.versions[FuyaoRimeReleaseSource.ID] = V2
        val source = FakeSource(fullZip(), diffZip(), id = FuyaoRimeReleaseSource.ID)
        await(manager.update(source))
        assertEquals(listOf(V1 to V2), source.requests)
        assertEquals(UpdateState.Success(V2, wasDiff = true), manager.state.value)
        assertEquals(V2, store.versions[FuyaoRimeReleaseSource.ID])
        assertEquals("20261210", marker.readText())
    }

    @Test
    fun diffRejectedByTheInstallerFallsBackToTheFullPackage() {
        // the store remembers V1, but another package was installed since and moved the marker
        marker.writeText("20261205")
        store.versions["fake"] = V1
        val source = FakeSource(fullZip(), diffZip())
        await(manager.update(source))
        assertEquals("the diff is tried, then the full package", listOf(V1 to V2, null to V2), source.requests)
        assertEquals(UpdateState.Success(V2, wasDiff = false), manager.state.value)
        assertEquals("full", File(rimeDir, "default.yaml").readText())
        assertFalse(marker.exists())
        assertEquals(1, deploys)
    }

    @Test
    fun secondCallWhileRunningIsIgnored() {
        val source = FakeSource(fullZip())
        val gate = CompletableDeferred<Unit>()
        source.lookupGate = gate
        val first = manager.update(source)
        val second = manager.update(source)
        assertTrue("a call made while a job runs is ignored", second.isCompleted)
        assertTrue(first.isActive)
        gate.complete(Unit)
        await(first)
        assertEquals(UpdateState.Success(V2, wasDiff = false), manager.state.value)
        assertEquals(1, source.requests.size)
        assertEquals(1, deploys)
        // the next call runs again
        store.versions["fake"] = V3
        await(manager.update(source))
        assertEquals(UpdateState.LocalNewer(V3, V2), manager.state.value)
    }

    @Test
    fun cancelStopsTheRunningJobAndReturnsToIdle() {
        val source = FakeSource(fullZip())
        source.lookupGate = CompletableDeferred()
        val job = manager.update(source)
        runBlocking { withTimeout(10_000) { manager.state.first { it == UpdateState.Checking } } }
        manager.cancel()
        await(job)
        assertTrue(job.isCancelled)
        assertEquals(UpdateState.Idle, manager.state.value)
        assertTrue(source.requests.isEmpty())
        assertEquals(0, deploys)
        assertTrue(rimeDir.listFiles().isNullOrEmpty())
    }

    @Test
    fun applyingAConfigCannotBeCancelledOrInterruptedByAnotherImport() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        deployGate = gate
        val job = manager.update(FakeSource(fullZip()))
        try {
            withTimeout(10_000) { manager.state.first { it == UpdateState.Deploying } }
            manager.cancel()
            val import = manager.installLocal { throw AssertionError("Concurrent import entered the transaction") }
            assertTrue(import.isCompleted)
            assertTrue(job.isActive)
        } finally {
            gate.complete(Unit)
        }
        withTimeout(10_000) { job.join() }
        assertEquals(UpdateState.Success(V2, wasDiff = false), manager.state.value)
    }

    @Test
    fun failedInstallIsReportedAndALaterUpdateStillWorks() {
        val broken = File(temp.newFolder(), "broken.zip").apply { writeText("not a zip") }
        await(manager.update(FakeSource(broken)))
        val state = manager.state.value
        assertTrue("expected Failed, got $state", state is UpdateState.Failed)
        assertEquals(0, deploys)
        assertTrue(store.versions.isEmpty())

        await(manager.update(FakeSource(fullZip())))
        assertEquals(UpdateState.Success(V2, wasDiff = false), manager.state.value)
    }

    @Test
    fun installLocalInstallsThePickedFileAsItsVersion() {
        val picked = zipOfText(File(temp.newFolder(), "fuyaorime-20261210.zip"), "default.yaml" to "picked")
        await(manager.installLocal { LocalPackageSource(picked) })
        assertEquals(UpdateState.Success(V2, wasDiff = false), manager.state.value)
        assertEquals(V2, store.versions[LocalPackageSource.ID])
        assertEquals("picked", File(rimeDir, "default.yaml").readText())
        assertEquals("20261210", marker.readText())
        assertTrue("the picked file stays where it is", picked.exists())
        assertEquals(1, deploys)
    }

    @Test
    fun localPackageVersionComesFromTheFileNameOrTheCaller() {
        assertEquals(V2, LocalPackageSource(File("fuyaorime-20261210.zip")).target)
        assertEquals(V2_REVISED, LocalPackageSource(File("x/fuyaorime-20261210-v2.zip")).target)
        // a version in the file name wins over the one given by the caller
        assertEquals(V2, LocalPackageSource(File("fuyaorime-20261210.zip"), V1).target)
        assertEquals(V2, LocalPackageSource(File("fuyaorime-20261210-diff-from-20261201.zip"), V1).target)
        assertEquals(V1, LocalPackageSource(File("my-config.zip"), V1).target)
        assertEquals(RimeReleaseVersion.today(), LocalPackageSource(File("my-config.zip")).target)
    }

    @Test
    fun fullReinstallUsesTheSelectedSourceAndRefusesToDowngrade() {
        val source = FakeSource(fullZip(), diffZip(), id = FuyaoRimeReleaseSource.ID)
        marker.writeText(V2.toString())
        await(manager.update(source, forceFull = true))
        assertEquals(listOf(null to V2), source.requests)
        assertEquals(UpdateState.Success(V2, wasDiff = false), manager.state.value)
        assertEquals(V2.toString(), marker.readText())

        marker.writeText(V3.toString())
        await(manager.update(source, forceFull = true))
        assertEquals(UpdateState.LocalNewer(V3, V2), manager.state.value)
        assertEquals(1, source.requests.size)
    }

    @Test
    fun updateGoesThroughEveryStage() {
        val seen = ArrayList<UpdateState>()
        val collector = scope.launch(Dispatchers.Unconfined) { manager.state.collect { seen += it } }
        await(manager.update(FakeSource(fullZip())))
        collector.cancel()
        await(collector)
        val stages = seen.filter { it.isInProgress || it is UpdateState.Success }.map { it::class }.distinct()
        assertEquals(
            listOf(
                UpdateState.Checking::class, UpdateState.Downloading::class, UpdateState.Installing::class,
                UpdateState.Deploying::class, UpdateState.Success::class
            ),
            stages
        )
        assertEquals(UpdateState.Downloading(0.25f, 25, 100), seen.filterIsInstance<UpdateState.Downloading>().last())
    }
}
