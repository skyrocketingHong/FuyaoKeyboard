/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Streams a selected document tree into the same validated package format as a ZIP import. */
internal suspend fun writeDirectoryPackage(resolver: ContentResolver, tree: Uri, target: File) {
    data class Folder(val id: String, val path: String, val depth: Int)

    val fields = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
    val rootId = DocumentsContract.getTreeDocumentId(tree)
    val folders = ArrayDeque<Folder>()
    folders.add(Folder(rootId, "", 0))
    val seenFolders = hashSetOf(rootId)
    val context = currentCoroutineContext()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var entriesSeen = 0
    var bytesWritten = 0L
    var hasFiles = false

    ZipOutputStream(target.outputStream().buffered()).use { zip ->
        while (folders.isNotEmpty()) {
            context.ensureActive()
            val folder = folders.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder.id)
            val cursor = resolver.query(children, fields, null, null, null)
                ?: throw IOException("Cannot read the selected directory")
            cursor.use {
                while (it.moveToNext()) {
                    context.ensureActive()
                    if (++entriesSeen > MAX_PACKAGE_ENTRIES) throw InvalidPackageException("Too many documents")
                    val id = it.getString(0) ?: throw IOException("A document has no identifier")
                    val name = it.getString(1) ?: throw IOException("A document has no name")
                    if ('/' in name || canonicalRelativePath(name) != name) {
                        throw InvalidPackageException("Invalid document name '$name'")
                    }
                    val path = folder.path + name
                    if (isProtectedPath(path) || path == RimeConfigInstaller.VERSION_MARKER_FILE) continue
                    if (it.getString(2) == Document.MIME_TYPE_DIR) {
                        if (folder.depth >= 64 || !seenFolders.add(id)) {
                            throw InvalidPackageException("Invalid directory structure at '$path'")
                        }
                        folders.add(Folder(id, "$path/", folder.depth + 1))
                        continue
                    }
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    val stream = resolver.openInputStream(uri) ?: throw IOException("Cannot read '$path'")
                    stream.use { input ->
                        zip.putNextEntry(ZipEntry(path))
                        while (true) {
                            context.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            bytesWritten += count
                            if (bytesWritten > MAX_PACKAGE_CONTENT_BYTES) {
                                throw InvalidPackageException("Directory exceeds the size limit")
                            }
                            zip.write(buffer, 0, count)
                        }
                        zip.closeEntry()
                    }
                    hasFiles = true
                }
            }
        }
    }
    if (!hasFiles) throw InvalidPackageException("The selected directory contains no configuration files")
}
