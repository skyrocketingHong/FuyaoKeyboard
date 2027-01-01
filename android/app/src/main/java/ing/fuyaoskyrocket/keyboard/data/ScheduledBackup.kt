// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.input.voice.digest
import ing.fuyaoskyrocket.keyboard.input.voice.sha256
import ing.fuyaoskyrocket.keyboard.lm.PersonalBackup
import ing.fuyaoskyrocket.keyboard.rime.backup.BackupProtection
import kotlinx.coroutines.CancellationException
import java.io.File

/** Hash the exact selected snapshots before any randomized encryption. ModelPackage.read
 * already validated the immutable weights against their manifest. Include active pointers,
 * vocabulary and independently installed term overlays, without re-reading all weights. */
internal suspend fun backupFingerprint(
    selected: Set<BackupPart>, snapshot: File, payloads: Map<BackupPart, PersonalBackup>
): String {
    require((BackupPart.personal + BackupPart.legacy + BackupPart.Dictionaries + BackupPart.TextModel).containsAll(selected))
    val inventory = StringBuilder()
    for (part in selected.sortedBy { it.name }) {
        inventory.appendLine(part.name)
        val payload = payloads[part]
        if (payload != null) inventory.appendLine(payload.fingerprint())
        val root = part.directory(snapshot)
        if (!root.exists()) continue
        val paths = root.walkTopDown().onFail { _, cause -> throw cause }.filter { it.isFile }
            .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
        for (file in paths) {
            val path = file.relativeTo(root).invariantSeparatorsPath
            inventory.append(path.length).append(':').append(path).append(':')
            if (part == BackupPart.TextModel && (file.name.endsWith(".onnx") ||
                file.name.endsWith(".fp16") || file.name.endsWith(".int8"))) {
                inventory.appendLine(file.length())
            } else inventory.appendLine(file.digest())
        }
    }
    return inventory.toString().encodeToByteArray().sha256()
}

/** Only files previously written and verified by this installation may be rotated.
 * Newest first, even if the device wall clock moved backwards. */
internal class ScheduledHistory(source: String, report: TransferReport, private val existing: Set<String>) {
    private val prefix = "FuyaoKeyboard-$source-"
    private val owned = report.backups.filter { (name, digest) ->
        name.matches(Regex("FuyaoKeyboard-[0-9a-f]{32}-[0-9]{1,19}[.]fkb")) &&
            name.startsWith(prefix) && digest.matches(Regex("[0-9a-f]{64}"))
    }
    val latest = owned.entries.firstOrNull()?.takeIf { it.key in existing }
    val available = owned.filterKeys { it in existing }

    fun filename(now: Long): String {
        var time = now
        while ("$prefix$time.fkb" in existing) time++
        return "$prefix$time.fkb"
    }

    suspend fun retain(
        verified: Pair<String,String>?, retention: Int, delete: suspend (String,String) -> Boolean
    ): Map<String,String> {
        require(retention in 1..30)
        val keep = if (verified == null) available.toMutableMap() else linkedMapOf(verified).apply { putAll(available) }
        for ((name, hash) in keep.entries.drop(retention)) {
            try {
                // Missing or replaced files also cease to belong to our retention set.
                delete(name, hash)
                keep.remove(name)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Keep the previous receipt for a later cleanup attempt. The new file is verified.
            }
        }
        return keep
    }
}

internal suspend fun scheduledBackup(
    work: File, config: TransferConfig, folder: SyncFolder, previous: TransferReport
): TransferReport {
    config.validate(TransferMode.Backup)
    val history = ScheduledHistory(config.source, previous, folder.names())
    val destination = work.resolve("backup.fkb")
    var fingerprint = ""
    val manifest = BackupProtection(false, false, true, config.passphrase.toCharArray()).use { protection ->
        KeyboardBackup(work, protection) {}.exportSnapshot(destination, config.migrated().parts,
            idleOnly = true, includeHistory = true) { current ->
            fingerprint = current
            val latest = history.latest
            current == previous.fingerprint && latest != null && folder.matches(latest.key, latest.value)
        }
    }
    if (manifest != null && manifest.sizes.isEmpty()) {
        // An empty selection cannot produce a restorable archive and never prunes an older one.
        return previous.copy(lastSuccess = System.currentTimeMillis(), fingerprint = "", changed = false,
            backups = history.available)
    }
    val verified = if (manifest == null) null else {
        val name = history.filename(System.currentTimeMillis())
        val digest = destination.digest()
        folder.write(name, destination)
        name to digest
    }
    val backups = history.retain(verified, config.retention, folder::delete)
    return previous.copy(lastSuccess = System.currentTimeMillis(), fingerprint = fingerprint,
        changed = verified != null, backups = backups)
}
