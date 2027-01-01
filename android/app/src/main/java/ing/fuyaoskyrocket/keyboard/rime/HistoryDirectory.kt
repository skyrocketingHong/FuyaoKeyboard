// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime

import ing.fuyaoskyrocket.keyboard.rime.backup.RimeSyncArchive
import ing.fuyaoskyrocket.keyboard.rime.backup.localSyncDirectory
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.serialization.json.Json

/** The default local sync path is determined by installation.yaml, never by scanning other devices. */
internal fun historyDirectory(root: File): File {
    val installation = root.resolve("installation.yaml")
    require(Files.isRegularFile(installation.toPath(), NOFOLLOW_LINKS) && installation.length() in 1..65536)
    val field = Regex("""(?m)^installation_id[ \t]*:[ \t]*([^\r\n]+)""")
        .findAll(installation.readText()).single().groupValues[1].trim()
    val device = when {
        field.startsWith('"') -> Json.decodeFromString<String>(field)
        field.startsWith('\'') && field.endsWith('\'') && field.length >= 2 ->
            field.substring(1,field.length - 1).replace("''", "'")
        else -> field.substringBefore(" #").trim()
    }
    require(RimeSyncArchive.validDeviceName(device))
    require(Files.isDirectory(root.resolve("sync").toPath(), NOFOLLOW_LINKS))
    return localSyncDirectory(root, "sync/$device").also {
        require(Files.isDirectory(it.toPath(), NOFOLLOW_LINKS))
    }
}
