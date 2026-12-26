/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

class PackageChoiceTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var server: TestServer

    @Before
    fun setUp() {
        server = TestServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private val diffPath =
        "/https://github.com/owner/repo/releases/download/v20261210/fuyaorime-20261210-diff-from-20261201.zip"
    private val fullPath = "/https://github.com/owner/repo/releases/download/v20261210/fuyaorime-20261210.zip"

    /** The real source, its proxy prefix pointing at the local server instead of GitHub. */
    private fun source() = FuyaoRimeReleaseSource("owner", "repo", server.base)

    private fun fullZip() = zipOfText(File(temp.root, "full.zip"), "default.yaml" to "full")

    private fun diffZip(from: RimeReleaseVersion = V1, to: RimeReleaseVersion = V2) = zipOfText(
        File(temp.root, "diff.zip"),
        "INCREMENTAL-README.txt" to "适用版本: $from -> $to\n",
        "default.yaml" to "diff"
    )

    private fun contentOf(zip: File, entry: String): String =
        ZipFile(zip).use { it.getInputStream(it.getEntry(entry)).readBytes().toString(Charsets.UTF_8) }

    @Test
    fun choiceForTheFiveSituations() {
        assertEquals(PackageChoice.UpToDate, choosePackage(V2, V2))
        assertEquals(PackageChoice.LocalNewer(V3), choosePackage(V3, V2))
        assertEquals(PackageChoice.LocalNewer(V2_REVISED), choosePackage(V2_REVISED, V2))
        assertEquals(PackageChoice.Full(V2), choosePackage(null, V2))
        assertEquals(PackageChoice.Diff(V1, V2), choosePackage(V1, V2))
        assertEquals(PackageChoice.Diff(V2, V2_REVISED), choosePackage(V2, V2_REVISED))
    }

    @Test
    fun diffPackageIsUsedWhenItApplies() = runBlocking {
        server.respond(diffPath, 200, diffZip().readBytes())
        val updates = ArrayList<Pair<Long, Long>>()
        val fetched = source().fetchPackage(V1, V2, temp.newFolder(), DownloadProgress { bytes, total ->
            updates += bytes to total
        })
        val diff = fetched as FetchedPackage.Diff
        assertEquals(V1, diff.from)
        assertEquals(V2, diff.target)
        assertEquals("fuyaorime-20261210-diff-from-20261201.zip", diff.file.name)
        assertEquals("diff", contentOf(diff.file, "default.yaml"))
        assertEquals(listOf("GET $diffPath"), server.requests)
        val size = diff.file.length()
        assertEquals(size to size, updates.last())
        assertEquals(0L to size, updates.first())
    }

    @Test
    fun missingDiffPackageFallsBackToTheFullPackage() = runBlocking {
        server.respond(fullPath, 200, fullZip().readBytes()) // the diff path answers 404
        val workDir = temp.newFolder()
        val fetched = source().fetchPackage(V1, V2, workDir, null)
        assertEquals(FetchedPackage.Full(File(workDir, "fuyaorime-20261210.zip"), V2), fetched)
        assertEquals("full", contentOf(fetched.file, "default.yaml"))
        assertEquals(listOf("GET $diffPath", "GET $fullPath"), server.requests)
        assertTrue(workDir.list()?.contentEquals(arrayOf("fuyaorime-20261210.zip")) == true)
    }

    @Test
    fun diffPackageWithMismatchedReadmeFallsBackToTheFullPackage() = runBlocking {
        server.respond(diffPath, 200, diffZip(from = V3).readBytes()) // claims V3 -> V2, not V1 -> V2
        server.respond(fullPath, 200, fullZip().readBytes())
        val workDir = temp.newFolder()
        val fetched = source().fetchPackage(V1, V2, workDir, null)
        assertTrue(fetched is FetchedPackage.Full)
        assertTrue(workDir.list()?.contentEquals(arrayOf("fuyaorime-20261210.zip")) == true)
        assertEquals(listOf("GET $diffPath", "GET $fullPath"), server.requests)
    }

    @Test
    fun diffPackageWithoutReadmeFallsBackToTheFullPackage() = runBlocking {
        server.respond(diffPath, 200, zipOfText(File(temp.root, "no-readme.zip"), "default.yaml" to "x").readBytes())
        server.respond(fullPath, 200, fullZip().readBytes())
        val workDir = temp.newFolder()
        val fetched = source().fetchPackage(V1, V2, workDir, null)
        assertTrue(fetched is FetchedPackage.Full)
        assertTrue(workDir.list()?.contentEquals(arrayOf("fuyaorime-20261210.zip")) == true)
    }

    @Test
    fun withoutALocalVersionOnlyTheFullPackageIsTried() = runBlocking {
        server.respond(fullPath, 200, fullZip().readBytes())
        val fetched = source().fetchPackage(null, V2, temp.newFolder(), null)
        assertEquals(FetchedPackage.Full::class.java, fetched.javaClass)
        assertEquals(V2, fetched.target)
        assertEquals(listOf("GET $fullPath"), server.requests)
    }

    @Test
    fun nothingIsFetchedWhenUpToDateOrLocalNewer() = runBlocking {
        val workDir = temp.newFolder()
        val upToDate = runCatching { source().fetchPackage(V2, V2, workDir, null) }.exceptionOrNull()
        val localNewer = runCatching { source().fetchPackage(V3, V2, workDir, null) }.exceptionOrNull()
        assertTrue(upToDate is IllegalArgumentException)
        assertTrue(localNewer is IllegalArgumentException)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun unreadableFullPackageFailsWithoutLeavingAFileBehind() = runBlocking {
        server.respond(fullPath, 200, "not a zip".toByteArray())
        val workDir = temp.newFolder()
        val error = runCatching { source().fetchPackage(null, V2, workDir, null) }.exceptionOrNull()
        assertTrue(error is IOException)
        assertNull(workDir.list()?.firstOrNull())
    }

    @Test
    fun assetNamesFollowTheFuyaoRimeConvention() {
        assertEquals("fuyaorime-20261210.zip", FuyaoRimeReleaseSource.fullAssetName(V2))
        assertEquals("fuyaorime-20261210-v2.zip", FuyaoRimeReleaseSource.fullAssetName(V2_REVISED))
        assertEquals("fuyaorime-20261210-diff-from-20261201.zip", FuyaoRimeReleaseSource.diffAssetName(V1, V2))
        assertEquals("fuyaorime", FuyaoRimeReleaseSource("owner", "repo", null).id)
        assertEquals("github:owner/repo", GenericReleaseSource("owner", "repo", "x-{version}.zip", null).id)
        assertEquals("owner/repo", GenericReleaseSource("owner", "repo", "x-{version}.zip", null).displayName)
    }
}
