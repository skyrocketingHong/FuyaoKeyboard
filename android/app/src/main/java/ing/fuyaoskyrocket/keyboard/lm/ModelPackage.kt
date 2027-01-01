// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.input.voice.digest
import ing.fuyaoskyrocket.keyboard.input.voice.sha256
import ing.fuyaoskyrocket.keyboard.BuildConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.zip.ZipFile
import java.util.zip.ZipException
import kotlinx.coroutines.CancellationException

@Serializable private data class Weight(val bytes: Long, val sha256: String)
@Serializable private data class Architecture(
    val vocab_size: Int, val context_length: Int, val layers: Int, val width: Int,
    val heads: Int = 0, val ffn_width: Int = 0, val kv_heads: Int = 0
)
@Serializable private data class Manifest(
    val opset: Int, val input: String, val output: String, val active_vocab: Int,
    val architecture: Architecture, val files: Map<String, Weight>,
    val format: Int = 1, val buckets: List<Int> = emptyList(),
    val language: String = "", val parameters: Int = 0, val model_id: String = "", val input_adapters: List<String> = emptyList(),
    val modelVersion: String = "", val runtime: String = "", val ranker: String = "",
    val searchPolicy: String = "", val debugOnly: Boolean = false,
    val sourceJob: String = "", val sourceStep: Int = 0,
    val capabilities: List<String> = emptyList(), val maxCandidates: Int = 0
)

private val supported = setOf("ranking", "prediction", "correction", "generation", "abbreviation")
private val version = Regex("""(0|[1-9][0-9]*)[.](0|[1-9][0-9]*)[.](0|[1-9][0-9]*)(?:-([A-Za-z0-9-]+(?:[.][A-Za-z0-9-]+)*))?(?:[+][A-Za-z0-9-]+(?:[.][A-Za-z0-9-]+)*)?""")

internal fun supportsModelVersion(value: String): Boolean {
    if (value.length !in 5..128) return false
    val match = version.matchEntire(value) ?: return false
    return match.groupValues[4].split('.').none { it.length > 1 && it.startsWith('0') && it.all(Char::isDigit) }
}

internal enum class ImportProblem { BetaRequired, Incompatible, Damaged, Access, Trial, Dictionary }

internal class ModelImportFailure(val problem: ImportProblem, cause: Throwable? = null) :
    IllegalArgumentException(problem.name, cause)

/** Never include a URI, archive member name or raw exception in the UI. */
internal inline fun <T> importStep(problem: ImportProblem, action: () -> T): T = try {
    action()
} catch (error: Exception) {
    if (error is CancellationException || error is ModelImportFailure) throw error
    val reason = when {
        problem == ImportProblem.Trial -> problem
        error is ZipException || error is EOFException -> ImportProblem.Damaged
        error is IOException || error is SecurityException -> ImportProblem.Access
        else -> problem
    }
    throw ModelImportFailure(reason, error)
}

private fun compatible(condition: Boolean) {
    if (!condition) throw ModelImportFailure(ImportProblem.Incompatible)
}

/** The version identifies weights. Only the runtime, tensor ABI and capabilities select execution. */
private fun Manifest.checkRuntime(allowDebug: Boolean) {
    if (debugOnly) {
        if (!allowDebug) throw ModelImportFailure(ImportProblem.BetaRequired)
        compatible(format == 6 && sourceStep > 0 && sourceJob.isNotBlank())
        compatible(modelVersion.substringBefore('+').contains('-'))
    }
    if (searchPolicy.isNotEmpty()) compatible(format == 6 && searchPolicy == "enhanced-v1")
    compatible(format in 1..6)
    if (format >= 5) {
        compatible(maxCandidates == JointInput.COUNT)
        val expected = if (format == 6) {
            compatible(runtime == "fuyao-gqa-v2" && ranker == "v61")
            val profile = when (architecture.layers) {
                6 -> 1408 to 29_109_232
                12 -> 1344 to 45_630_448
                16 -> 1472 to 60_183_536
                else -> throw ModelImportFailure(ImportProblem.Incompatible)
            }
            compatible(architecture == Architecture(16384, 256, architecture.layers, 512, 8, profile.first, 4))
            compatible(parameters == profile.second)
            supported + "lattice"
        } else {
            compatible(runtime == "fuyao-gqa-v1" && ranker == "v6")
            supported
        }
        compatible(capabilities.size == expected.size && capabilities.toSet() == expected)
        compatible(supportsModelVersion(modelVersion) && parameters > 0)
    } else {
        compatible(runtime.isEmpty() && ranker.isEmpty() && capabilities.isEmpty() && maxCandidates == 0)
        if (format == 4) compatible(parameters == 28088768)
    }
}

private val json = Json { ignoreUnknownKeys = true }
// One reviewed preview was originally exported with debugOnly. Pin its exact manifest,
// which contains the digest and size of every payload. Recheck those payloads in read().
private const val V7_PREVIEW_2 = "7.0.0-preview.2"
private const val V7_MANIFEST = "4dee13107f12ae694f978e8c2ce2aed9c680178e73dcd40212f2e42518503710"

private fun checkedManifest(dir: File, allowDebug: Boolean): Pair<Manifest, ModelChoice> {
    val file = dir.resolve("manifest.json")
    require(!Files.isSymbolicLink(dir.toPath()) && Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS))
    require(file.length() in 1..65536)
    val bytes = file.readBytes()
    val id = bytes.sha256()
    val manifest = json.decodeFromString<Manifest>(bytes.decodeToString(throwOnInvalidSequence = true))
    val preview = manifest.debugOnly && manifest.format == 6 && manifest.modelVersion == V7_PREVIEW_2 &&
        manifest.sourceJob == "fuyao-v7-02" && manifest.sourceStep == 1000 && id == V7_MANIFEST
    if (manifest.modelVersion == V7_PREVIEW_2 && !manifest.debugOnly) throw ModelImportFailure(ImportProblem.Damaged)
    manifest.checkRuntime(allowDebug || preview)
    return manifest to ModelChoice(id, manifest.modelVersion, manifest.debugOnly && !preview, manifest.sourceStep, preview)
}

private val names = listOf("model.int8.onnx", "model.onnx")
private val variants = mapOf(ModelDevice.Cpu to "model.cpu.onnx", ModelDevice.Gpu to "model.gpu.fp16",
    ModelDevice.Npu to "model.npu.int8")
private val extras = mapOf("terms.zip" to 4, "future.onnx" to 12, "costs.json" to 1, "syllables.json" to 1)
private const val JOINT = "joint.onnx"
private const val MIB = 1024 * 1024
internal const val MODEL_ZIP_LIMIT = 448 * MIB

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
internal fun extractModel(zip: File, stage: File, allowDebug: Boolean = BuildConfig.DEBUG) = ZipFile(zip).use { archive ->
    require(zip.length() in 1L..MODEL_ZIP_LIMIT.toLong() && archive.size() in 3..64)
    val entries = archive.entries().asSequence().toList()
    val manifest = entries.singleOrNull { it.name.substringAfterLast('/') == "manifest.json" }
        ?: throw ModelImportFailure(ImportProblem.Incompatible)
    val base = manifest.name.removeSuffix("manifest.json")
    val folder = base.removeSuffix("/")
    require(base.isEmpty() || (folder.isNotEmpty() && !folder.startsWith('.') && '/' !in folder && '\\' !in folder))
    fun extract(name: String, limit: Int) {
        val entry = entries.single { it.name == base + name }
        require(entry.size in 1..limit.toLong())
        archive.getInputStream(entry).use { it.copyBounded(stage.resolve(name), limit) }
    }
    extract("manifest.json", 65536)
    if (entries.any { it.name.startsWith(base + "Decoder.mlpackage/") }) {
        throw ModelImportFailure(ImportProblem.Incompatible)
    }
    val manifestData = checkedManifest(stage, allowDebug).first
    extract("vocabulary.json", MIB)
    when (manifestData.format) {
        1 -> extract(names.first { name -> entries.any { it.name == base + name } }, 128 * MIB)
        2, 3, 4, 5, 6 -> {
            variants.values.forEach { extract(it, 128 * MIB) }
            if (manifestData.format >= 3) extract(JOINT, 8 * MIB)
            if (manifestData.format >= 5) extract(PinyinPaths.FILE, PinyinPaths.LIMIT)
            if (manifestData.format == 6) extract(PinyinPaths.SEARCH, PinyinPaths.SEARCH_BYTES)
            if (manifestData.format >= 4) extras.forEach { (name, size) -> extract(name, size * MIB) }
        }
        else -> error("Unsupported model format")
    }
}

internal data class ModelVariant(val bytes: Long, val sha256: String)

internal data class ModelDetails(
    val layers: Int, val width: Int, val length: Int, val vocabulary: Int, val int8: Boolean,
    val bytes: Long, val sha256: String, val devices: Map<ModelDevice, ModelVariant> = emptyMap(),
    val resourceVersion: Int = 0, val priorResources: Boolean = false, val vocabularyHash: String = "",
    val packageFormat: Int = 1, val modelVersion: String = "",
    val knowledgeVersion: Int? = null, val priorKnowledge: Boolean = false
) {
    val unified get() = length == 256 && specialized
    val graphCode get() = if (unified) 4000 + layers else layers
    val specialized get() = devices.isNotEmpty()
    val format get() = if (specialized) "INT8 / FP16" else if (int8) "INT8" else "FP32"
    val displayName get() = listOfNotNull("FuyaoKeyboardLM", modelVersion.ifBlank { null },
        sizeName, "(Format $packageFormat, $format)").joinToString(" ")
    val sizeName get() = if (unified) "zh-Hans" else when (layers to width) {
        4 to 256 -> "Tiny"
        6 to 384 -> "Small"
        8 to 512 -> "Medium"
        10 to 640 -> "Large"
        else -> "$layers×$width"
    }
}

internal class ModelPackage(val file: File, val details: ModelDetails, val tokens: List<String>, val joint: File? = null,
                            val codec: HybridCodec? = null, val terms: TermUpdates? = null) {
    val future get() = if (codec != null) file.resolveSibling("future.onnx") else null
    val profile by lazy { DeviceProfile.read(checkNotNull(file.parentFile), deviceFingerprint(details.sha256)) }
    val length get() = details.length
    val name get() = "FuyaoKeyboardLM ${details.sizeName} ${details.format}  ${details.sha256.take(12)}"
    fun hardware(device: ModelDevice): File? =
        if (details.specialized && device != ModelDevice.Cpu) file.resolveSibling(variants.getValue(device)) else null

    companion object {
        /** For the picker only. Every selected package still passes read() and an inference smoke test. */
        fun describe(dir: File, allowDebug: Boolean = BuildConfig.DEBUG): ModelChoice =
            checkedManifest(dir, allowDebug).second

        suspend fun read(dir: File, knowledge: KnowledgeStore.Snapshot? = null,
                         allowDebug: Boolean = BuildConfig.DEBUG): ModelPackage {
            val (manifest, choice) = checkedManifest(dir, allowDebug)
            val arch = manifest.architecture
            compatible(manifest.opset == 18)
            val tokens = json.decodeFromString<List<String>>(dir.resolve("vocabulary.json").readText())
            require(tokens.size == manifest.active_vocab && tokens.size in 5..minOf(16384, arch.vocab_size))
            val unified = manifest.format >= 4
            val dynamic = knowledge?.takeIf { manifest.format == 6 }
            val graph = if (manifest.format >= 5) dir.resolve(PinyinPaths.FILE) else null
            val search = if (manifest.format == 6) dir.resolve(PinyinPaths.SEARCH) else null
            compatible(arch.context_length in 2..(if (unified) 256 else 128) && arch.layers > 0 && arch.width > 0)
            if (manifest.format >= 2) {
                compatible(manifest.input == "input_ids: int64[t]" &&
                    manifest.output == "logits: float32[selected,active_vocab]" &&
                    manifest.buckets == listOf(1,4,16,32))
                if (unified) {
                    compatible(manifest.language == "zh-Hans" && manifest.model_id == "FuyaoKeyboardLM")
                    compatible(manifest.input_adapters.toSet() == setOf("pinyin","flypy","t9","text_only"))
                    require(tokens.size == 16384)
                    if (manifest.format < 6) compatible(arch == Architecture(16384,256,6,512,8,1408,4))
                } else compatible(arch.layers in listOf(4,6,8,10) && arch.layers == arch.heads &&
                    arch.width == arch.layers * 64 && arch.ffn_width == arch.width * 4 &&
                    arch.context_length == 128 && tokens.size == 8192 && arch.vocab_size == 8192)
                val joint = if (manifest.format >= 3) dir.resolve(JOINT) else null
                val expectedFiles = variants.values.toSet() + "vocabulary.json" + listOfNotNull(joint?.name, graph?.name, search?.name) +
                    if (unified) extras.keys else emptySet()
                require(manifest.files.keys == expectedFiles)
                if (joint != null) require(joint.length() in 1L..(8L * MIB))
                if (graph != null) require(graph.length() in 1L..PinyinPaths.LIMIT.toLong())
                if (search != null) require(search.length() == PinyinPaths.SEARCH_BYTES.toLong())
                for ((name, expected) in manifest.files) {
                    val part = dir.resolve(name)
                    require(expected.bytes in 1L..((extras[name] ?: 128).toLong() * MIB) && expected.bytes == part.length() &&
                        expected.sha256 == part.digest())
                }
                val devices = variants.mapValues { (device, name) ->
                    val weight = manifest.files.getValue(name)
                    if (device != ModelDevice.Cpu) checkLayout(dir.resolve(name), device, arch)
                    ModelVariant(weight.bytes, weight.sha256)
                }
                val codec = if (unified) HybridCodec(tokens,
                    json.decodeFromString(dir.resolve("costs.json").readText()),
                    json.decodeFromString(dir.resolve("syllables.json").readText()), graph?.let {
                        // The preview exercises the new search policy with a standard-size, validated graph.
                        val preview = manifest.format == 6 && arch.layers == 6 && manifest.modelVersion == "7.0.0-preview.1"
                        PinyinPaths.read(it, search, dynamic?.lexicon, enhancedSearch = manifest.searchPolicy == "enhanced-v1" || preview || dynamic != null)
                    }) else null
                val updates = if (unified) TermUpdates(dir, manifest.files.getValue("vocabulary.json").sha256) else null
                if (updates != null) codec?.extra = updates.current.entries
                val details = ModelDetails(arch.layers, arch.width, arch.context_length, tokens.size, true,
                    devices.values.sumOf { it.bytes } + (joint?.length() ?: 0L) + (manifest.files["future.onnx"]?.bytes ?: 0L) +
                        (graph?.length() ?: 0) + (search?.length() ?: 0),
                    choice.id, devices, updates?.current?.version ?: 0, updates?.previous == true,
                    manifest.files.getValue("vocabulary.json").sha256, manifest.format, manifest.modelVersion,
                    dynamic?.lexicon?.version, dynamic?.rollback == true)
                return ModelPackage(dir.resolve(variants.getValue(ModelDevice.Cpu)), details, tokens, joint, codec, updates)
            }
            compatible(manifest.input == "input_ids: int64[batch,length]" &&
                manifest.output == "logits: float32[batch,length,active_vocab]")
            val file = names.map(dir::resolve).single { it.isFile }
            val expected = manifest.files.getValue(file.name)
            require(expected.bytes == file.length() && expected.sha256 == file.digest())
            val details = ModelDetails(arch.layers, arch.width, arch.context_length, tokens.size,
                file.name == names.first(), expected.bytes, expected.sha256, vocabularyHash = dir.resolve("vocabulary.json").digest())
            return ModelPackage(file, details, tokens)
        }

        private fun checkLayout(part: File, device: ModelDevice, arch: Architecture) {
            val bytes = ByteArray(32)
            DataInputStream(part.inputStream()).use { it.readFully(bytes) }
            val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val d = arch.width
            val depth = arch.layers
            val unified = arch.context_length == 256
            val magic = if (unified) "FYKBLM4\u0000" else "FYKBLM2\u0000"
            require(bytes.copyOf(8).contentEquals(magic.encodeToByteArray()))
            header.position(8)
            val gpu = device == ModelDevice.Gpu
            require(header.int == (if (gpu) 1 else 3) && header.int == depth && header.int == d &&
                header.int == arch.vocab_size && header.int == arch.context_length && header.int == arch.heads)
            val common = 32L + 2L * (arch.vocab_size + if (unified) 0 else 128) * d + 4L * d * (2 * depth + 1)
            val weights = if (unified) (3L*d + 3L*arch.ffn_width)*d*depth + 16384L*d else 12L*d*d*depth + 8192L*d
            val channels = if (unified) (4L*d + 2L*arch.ffn_width)*depth + 16384 else 9L*d*depth + 8192
            val tensors = if (gpu) 2 * (weights + channels) else weights + 8 * (channels + 4 * depth + 1)
            require(part.length() == common + tensors)
        }
    }
}


// Frozen manifest digests from the reviewed zh-Hans releases. Other legacy
// packages require an explicit language selection per digest.
private val legacyHans = setOf(
    "00c74e65fc7f36d8b99a195d6a7c313f6d1ed3176ee612d046f30b2982c91c8d",
    "3792f501161ae09315b2d07b19c3fdcb11136215926a4a48979af680bf198fc5",
    "3ac9ec51baa5dfb3efeea026bd16a86ddcea35f779bfd58266d05166dfe1ecae",
    "49d3cf7f5d450eb0eb5060e0ad07c1398200de0c2695654927db5a9ac6c8a7b5",
    "640581c17562b85e37872ccbf08c40b7aba8106aebf621ea57b752df6d1c6c9d",
    "8dd3567c6fa8262fad60774891340f1c8555af694a51e232c7dd25f49fe1411f",
    "995dccfa541fbe2c33ce68aa017cb04583c9d4ddd91d05b8ede693b6493af43b",
    "996bc597ad5df0be25375601df57cb74cdfa8e1446eaca69911592e8c51f3324",
    "9fd47a3ff94ad48d4406601ab46c310d90eb7bef38e0c0a2761e7786fa5878f2",
    "a4efbfef213f14b9edb297bc7b2357e05ebb1b83cfc121136efaec000a1580f0",
    "ac35a90da9c51bd21de596690b2488bc6a1d62a816407b250fff5c21f27e9143",
    "af6995c27996410af73e268217c6f11d6af1c3b40f2524f371f3cbdd63cfeb22",
    "c8a14d03d4310f2c6de8b2933a6581026af83aea00ffd0088783a3c862cd35bc",
    "da326bac16a6fcb691b8d363b265a280e14d98750df24481fa2806706f8caffe",
    "dcd36fa1dfc136512ac1b71cfbf744dfd72628e621d6126578e29ead12c7352e",
    "e11599cbff140a7f0ecebcc6850ca47e6ee396e0f705faa16a088bb55b370bf1",
)
internal val ModelDetails.declaredHans get() = unified || sha256 in legacyHans
