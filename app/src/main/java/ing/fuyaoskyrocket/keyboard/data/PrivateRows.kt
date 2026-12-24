// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import java.io.ByteArrayOutputStream

/** Frame complete JSON values, never plaintext files. Single arrays retain the 27.2 layout. */
internal class PrivateRows(private val emit: (String, ByteArray) -> Unit) : AutoCloseable {
    private val buffer = object : ByteArrayOutputStream() {
        fun wipe() { buf.fill(0); reset() }
    }
    private var index = 0
    fun append(json: String) {
        val bytes = json.encodeToByteArray()
        try {
            require(bytes.size <= (32 shl 20) - 2)
            if (buffer.size() > 0 && buffer.size() + bytes.size + 2 > (8 shl 20)) flush(false)
            buffer.write(if (buffer.size() == 0) '['.code else ','.code)
            buffer.write(bytes)
        } finally {
            bytes.fill(0)
        }
    }

    fun finish() {
        if (buffer.size() > 0) flush(true)
    }

    private fun flush(last: Boolean) {
        buffer.write(']'.code)
        val name = if (last && index == 0) "data" else "rows-${index++}"
        emit(name, buffer.toByteArray())
        buffer.wipe()
    }

    override fun close() = buffer.wipe()
}
