// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import android.util.AtomicFile
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Only category IDs and outcomes survive the restart. Never retain file paths or content. */
@Serializable
internal data class RestoreReport(
    val timestamp: Long,
    val restored: Set<BackupPart> = emptySet(),
    val skipped: Set<BackupPart> = emptySet(),
    val attention: Set<BackupPart> = emptySet(),
    val legacy: Set<UserDataPart> = emptySet(),
    val legacySkipped: Set<UserDataPart> = emptySet()
) {
    companion object {
        fun portable(manifest: BackupManifest, selected: Set<BackupPart>, blocked: Set<BackupPart>,
                     complete: Boolean, prepareSpeech: Boolean): RestoreReport {
            val attention = (blocked - BackupPart.NativeBase - BackupPart.Dynamic).toMutableSet()
            if (!complete) attention.add(BackupPart.PersonalModels)
            if (prepareSpeech) attention.add(BackupPart.Npu)
            return RestoreReport(manifest.timestamp, selected - attention,
                manifest.selected - selected - attention, attention)
        }
    }
}

internal class RestoreReports(root: File) {
    private val file = AtomicFile(root.resolve("restore-result.json"))
    fun save(report: RestoreReport) {
        val output = file.startWrite()
        try {
            output.write(Json.encodeToString(report).encodeToByteArray())
            file.finishWrite(output)
        } catch (failure: Throwable) {
            file.failWrite(output)
            throw failure
        }
    }
    fun read(): RestoreReport? {
        if (!file.baseFile.exists()) return null
        return runCatching { Json.decodeFromString<RestoreReport>(file.readFully().decodeToString()) }
            .onFailure { clear() }.getOrNull()
    }
    fun clear() = file.delete()
}
