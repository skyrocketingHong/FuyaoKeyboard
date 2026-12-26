// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import ing.fuyaoskyrocket.keyboard.input.voice.digest
import ing.fuyaoskyrocket.keyboard.utils.appContext
import java.security.MessageDigest
import java.io.File
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** A flat, explicitly granted tree. Never use provider filenames as local paths. */
internal class SyncFolder(private val tree: Uri) {
    private val resolver get() = appContext.contentResolver
    private val root = DocumentsContract.getTreeDocumentId(tree)
    private val parent = DocumentsContract.buildDocumentUriUsingTree(tree, root)

    init {
        require(tree.scheme == ContentResolver.SCHEME_CONTENT && DocumentsContract.isTreeUri(tree))
    }

    private suspend fun documents(): Map<String, Uri> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, root)
        val fields = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val found = mutableMapOf<String, Uri>()
        val context = currentCoroutineContext()
        val cursor = resolver.query(children, fields, null, null, null) ?: throw IOException()
        cursor.use {
            check(!it.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            while (it.moveToNext()) {
                context.ensureActive()
                check(it.position < 50000)
                val name = it.getString(1) ?: continue
                if (!name.startsWith("fuyao-", true) && !name.startsWith("FuyaoKeyboard-")) continue
                if (it.getString(2) == Document.MIME_TYPE_DIR) continue
                val id = requireNotNull(it.getString(0))
                check(id != root && found.put(name, DocumentsContract.buildDocumentUriUsingTree(tree, id)) == null)
            }
        }
        return found
    }

    suspend fun names() = documents().keys

    suspend fun read(name: String, destination: File, limit: Long) {
        val document = documents().getValue(name)
        val context = currentCoroutineContext()
        resolver.openInputStream(document)?.use { input ->
            destination.outputStream().use { out ->
                var count = 0L
                val buffer = ByteArray(65536)
                while (true) {
                    context.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    count += n
                    require(count <= limit)
                    out.write(buffer, 0, n)
                }
                require(count > 0)
            }
        } ?: throw IOException()
    }

    suspend fun write(name: String, source: File) {
        require(name.matches(Regex("[a-zA-Z0-9.-]{1,160}")) && name !in names())
        // An interrupted or cancelled write must not announce a partial generation to peers.
        val staging = if (name.endsWith(".head")) "fuyao-" + java.util.UUID.randomUUID() + ".part" else name
        val uri = DocumentsContract.createDocument(resolver, parent, "application/octet-stream", staging)
            ?: throw IOException()
        try {
            check(uri.authority == tree.authority && documents()[staging] == uri)
            val context = currentCoroutineContext()
            resolver.openOutputStream(uri, "wt")?.use { output ->
                source.inputStream().use { input ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        context.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                    }
                }
            } ?: throw IOException()
            val expected = source.digest()
            resolver.openInputStream(uri)?.use {
                BackupTransfer.verify(it, source.length(), expected) { context.ensureActive() }
            } ?: throw IOException()
            if (staging != name) {
                context.ensureActive()
                check(name !in names())
                val published = DocumentsContract.renameDocument(resolver, uri, name) ?: throw IOException()
                check(published.authority == tree.authority && documents()[name] == published)
            }
        } catch (failure: Throwable) {
            withContext(NonCancellable) {
                runCatching {
                    if (uri.authority == tree.authority && documents()[staging] == uri)
                        DocumentsContract.deleteDocument(resolver, uri)
                }
            }
            throw failure
        }
    }

    suspend fun matches(name: String, expectedDigest: String) = verified(name, expectedDigest) != null

    private suspend fun verified(name: String, expectedDigest: String): Uri? {
        require(name.matches(Regex("FuyaoKeyboard-[a-f0-9]{32}-[0-9]+[.]fkb")))
        val document = documents()[name] ?: return null
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        val context = currentCoroutineContext()
        resolver.openInputStream(document)?.use { input ->
            var size = 0L
            while (true) {
                context.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                size += n
                require(size <= 0xfffffffeL)
                hash.update(buffer, 0, n)
            }
        } ?: return null
        if (hash.digest().toHexString() != expectedDigest || documents()[name] != document) return null
        return document
    }

    suspend fun delete(name: String, expectedDigest: String): Boolean {
        val document = verified(name, expectedDigest) ?: return false
        check(DocumentsContract.deleteDocument(resolver, document))
        return true
    }
}
