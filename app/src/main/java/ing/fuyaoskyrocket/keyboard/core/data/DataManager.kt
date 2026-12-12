/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.core.data

import kotlinx.serialization.json.Json
import ing.fuyaoskyrocket.keyboard.BuildConfig
import ing.fuyaoskyrocket.keyboard.rime.BundledSchemas
import ing.fuyaoskyrocket.keyboard.utils.FileUtil
import ing.fuyaoskyrocket.keyboard.utils.appContext
import java.io.File
import java.nio.file.Files
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object DataManager {
    private val lock = ReentrantLock()
    private val json = Json { prettyPrint = true }

    val dataDir: File = appContext.createDeviceProtectedStorageContext().dataDir

    private val builtIns by lazy {
        val assets = appContext.assets
        val ids = assets.list(BundledSchemas.ASSET_DIR).orEmpty()
            .filter { it.endsWith(".schema.yaml") }
            .map { it.removeSuffix(".schema.yaml") }
            .toSet()
        BundledSchemas(dataDir, ids) { name ->
            assets.open("${BundledSchemas.ASSET_DIR}/$name").bufferedReader().use { it.readText() }
        }
    }

    internal val packagedRimeSchemas: Set<String> get() = builtIns.packagedIds
    val removedRimeSchemas: Set<String> get() = builtIns.removed

    fun setRemovedRimeSchemas(ids: Set<String>) = lock.withLock { builtIns.replaceRemoved(ids) }

    fun sync() = lock.withLock {
        val marker = dataDir.resolve(BuildConfig.DATA_DESCRIPTOR_NAME)
        val old = runCatching { json.decodeFromString<DataDescriptor>(marker.readText()) }
            .getOrElse { DataDescriptor("", emptyMap()) }
        val current = appContext.assets.open(BuildConfig.DATA_DESCRIPTOR_NAME)
            .bufferedReader().use { json.decodeFromString<DataDescriptor>(it.readText()) }

        if (old.sha256 != current.sha256) {
            val obsoleteFiles = old.files.filter { (path, digest) ->
                val replacement = current.files[path]
                replacement == null || replacement.isEmpty() != digest.isEmpty()
            }
            (obsoleteFiles.keys + (old.symlinks.keys - current.symlinks.keys))
                .sortedByDescending { path -> path.count { it == '/' } }
                .forEach(::removePath)

            current.files.filter { (path, digest) -> digest.isNotEmpty() && old.files[path] != digest }
                .keys.forEach { path ->
                    appContext.assets.open(path).use { input ->
                        val file = dataDir.resolve(path)
                        file.parentFile?.mkdirs()
                        file.outputStream().use { input.copyTo(it) }
                    }
                }
            current.symlinks.filter { (path, source) -> old.symlinks[path] != source }
                .forEach { (path, source) ->
                    removePath(path)
                    val link = dataDir.resolve(path)
                    link.parentFile?.mkdirs()
                    FileUtil.symlink(dataDir.resolve(source), link).getOrThrow()
                }
            marker.writeText(json.encodeToString(current))
        }
        builtIns.synchronize()

        // Remove packaged assets from installations that used credential protected storage.
        val oldDataDir = appContext.dataDir
        val oldMarker = oldDataDir.resolve(BuildConfig.DATA_DESCRIPTOR_NAME)
        if (oldDataDir != dataDir && oldMarker.exists()) {
            oldDataDir.resolve("README.md").delete()
            oldDataDir.resolve("usr").deleteRecursively()
            oldMarker.delete()
        }
    }

    private fun removePath(path: String) {
        val file = dataDir.resolve(path)
        if (Files.isSymbolicLink(file.toPath())) Files.delete(file.toPath())
        else FileUtil.removeFile(file).getOrThrow()
    }

    fun deleteAndSync() = lock.withLock {
        removePath(BuildConfig.DATA_DESCRIPTOR_NAME)
        removePath("README.md")
        removePath("usr")
        sync()
    }
}
