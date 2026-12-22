// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.voice.digest
import ing.fuyaoskyrocket.keyboard.lm.*
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DevicePackageTest {
    @get:Rule val temp = TemporaryFolder()

    private fun tensor(file: File, backend: Int, size: Long) {
        RandomAccessFile(file, "rw").use {
            it.setLength(size)
            it.write(ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("FYKBLM2\u0000".encodeToByteArray())
                for (value in listOf(backend, 4, 256, 8192, 128, 4)) putInt(value)
            }.array())
        }
    }

    @Test fun validateAllLayoutsBeforeReplacingAnyModel() = runBlocking {
        val dir = temp.newFolder()
        val vocabulary = dir.resolve("vocabulary.json")
        val characters = (0 until 8188).joinToString(",") { "\"${(0x4e00+it).toChar()}\"" }
        vocabulary.writeText("""["<pad>","<unk>","<bos>","<eos>",$characters]""")
        val cpu = dir.resolve("model.cpu.onnx").apply { writeBytes(byteArrayOf(1)) }
        val gpu = dir.resolve("model.gpu.fp16")
        val npu = dir.resolve("model.npu.int8")
        tensor(gpu, 1, 14789664)
        tensor(npu, 3, 9651368)
        val files = listOf(cpu,gpu,npu,vocabulary)
        val manifest = dir.resolve("manifest.json")
        suspend fun describe(format: Int = 2, parts: List<File> = files) {
            val info = parts.map {
                """"${it.name}":{"bytes":${it.length()},"sha256":"${it.digest()}"}"""
            }
            manifest.writeText("""{"format":$format,"opset":18,"input":"input_ids: int64[t]",
                "output":"logits: float32[selected,active_vocab]","buckets":[1,4,16,32],
                "architecture":{"vocab_size":8192,"context_length":128,"layers":4,"width":256,"heads":4,"ffn_width":1024},
                "active_vocab":8192,"files":{${info.joinToString(",")}}}""")
        }
        describe()
        val zip = temp.newFile()
        fun archive(parts: List<File>) = ZipOutputStream(zip.outputStream()).use { dst ->
            for (part in parts + manifest) {
                dst.putNextEntry(ZipEntry("bundle/${part.name}"))
                part.inputStream().use { it.copyTo(dst) }
                dst.closeEntry()
            }
        }
        archive(files)
        val stage = temp.newFolder()
        extractModel(zip,stage)
        val pack = ModelPackage.read(stage)
        assertEquals(cpu.name, pack.file.name)
        assertNull(pack.hardware(ModelDevice.Cpu))
        assertEquals(gpu.name, pack.hardware(ModelDevice.Gpu)?.name)
        assertEquals(npu.name, pack.hardware(ModelDevice.Npu)?.name)
        assertEquals(3,pack.details.devices.size)
        assertEquals(manifest.digest(),pack.details.sha256)
        val graph = dir.resolve("joint.onnx").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        describe(3, files + graph)
        archive(files + graph)
        val joint = temp.newFolder()
        extractModel(zip, joint)
        assertEquals("joint.onnx", ModelPackage.read(joint).joint?.name)
        joint.resolve("joint.onnx").writeBytes(byteArrayOf(3, 2, 1))
        assertTrue(runCatching { ModelPackage.read(joint) }.isFailure)
        archive(files)
        assertTrue(runCatching { extractModel(zip, temp.newFolder()) }.isFailure)
        describe()
        archive(files - gpu)
        assertTrue(runCatching { extractModel(zip,temp.newFolder()) }.isFailure)
        tensor(npu, 1, npu.length())
        assertTrue(runCatching { ModelPackage.read(dir) }.isFailure)
        describe()
        assertTrue(runCatching { ModelPackage.read(dir) }.isFailure)
        tensor(npu, 3, npu.length()-1)
        describe()
        assertTrue(runCatching { ModelPackage.read(dir) }.isFailure)
        assertEquals(pack.details, ModelPackage.read(stage).details)
    }
}
