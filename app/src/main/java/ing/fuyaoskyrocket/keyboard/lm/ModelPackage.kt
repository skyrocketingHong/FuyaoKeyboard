// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.input.voice.digest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

@Serializable private data class Weight(val bytes: Long, val sha256: String)
@Serializable private data class Architecture(
    val vocab_size: Int, val context_length: Int, val layers: Int, val width: Int,
    val heads: Int = 0, val ffn_width: Int = 0
)
@Serializable private data class Manifest(
    val opset: Int, val input: String, val output: String, val active_vocab: Int,
    val architecture: Architecture, val files: Map<String, Weight>,
    val format: Int = 1, val buckets: List<Int> = emptyList()
)

private val json = Json { ignoreUnknownKeys = true }
private val names = listOf("model.int8.onnx", "model.onnx")
private val variants = mapOf(ModelDevice.Cpu to "model.cpu.onnx", ModelDevice.Gpu to "model.gpu.fp16",
    ModelDevice.Npu to "model.npu.int8")
private const val JOINT = "joint.onnx"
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
    val manifestData = json.decodeFromString<Manifest>(stage.resolve("manifest.json").readText())
    when (manifestData.format) {
        1 -> extract(names.first { name -> entries.any { it.name == base + name } }, 128 * MIB)
        2, 3 -> {
            variants.values.forEach { extract(it, 128 * MIB) }
            if (manifestData.format == 3) extract(JOINT, 8 * MIB)
        }
        else -> error("Unsupported model format")
    }
}

internal data class ModelVariant(val bytes: Long, val sha256: String)

internal data class ModelDetails(
    val layers: Int, val width: Int, val length: Int, val vocabulary: Int, val int8: Boolean,
    val bytes: Long, val sha256: String, val devices: Map<ModelDevice, ModelVariant> = emptyMap()
) {
    val specialized get() = devices.isNotEmpty()
    val format get() = if (specialized) "INT8 / FP16" else if (int8) "INT8" else "FP32"
    val sizeName get() = when (layers to width) {
        4 to 256 -> "Tiny"
        6 to 384 -> "Small"
        8 to 512 -> "Medium"
        10 to 640 -> "Large"
        else -> "$layers×$width"
    }
}

internal class ModelPackage(val file: File, val details: ModelDetails, val tokens: List<String>, val joint: File? = null) {
    val profile by lazy { DeviceProfile.read(checkNotNull(file.parentFile), deviceFingerprint(details.sha256)) }
    val length get() = details.length
    val name get() = "FuyaoKeyboardLM ${details.sizeName} ${details.format}  ${details.sha256.take(12)}"
    fun hardware(device: ModelDevice): File? =
        if (details.specialized && device != ModelDevice.Cpu) file.resolveSibling(variants.getValue(device)) else null

    companion object {
        suspend fun read(dir: File): ModelPackage {
            val manifest = json.decodeFromString<Manifest>(dir.resolve("manifest.json").readText())
            val arch = manifest.architecture
            require(manifest.opset == 18 && manifest.format in 1..3)
            val tokens = json.decodeFromString<List<String>>(dir.resolve("vocabulary.json").readText())
            require(tokens.size == manifest.active_vocab && tokens.size in 5..minOf(16384, arch.vocab_size))
            require(arch.context_length in 2..128 && arch.layers > 0 && arch.width > 0)
            if (manifest.format >= 2) {
                require(manifest.input == "input_ids: int64[t]" &&
                    manifest.output == "logits: float32[selected,active_vocab]" &&
                    manifest.buckets == listOf(1,4,16,32))
                require(arch.layers in listOf(4,6,8,10) && arch.layers == arch.heads &&
                    arch.width == arch.layers * 64 && arch.ffn_width == arch.width * 4 &&
                    arch.context_length == 128 && tokens.size == 8192 && arch.vocab_size == 8192)
                val joint = if (manifest.format == 3) dir.resolve(JOINT) else null
                val expectedFiles = variants.values.toSet() + "vocabulary.json" + listOfNotNull(joint?.name)
                require(manifest.files.keys == expectedFiles)
                if (joint != null) require(joint.length() in 1L..(8L * MIB))
                for ((name, expected) in manifest.files) {
                    val part = dir.resolve(name)
                    require(expected.bytes in 1L..(128L * MIB) && expected.bytes == part.length() &&
                        expected.sha256 == part.digest())
                }
                val devices = variants.mapValues { (device, name) ->
                    val weight = manifest.files.getValue(name)
                    if (device != ModelDevice.Cpu) checkLayout(dir.resolve(name), device, arch)
                    ModelVariant(weight.bytes, weight.sha256)
                }
                val details = ModelDetails(arch.layers, arch.width, 128, 8192, true,
                    devices.values.sumOf { it.bytes } + (joint?.length() ?: 0L), dir.resolve("manifest.json").digest(), devices)
                return ModelPackage(dir.resolve(variants.getValue(ModelDevice.Cpu)), details, tokens, joint)
            }
            require(manifest.input == "input_ids: int64[batch,length]" &&
                manifest.output == "logits: float32[batch,length,active_vocab]")
            val file = names.map(dir::resolve).single { it.isFile }
            val expected = manifest.files.getValue(file.name)
            require(expected.bytes == file.length() && expected.sha256 == file.digest())
            val details = ModelDetails(arch.layers, arch.width, arch.context_length, tokens.size,
                file.name == names.first(), expected.bytes, expected.sha256)
            return ModelPackage(file, details, tokens)
        }

        private fun checkLayout(part: File, device: ModelDevice, arch: Architecture) {
            val bytes = ByteArray(32)
            DataInputStream(part.inputStream()).use { it.readFully(bytes) }
            val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val d = arch.width
            val depth = arch.layers
            require(bytes.copyOf(8).contentEquals("FYKBLM2\u0000".encodeToByteArray()))
            header.position(8)
            val gpu = device == ModelDevice.Gpu
            require(header.int == (if (gpu) 1 else 3) && header.int == depth && header.int == d &&
                header.int == 8192 && header.int == 128 && header.int == depth)
            val common = 32L + 2L * (8192 + 128) * d + 4L * d * (2 * depth + 1)
            val weights = 12L * d * d * depth + 8192L * d
            val channels = 9L * d * depth + 8192
            val tensors = if (gpu) 2 * (weights + channels) else weights + 8 * (channels + 4 * depth + 1)
            require(part.length() == common + tensors)
        }
    }
}
