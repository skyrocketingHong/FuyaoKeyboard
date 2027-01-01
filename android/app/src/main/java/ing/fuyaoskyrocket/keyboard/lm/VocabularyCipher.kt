// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Bulk import and browsing must not make two Android KeyStore round trips per word.
 * Keep only a KeyStore-wrapped data key in the database. Each value uses a fresh GCM IV
 * and its own row identity as authenticated data. Old individually sealed values remain readable. */
internal class VocabularyCipher(private val key: SecretKey) {
    fun seal(id: String, text: String): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.ENCRYPT_MODE,key)
        updateAAD(id.encodeToByteArray())
        check(iv.size == 12)
        header + iv + doFinal(text.encodeToByteArray())
    }

    fun open(id: String, bytes: ByteArray): String {
        if (bytes.size < header.size || !header.indices.all { header[it] == bytes[it] })
            return TermCipher.open(id,bytes)
        val offset = header.size + 12
        require(bytes.size >= offset + 16)
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,bytes,header.size,12))
            updateAAD(id.encodeToByteArray())
            doFinal(bytes,offset,bytes.size-offset).decodeToString(throwOnInvalidSequence = true)
        }
    }

    companion object {
        private val header = "FYVOCAB2".encodeToByteArray()
        const val KEY = "vocabulary-key-v2"

        fun load(wrapped: String?, save: (String) -> Unit): VocabularyCipher {
            val raw = if (wrapped == null) KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().encoded
                else TermCipher.openBytes(KEY,wrapped.hexToByteArray())
            return try {
                require(raw.size == 32)
                if (wrapped == null) save(TermCipher.sealBytes(KEY,raw).toHexString())
                VocabularyCipher(SecretKeySpec(raw,"AES"))
            } finally { raw.fill(0) }
        }
    }
}
