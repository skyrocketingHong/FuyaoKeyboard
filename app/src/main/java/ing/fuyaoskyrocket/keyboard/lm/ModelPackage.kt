// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.input.voice.digest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

@Serializable private data class Weight(val bytes: Long, val sha256: String)
@Serializable private data class Architecture(val vocab_size: Int, val context_length: Int, val layers: Int, val width: Int)
@Serializable private data class Manifest(
    val opset: Int, val input: String, val output: String, val active_vocab: Int,
    val architecture: Architecture, val files: Map<String, Weight>
)

private val json = Json { ignoreUnknownKeys = true }
private val names = listOf("model.int8.onnx", "model.onnx")
private const val MIB = 1024 * 1024

internal fun InputStream.copyBounded(file: File, limit: Int) {
    file.outputStream().buffered().use { out ->
        val buffer = ByteArray(65536)
        var total = 0
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            total += count
            require(total <= limit)
            out.write(buffer, 0, count)
        }
    }
}

/** Only fixed filenames are materialized. Exports can be at the root or inside one directory. */
internal fun extractModel(zip: File, stage: File) = ZipFile(zip).use { archive ->
    require(archive.size() in 3..64)
    val entries = archive.entries().asSequence().toList()
    val manifest = entries.single { it.name.substringAfterLast('/') == "manifest.json" }
    val base = manifest.name.removeSuffix("manifest.json")
    val folder = base.removeSuffix("/")
    require(base.isEmpty() || (folder.isNotEmpty() && !folder.startsWith('.') && '/' !in folder && '\\' !in folder))
    fun extract(name: String, limit: Int) {
        val entry = entries.single { it.name == base + name }
        require(entry.size in 1..limit.toLong())
        archive.getInputStream(entry).use { it.copyBounded(stage.resolve(name), limit) }
    }
    extract("manifest.json", 65536)
    extract("vocabulary.json", MIB)
    extract(names.first { name -> entries.any { it.name == base + name } }, 128 * MIB)
}

internal data class ModelDetails(
    val layers: Int, val width: Int, val length: Int, val vocabulary: Int, val int8: Boolean,
    val bytes: Long, val sha256: String
) {
    val format get() = if (int8) "INT8" else "FP32"
    val sizeName get() = when (layers to width) {
        4 to 256 -> "Tiny"
        6 to 384 -> "Small"
        8 to 512 -> "Medium"
        10 to 640 -> "Large"
        else -> "$layers×$width"
    }
}

internal class ModelPackage(val file: File, val details: ModelDetails, val tokens: List<String>) {
    val length get() = details.length
    val name get() = "FuyaoKeyboardLM ${details.sizeName} ${details.format}  ${details.sha256.take(12)}"
    companion object {
        suspend fun read(dir: File): ModelPackage {
            val manifest = json.decodeFromString<Manifest>(dir.resolve("manifest.json").readText())
            val arch = manifest.architecture
            require(manifest.opset == 18 && manifest.input == "input_ids: int64[batch,length]" &&
                manifest.output == "logits: float32[batch,length,active_vocab]")
            val tokens = json.decodeFromString<List<String>>(dir.resolve("vocabulary.json").readText())
            require(tokens.size == manifest.active_vocab && tokens.size in 5..minOf(16384, arch.vocab_size))
            require(arch.context_length in 2..128 && arch.layers > 0 && arch.width > 0)
            val file = names.map(dir::resolve).single { it.isFile }
            val expected = manifest.files.getValue(file.name)
            require(expected.bytes == file.length() && expected.sha256 == file.digest())
            val details = ModelDetails(arch.layers, arch.width, arch.context_length, tokens.size,
                file.name == names.first(), expected.bytes, expected.sha256)
            return ModelPackage(file, details, tokens)
        }
    }
}
