/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime

import java.io.File
import java.nio.file.Files

/** Installed copies come from the APK. The removal list lives outside the replaceable asset tree. */
internal class BundledSchemas(
    dataDir: File,
    private val packagedIds: Set<String>,
    private val loadSchema: (String) -> String
) {
    private val installed = RimeFiles(dataDir.resolve(ASSET_DIR))
    private val state = RimeFiles(dataDir)

    @Volatile
    var removed: Set<String> = if (state.exists(REMOVAL_LIST)) {
        state.read(REMOVAL_LIST).lineSequence().filter { it in packagedIds }.toSet()
    } else emptySet()
        private set

    fun synchronize() = install(removed)

    fun replaceRemoved(ids: Set<String>) {
        require(packagedIds.containsAll(ids))
        if (ids == removed) return
        try {
            install(ids)
            state.write(REMOVAL_LIST, ids.sorted().joinToString("\n"))
            removed = ids.toSet()
        } catch (error: Exception) {
            runCatching { install(removed) }.exceptionOrNull()?.let(error::addSuppressed)
            throw error
        }
    }

    private fun install(ids: Set<String>) {
        for (id in packagedIds) {
            val name = "$id.schema.yaml"
            if (id in ids && id !in REVERSE_LOOKUP_SOURCES) {
                Files.deleteIfExists(installed.rootDir.resolve(name).toPath())
            } else if (!installed.exists(name)) {
                installed.write(name, loadSchema(name))
            }
        }
    }

    companion object {
        const val ASSET_DIR = "usr/share/rime-data"
        private const val REMOVAL_LIST = "removed-rime-schemas.txt"

        // These two schemas compile each other's reverse lookup. Other Luna variants also include the base.
        private val REVERSE_LOOKUP_SOURCES = setOf("luna_pinyin", "stroke")
    }
}

/** A user-installed copy takes precedence over the removal of the bundled copy with the same ID. */
internal fun removedSchemaIds(removed: Set<String>, available: List<RimeSchemaInfo>): Set<String> =
    removed - available.filter { it.location == RimeSchemaLocation.USER }.map { it.schemaId }
