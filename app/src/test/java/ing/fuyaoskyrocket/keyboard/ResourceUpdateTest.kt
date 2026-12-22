// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.lm.*
import java.io.File
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class ResourceUpdateTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun signedUpdatesMustMatchTheActiveVocabularyAndPermitRollback() = runBlocking {
        val dir = temp.newFolder()
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        fun pack(file: File, version: Int, vocab: String="abc", corrupt: Boolean=false): File {
            val data = """{"language":"zh-Hans","vocabulary":"$vocab","version":$version,"terms":[["domain","shengwen","声纹",1500]]}""".encodeToByteArray()
            val sig=Signature.getInstance("SHA256withRSA").run { initSign(key.private);update(data);sign() }
            if (corrupt) data[1]=0
            ZipOutputStream(file.outputStream()).use { zip ->
                for ((name,bytes) in mapOf("overlay.json" to data,"overlay.sig" to sig,"publisher.der" to key.public.encoded)) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            return file
        }
        pack(dir.resolve("terms.zip"),1)
        val first=TermUpdates(dir,"abc")
        assertTrue(runCatching { first.apply(pack(temp.newFile(),2,corrupt=true)) }.isFailure)
        assertTrue(runCatching { first.apply(pack(temp.newFile(),2,"other")) }.isFailure)
        first.apply(pack(temp.newFile(),2))
        val next=TermUpdates(dir,"abc")
        assertEquals(2,next.current.version)
        assertEquals(1500,next.current.entries["shengwen"]?.get("声纹"))
        assertTrue(runCatching { next.apply(pack(temp.newFile(),1)) }.isFailure)
        next.apply(null)
        assertEquals(1,TermUpdates(dir,"abc").current.version)
    }
}
