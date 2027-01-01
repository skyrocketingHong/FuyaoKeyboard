// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.lm.newSource
import kotlinx.serialization.Serializable

internal enum class TransferMode { Backup, Sync }

@Serializable
internal data class TransferConfig(
    val source: String = newSource(),
    val enabled: Boolean = true,
    val label: String = "",
    val tree: String = "",
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val passphrase: String = "",
    val intervalDays: Int = 7,
    val retention: Int = 7,
    val wifiOnly: Boolean = true,
    val parts: Set<BackupPart> = setOf(BackupPart.Learning, BackupPart.Vocabulary),
    val blocked: Set<String> = emptySet()
) {
    override fun toString() = "TransferConfig(enabled=$enabled)"
    // The original default may be omitted from older JSON. Never widen a saved plan to new languages.
    fun migrated(): TransferConfig = if (BackupPart.Learning in parts && BackupPart.Vocabulary in parts)
        copy(parts = parts - BackupPart.legacy + BackupPart.PersonalMandarin) else this

    val languages get() = migrated().parts.mapNotNull(BackupPart.languages::get).toSet()

    fun validate(mode: TransferMode) {
        require(source.matches(Regex("[0-9a-f]{32}")))
        require(label.length <= 48 && label.none(Char::isISOControl))
        require(passphrase.length in 12..256 && passphrase.isNotBlank())
        require((tree.isEmpty() xor url.isEmpty()) && tree.length <= 4096 && password.length <= 1024)
        if (url.isNotEmpty()) {
            require(mode == TransferMode.Sync && password.isNotEmpty())
            SyncDav.validate(url, username)
        } else require(tree.startsWith("content://") && password.isEmpty() && username.isEmpty())
        require(retention in 1..30 && intervalDays in setOf(1, 7, 30))
        val shared = BackupPart.personal + BackupPart.Dictionaries
        val scope = migrated().parts
        require(scope.isNotEmpty())
        if (mode == TransferMode.Sync) {
            require(label.isNotBlank() && shared.containsAll(scope))
            require(BackupPart.PersonalModels !in scope || BackupPart.PersonalMandarin in scope)
        } else require((shared + BackupPart.TextModel).containsAll(scope))
        require(blocked.size <= 64 && blocked.all { it.matches(Regex("[0-9a-f]{32}")) && it != source })
    }
}

@Serializable
internal data class TransferReport(
    val lastSuccess: Long = 0,
    val changed: Boolean = false,
    val fingerprint: String = "",
    val backups: Map<String, String> = emptyMap(),
    val peers: Map<String, String> = emptyMap(),
    val revisions: Map<String, Long> = emptyMap(),
    val receipts: Map<String, String> = emptyMap(),
    val dictionaries: Map<String, String> = emptyMap()
) {
    /** Revisit unchanged remote heads after a language is enabled, without replaying Rime. */
    fun reconfigured(previous: Set<BackupPart>, selected: Set<BackupPart>): TransferReport = copy(
        fingerprint = "", lastSuccess = 0L,
        receipts = if (previous intersect BackupPart.personal == selected intersect BackupPart.personal) receipts else emptyMap(),
        dictionaries = if (BackupPart.Dictionaries in previous && BackupPart.Dictionaries in selected)
            dictionaries else emptyMap()
    )
}

internal data class LearningTransferState(
    val config: TransferConfig? = null,
    val report: TransferReport = TransferReport(),
    val message: Int = 0,
    val busy: Boolean = false
)
