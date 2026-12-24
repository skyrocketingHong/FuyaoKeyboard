// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.sync.Mutex

internal object BackupTransfer {
    // Settings and external Rime intents can be hosted by different activities.
    val gate = Mutex()

    fun verify(input: InputStream, size: Long, expected: String, progress: (Long) -> Unit) {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(128 * 1024)
        var count = 0L
        while (true) {
            val length = input.read(buffer)
            if (length < 0) break
            count += length
            check(count <= size)
            hash.update(buffer, 0, length)
            progress(count)
        }
        check(count == size && hash.digest().toHexString() == expected)
    }
}

internal fun UserDataManager.Preview.hasSchema() = UserDataPart.External in available && items.any {
    it.part == UserDataPart.External && it.size > 0 && it.path.startsWith("data/rime/") &&
        it.path.count { c -> c == '/' } == 2 && it.path.endsWith(".schema.yaml")
}
