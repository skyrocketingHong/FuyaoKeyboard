/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.backup

import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.nio.file.Files

// librime writes a flat installation.yaml. Replace just its top-level id, preserving the other fields.
internal fun renameInstallation(original: String, device: String): String {
    require(RimeSyncArchive.validDeviceName(device))
    val key = Regex("""(?m)^installation_id[ \t]*:[^\r\n]*""")
    val id = key.findAll(original).singleOrNull() ?: error("Invalid Rime installation metadata")
    return original.replaceRange(id.range, "installation_id: ${JsonPrimitive(device)}")
}

// On first deployment librime can still report the relative default until its first sync.
internal fun localSyncDirectory(root: File, nativePath: String): File {
    val native = File(nativePath)
    require(RimeSyncArchive.validDeviceName(native.name))
    val directory = if (native.isAbsolute) native else {
        require(native.parent == "sync")
        root.resolve(native)
    }
    val canonicalRoot = root.canonicalFile.toPath()
    val canonical = directory.canonicalFile.toPath()
    require(canonical.startsWith(canonicalRoot) && canonical.parent != canonicalRoot)
    require(!Files.isSymbolicLink(directory.toPath()))
    return directory
}
