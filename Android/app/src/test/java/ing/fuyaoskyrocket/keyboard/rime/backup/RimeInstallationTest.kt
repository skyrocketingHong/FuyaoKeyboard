/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class RimeInstallationTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun renameOnlyReplacesOneTopLevelIdentifier() {
        val original = "install_time: original\r\ninstallation_id: tablet\r\nsync_dir: /local/sync\r\n"
        assertEquals(
            "install_time: original\r\ninstallation_id: \"我的手机 (1)\"\r\nsync_dir: /local/sync\r\n",
            renameInstallation(original, "我的手机 (1)")
        )
        assertThrows(IllegalStateException::class.java) { renameInstallation(original + original, "phone") }
        assertThrows(IllegalArgumentException::class.java) { renameInstallation(original, "../outside") }
    }

    @Test
    fun firstRunRelativePathAndNativeAbsolutePathResolveToSameFolder() {
        val root = temporary.newFolder("rime")
        val expected = root.resolve("sync/我的手机")
        assertEquals(expected, localSyncDirectory(root, "sync/我的手机"))
        assertEquals(expected, localSyncDirectory(root, expected.path))
        assertThrows(IllegalArgumentException::class.java) { localSyncDirectory(root, "other/phone") }
        assertThrows(IllegalArgumentException::class.java) { localSyncDirectory(root, "../phone") }
        Files.createSymbolicLink(root.resolve("sync").toPath(), temporary.newFolder("outside").toPath())
        assertThrows(IllegalArgumentException::class.java) { localSyncDirectory(root, expected.path) }
    }
}
