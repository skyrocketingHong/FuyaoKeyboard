// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.data.BackupPart.*
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class BackupTransferTest {
    @Test fun readbackRejectsShortLongAndCorruptFilesAndCanRetryTheSamePayload() {
        val bytes = ByteArray(200000) { it.toByte() }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        val progress = mutableListOf<Long>()
        fun verify(data: ByteArray) = BackupTransfer.verify(data.inputStream(), bytes.size.toLong(), hash) {
            progress.add(it)
        }
        for (bad in listOf(bytes.copyOf(bytes.size - 1), bytes + 1, bytes.copyOf().apply { this[0] = 1 })) {
            assertThrows(IllegalStateException::class.java) { verify(bad) }
        }
        progress.clear()
        verify(bytes)
        assertTrue(progress.size > 1)
        assertEquals(bytes.size.toLong(), progress.last())
    }

    @Test fun firstLaunchRequiresValidLegacySchemaSource() {
        fun check(path: String, damaged: Boolean = false) = UserDataManager.Preview(
            UserDataManager.Metadata("test", 1, "1", 0),
            listOf(UserDataManager.Item(UserDataPart.External, path, 100)),
            if (damaged) setOf(UserDataPart.External) else emptySet()
        ).hasSchema()
        assertTrue(check("data/rime/abc.schema.yaml"))
        assertFalse(check("data/rime/abc.schema.yaml", true))
        assertFalse(check("data/rime/build/abc.schema.yaml"))
        assertFalse(check("theme/abc.schema.yaml"))
    }

    @Test fun receiptKeepsSkippedAndIncompatibleCategoriesSeparate() {
        val data = BackupManifest("test", 1, "test", 0, setOf(Settings, PersonalModels, Npu, Clipboard),
            emptyMap(), emptyMap(), false)
        val report = RestoreReport.portable(data, setOf(Settings, PersonalModels), setOf(Npu), false, false)
        assertEquals(setOf(Settings), report.restored)
        assertEquals(setOf(Clipboard), report.skipped)
        assertEquals(setOf(Npu, PersonalModels), report.attention)
        assertEquals(report, Json.decodeFromString<RestoreReport>(Json.encodeToString(report)))
    }
}
