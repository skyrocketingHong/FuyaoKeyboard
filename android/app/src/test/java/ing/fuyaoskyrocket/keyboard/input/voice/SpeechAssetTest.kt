// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import java.io.File
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.*
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpeechAssetTest {
    @get:Rule val temp = TemporaryFolder()

    private fun archive(vararg names: String): File {
        val file = temp.newFile()
        TarArchiveOutputStream(BZip2CompressorOutputStream(file.outputStream())).use { tar ->
            for (name in names) {
                val entry = if (name == "link") TarArchiveEntry("chip/model.bin", TarConstants.LF_SYMLINK).apply {
                    linkName = "../bad"
                } else TarArchiveEntry(name).apply { size = 3 }
                tar.putArchiveEntry(entry)
                if (name != "link") tar.write(byteArrayOf(1, 2, 3))
                tar.closeArchiveEntry()
            }
        }
        return file
    }

    @Test fun dataOnlyAndPinnedToSoc() = runBlocking {
        assertNull(contextAsset("unknown"))
        val models = listOf("SM8350", "SM8450", "SM8475", "SM8550", "SM8650", "SM8750", "SM8850")
            .map { checkNotNull(contextAsset("$it-AC")) }
        assertEquals(7, models.map { it.sha }.toSet().size)
        assertTrue(models.all { it.sha.matches(Regex("[a-f0-9]{64}")) && it.url.endsWith(".tar.bz2") })
        val binary = File(temp.root, "target")
        unpackContext(archive("chip/model.bin", "chip/test_wavs/a.wav"), "chip", binary)
        assertArrayEquals(byteArrayOf(1, 2, 3), binary.readBytes())

        // A release check can additionally exercise the exact upstream 155 MiB archive.
        System.getenv("FUYAO_SM8850_ARCHIVE")?.let { path ->
            val asset = models.last()
            val source = File(path)
            source.verify(asset.bytes, asset.sha)
            val data = File(temp.root, "verified.bin")
            unpackContext(source, asset.url.substringAfterLast('/').removeSuffix(".tar.bz2"), data)
            data.verify(254193664, "522763135f536bc43e9d122bac39254f49df4afbb003462d6d8bcdb77051de30")
            println("Verified SM8850 model.bin: ${data.length()} bytes")
        }
        Unit
    }

    @Test fun rejectsTraversalLinksDuplicatesAndMissingData() = runBlocking {
        for (input in listOf(archive("chip/../bad"), archive("link"), archive("chip/other"),
            archive("chip/model.bin", "chip/model.bin"))) {
            val cache = BinaryCache(temp.root, "test")
            val attempt = runCatching {
                cache.build({ unpackContext(input, "chip", it) }, { error("must not load") })
            }
            assertEquals(Problem.Integrity, (attempt.exceptionOrNull() as SpeechFailure).problem)
            assertNull(cache.current())
        }
        assertFalse(File(temp.root, "bad").exists())
    }
}
