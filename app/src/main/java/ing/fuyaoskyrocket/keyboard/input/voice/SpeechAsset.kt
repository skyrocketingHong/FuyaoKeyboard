// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import ing.fuyaoskyrocket.keyboard.rime.update.HttpDownloader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption

internal typealias ModelProgress = (Stage, Long) -> Unit

internal data class SpeechAsset(val url: String, val bytes: Long, val sha: String) {
    suspend fun obtain(staging: File, progress: ModelProgress): File {
        progress(Stage.Downloading, 0)
        val file = try {
            HttpDownloader.download(url, staging) { read, total ->
                if (read > bytes || total > bytes) fail(Problem.Integrity)
                progress(Stage.Downloading, read)
            }
        } catch (e: IOException) {
            fail(Problem.Network)
        }
        progress(Stage.Checking, 0)
        file.verify(bytes, sha)
        return file
    }
}

// Official 10 s SenseVoice INT8 contexts. A common HTP generation does not imply a common binary.
internal fun contextAsset(soc: String): SpeechAsset? {
    val model = soc.uppercase().substringBefore('-')
    val (size, digest) = when (model) {
        "SM8350" -> 162297024L to "f6ababb488a31851b5ee773fcefd012cecf1a0435cb27bf8fb5deb4b797b7007"
        "SM8450" -> 162446802L to "15d9ee0ce34cbe14d09825c3f00a3c217528abc2992ed1c4e2ed5eebf3905f57"
        "SM8475" -> 162415919L to "f36ec78166df4e07d02fc681e22a2ae2bd763f3b1ff9ce18d6e88544e3e68b81"
        "SM8550" -> 162403799L to "070d2c3dd3aa707721b1ccfaf00a9334cf1f9dd7674d8446b0498b130af859cb"
        "SM8650" -> 162343933L to "545d249f906fbf476b6c4bc6289156e424d88b1d6f8f175b57ce95fa5ce6613d"
        "SM8750" -> 161983327L to "1e9cbe0498c335b00c9c0f63dc683be7ed2b6cf0c5673df1f5c7715d6909936e"
        "SM8850" -> 162023574L to "ecbc1ffba39f8e23582b79a199d12e8455425a22ef7b6b18c535ce25fcff2d64"
        else -> return null
    }
    val name = "sherpa-onnx-qnn-$model-binary-10-seconds-sense-voice-zh-en-ja-ko-yue-2024-07-17-int8"
    return SpeechAsset("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models-qnn-binary/$name.tar.bz2",
        size, digest)
}

/** Only a previously verified archive enters this function. Never resolve an entry as a file path. */
internal suspend fun unpackContext(archive: File, directory: String, target: File) {
    var found = false
    var entries = 0
    var bytes = 0L
    val buffer = ByteArray(128 * 1024)
    val job = currentCoroutineContext()
    try {
        archive.inputStream().buffered().use { input ->
            TarArchiveInputStream(BZip2CompressorInputStream(input)).use { tar ->
                while (true) {
                    job.ensureActive()
                    val entry = tar.nextEntry ?: break
                    val name = entry.name.trimEnd('/')
                    if (++entries > 48 || entry.isSymbolicLink || entry.isLink || entry.isSparse ||
                        (!entry.isDirectory && !entry.isFile) || entry.size !in 0..(384L shl 20) ||
                        (name != directory && !name.startsWith("$directory/")) ||
                        name.split('/').any { it == ".." || it == "." || it.isEmpty() || '\\' in it }
                    ) fail(Problem.Integrity)
                    bytes += entry.size
                    if (bytes > (400L shl 20)) fail(Problem.Integrity)
                    if (entry.isDirectory) continue
                    if (name != "$directory/model.bin") {
                        if (entry.size > (8L shl 20)) fail(Problem.Integrity)
                        continue
                    }
                    if (found || entry.size <= 0) fail(Problem.Integrity)
                    Files.newOutputStream(target.toPath(), StandardOpenOption.CREATE_NEW).use { out ->
                        while (true) {
                            job.ensureActive()
                            val count = tar.read(buffer)
                            if (count < 0) break
                            out.write(buffer, 0, count)
                        }
                    }
                    if (target.length() != entry.size) fail(Problem.Integrity)
                    found = true
                }
            }
        }
    } catch (e: IOException) {
        fail(Problem.Integrity)
    }
    if (!found) fail(Problem.Integrity)
}
