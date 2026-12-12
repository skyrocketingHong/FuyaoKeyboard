// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import android.content.Context
import android.os.Build
import ing.fuyaoskyrocket.keyboard.rime.update.HttpDownloader
import kotlinx.coroutines.*
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal const val MODEL = "SenseVoice-Small 2024-07-17 INT8 / 10 s"
internal const val SHERPA = "2.0.3"
internal const val ORT = "1.28.2"
internal const val QAIRT = "2.40.0.251030"
private const val CPU_URL = "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07/model.int8.onnx"
private const val QNN_SHA = "020656d600989b45244aa436358486912cef80d2289c6c461c84912c44ffa1ac"
internal const val CPU_SHA = "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"
internal const val CPU_BYTES = 239233841L
private const val TOKEN_SHA = "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"
private const val VAD_SHA = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"

internal enum class Problem { Unsupported, Pack, Integrity, Storage, Network, Htp, Cpu, Audio, Busy, Overflow, Timeout, NoSpeech }
internal class SpeechFailure(val problem: Problem) : Exception(problem.name)
internal fun fail(problem: Problem): Nothing = throw SpeechFailure(problem)
internal fun Throwable.problem(default: Problem = Problem.Audio): Problem {
    if (this is TimeoutCancellationException) return Problem.Timeout
    if (this is CancellationException) throw this
    return (this as? SpeechFailure)?.problem ?: default
}

internal fun htpFor(soc: String): Int? = when (soc.uppercase().substringBefore('-')) {
    "SM8850" -> 81
    "SM8750" -> 79
    "SM8650" -> 75
    "SM8550" -> 73
    "SM8450", "SM8475" -> 69
    "SM8350" -> 68
    else -> null
}

internal fun ByteArray.sha256() = MessageDigest.getInstance("SHA-256").digest(this).toHexString()

internal suspend fun File.digest(): String {
    if (!Files.isRegularFile(toPath(), LinkOption.NOFOLLOW_LINKS)) fail(Problem.Integrity)
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(128 * 1024)
    inputStream().use { input ->
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buffer)
            if (n < 0) break
            hash.update(buffer, 0, n)
        }
    }
    return hash.digest().toHexString()
}

internal suspend fun File.verify(bytes: Long, sha: String) {
    if (length() != bytes || digest() != sha) fail(Problem.Integrity)
}

internal fun File.publish(target: File) {
    Files.move(toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

/** A single atomic pointer selects a complete, immutable directory. A killed writer
 * leaves only unreachable files. The runtime mutex owns all readers and writers. */
internal class BinaryCache(private val root: File, private val key: String) {
    private val pointer = File(root, "current")
    private fun activeDirectory(): File? {
        if (!pointer.isFile || pointer.length() > 256) return null
        val name = pointer.readText()
        if (!name.matches(Regex("graph-[0-9]+"))) return null
        return File(root, name).takeIf { Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
    }

    fun current(): File? = activeDirectory()?.let { dir ->
        val meta = File(dir, "receipt")
        if (!meta.isFile || meta.length() > 256) return null
        val parts = meta.readLines()
        File(dir, "model.bin").takeIf {
            parts.size == 3 && parts[0] == key && it.length() > 0 && parts[1].toLongOrNull() == it.length()
        }
    }

    suspend fun checked(): File? = current()?.takeIf {
        File(it.parentFile, "receipt").readLines().last() == it.digest()
    }

    fun sweep() {
        val keep = activeDirectory()
        root.listFiles()?.filter { it.name.startsWith("graph-") && it != keep }?.forEach { it.deleteRecursively() }
    }

    suspend fun build(compile: suspend (File) -> Unit, reload: suspend (File) -> Unit) {
        sweep()
        val dir = Files.createTempDirectory(root.toPath(), "graph-").toFile()
        try {
            val binary = File(dir, "model.bin")
            compile(binary)
            if (binary.length() == 0L) fail(Problem.Htp)
            val hash = binary.digest()
            // A partial write can still have a nonzero length and a valid checksum.
            // Require a successful load from the staged context before replacing anything.
            reload(binary)
            File(dir, "receipt").writeText("$key\n${binary.length()}\n$hash")
            currentCoroutineContext().ensureActive()
            File(root, "next").apply { writeText(dir.name) }.publish(pointer)
        } finally {
            sweep()
        }
    }

    fun clear() {
        Files.deleteIfExists(pointer.toPath())
        sweep()
    }
}

internal class ModelFiles(private val context: Context) {
    val root = File(context.noBackupFilesDir, "speech").apply {
        if ((!isDirectory && !mkdirs()) || !canWrite()) fail(Problem.Storage)
    }
    val libraries = File(context.applicationInfo.nativeLibraryDir)
    val qnn = File(libraries, "libmodel.so")
    val cpu = File(root, "model.int8.onnx")
    val vad = File(root, "silero_vad.onnx")
    val tokens = File(root, "tokens.txt")
    val staging = File(root, "download")
    val htp = htpFor(Build.SOC_MODEL)
    val abi = Build.SUPPORTED_ABIS.first()
    val issue = when {
        abi != "arm64-v8a" || htp == null -> Problem.Unsupported
        listOf("model", "QnnHtp", "QnnSystem", "QnnHtpPrepare", "QnnHtpV${htp}Stub", "QnnHtpV${htp}Skel")
            .any { !File(libraries, "lib$it.so").isFile } -> Problem.Pack
        else -> null
    }
    val key = listOf(MODEL, QNN_SHA, TOKEN_SHA, Build.SOC_MODEL, abi, htp, QAIRT, SHERPA,
        ORT, Build.FINGERPRINT, android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE),
        Build.VERSION.SECURITY_PATCH).joinToString("|").toByteArray().sha256()
    val cache = BinaryCache(root, key)
    private val failure = File(root, "htp-failed")
    var failed: Boolean
        get() = failure.isFile && failure.readText() == key
        set(value) {
            if (value) failure.writeText(key) else failure.delete()
        }

    fun ready(device: Device): Boolean {
        if (!vad.isFile || !tokens.isFile) return false
        return when (choose(device, issue != null || failed)) {
            Device.Cpu -> cpu.length() == CPU_BYTES
            else -> issue == null && cache.current() != null && !failed
        }
    }

    fun space(bytes: Long) {
        if (root.usableSpace < bytes + 32L * 1024 * 1024) fail(Problem.Storage)
    }

    suspend fun assets() {
        for ((file, expected) in listOf(tokens to TOKEN_SHA, vad to VAD_SHA)) {
            if (file.isFile && file.digest() == expected) continue
            val next = File(root, "asset.part")
            context.assets.open("voice/" + file.name).use { src -> next.outputStream().use { src.copyTo(it) } }
            if (next.digest() != expected) fail(Problem.Integrity)
            next.publish(file)
        }
    }

    suspend fun verifyQnn() {
        issue?.let { fail(it) }
        qnn.verify(238261064, QNN_SHA)
    }

    suspend fun download(progress: (Long) -> Unit, checking: () -> Unit, prepare: suspend (File, Long) -> Unit) {
        staging.deleteRecursively()
        space(CPU_BYTES)
        try {
            val file = try {
                HttpDownloader.download(CPU_URL, staging) { bytes, total ->
                    if (bytes > CPU_BYTES || total > CPU_BYTES) fail(Problem.Integrity)
                    progress(bytes)
                }
            } catch (e: java.io.IOException) {
                fail(Problem.Network)
            }
            checking()
            val start = now()
            file.verify(CPU_BYTES, CPU_SHA)
            prepare(file, start)
            currentCoroutineContext().ensureActive()
            file.publish(cpu)
        } finally {
            staging.deleteRecursively()
        }
    }
}
