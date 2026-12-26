// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.UUID

/** Keep each original on its own volume. The journal is private, never read from a backup. */
internal class RestoreTransaction(private val root: File) {
    @Serializable private data class Plan(val id: String, val paths: Map<String, Boolean>) {
        fun old(file: File) = file.resolveSibling(".fk-$id-old-" + file.name)
        fun next(file: File) = file.resolveSibling(".fk-$id-next-" + file.name)
    }
    private val pending = root.resolve("restore-pending.json")
    private val finished = root.resolve("restore-finished.json")
    private val targets = linkedMapOf<File, File?>()

    fun put(target: File, source: File?) {
        require(target.canonicalFile == target.absoluteFile && target !in targets)
        if (source != null) require(source.exists())
        targets[target] = source
    }

    private fun move(source: File, target: File) {
        Files.move(source.toPath(), target.toPath(), ATOMIC_MOVE)
    }

    fun recover(committed: (String) -> Boolean) {
        if (pending.exists()) {
            val plan = Json.decodeFromString<Plan>(pending.readText())
            if (!committed(plan.id)) {
                for ((path, existed) in plan.paths.entries.reversed()) {
                    val target = File(path)
                    val old = plan.old(target)
                    if (old.exists() || !existed) {
                        check(target.deleteRecursively())
                        if (existed) move(old, target)
                    }
                }
            }
            move(pending, finished)
        }
        if (finished.exists()) {
            val plan = Json.decodeFromString<Plan>(finished.readText())
            for (path in plan.paths.keys) {
                check(plan.old(File(path)).deleteRecursively())
                check(plan.next(File(path)).deleteRecursively())
            }
            check(finished.delete())
        }
    }

    fun apply(committed: (String) -> Boolean, commit: (String) -> Unit) {
        recover(committed)
        val plan = Plan(UUID.randomUUID().toString(), targets.keys.associate {
            require(!Files.isSymbolicLink(it.toPath()))
            it.absolutePath to Files.exists(it.toPath(), NOFOLLOW_LINKS)
        })
        val temp = root.resolve("restore-writing.json")
        temp.outputStream().use {
            it.write(Json.encodeToString(plan).encodeToByteArray())
            it.fd.sync()
        }
        move(temp, pending)
        try {
            for ((target, source) in targets) {
                Files.createDirectories(target.parentFile!!.toPath())
                if (source != null) check(source.copyRecursively(plan.next(target)))
            }
            for ((target, source) in targets) {
                if (plan.paths.getValue(target.absolutePath)) move(target, plan.old(target))
                if (source != null) move(plan.next(target), target)
            }
            commit(plan.id)
            move(pending, finished)
        } catch (failure: Throwable) {
            try {
                recover(committed)
            } catch (rollback: Exception) {
                failure.addSuppressed(rollback)
                throw UserDataManager.RollbackFailed(failure)
            }
            throw failure
        }
        // Publication is complete. A cleanup failure can be retried at startup.
        runCatching { recover(committed) }
    }
}
