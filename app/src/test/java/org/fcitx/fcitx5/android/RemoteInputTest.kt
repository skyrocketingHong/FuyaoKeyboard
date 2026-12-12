/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package org.fcitx.fcitx5.android

import android.text.InputType
import org.fcitx.fcitx5.android.input.RemoteInputMode
import org.fcitx.fcitx5.android.core.CapabilityFlag
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.input.forRemoteInput
import org.fcitx.fcitx5.android.input.needsRemoteKeyEvents
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteInputTest {
    @Test fun targetsOnlyTheVerifiedUuPackageUnlessOverridden() {
        assertTrue(RemoteInputMode.Automatic.appliesTo("com.netease.uuremote"))
        assertFalse(RemoteInputMode.Automatic.appliesTo("com.netease.uuremote.preview"))
        assertFalse(RemoteInputMode.Automatic.appliesTo(null))
        assertTrue(RemoteInputMode.Always.appliesTo("com.example"))
        assertFalse(RemoteInputMode.Disabled.appliesTo("com.netease.uuremote"))
    }

    @Test
    fun keepsSensitiveFlagsAndMovesPreeditIntoTheKeyboard() {
        val flags = CapabilityFlags(
            CapabilityFlag.Preedit,
            CapabilityFlag.CommitStringWithCursor,
            CapabilityFlag.Password,
            CapabilityFlag.Sensitive,
            CapabilityFlag.ClientUnfocusCommit,
        ).forRemoteInput()
        assertFalse(flags.has(CapabilityFlag.Preedit))
        assertFalse(flags.has(CapabilityFlag.CommitStringWithCursor))
        assertTrue(flags.has(CapabilityFlag.Password))
        assertTrue(flags.has(CapabilityFlag.Sensitive))
        assertTrue(flags.has(CapabilityFlag.ClientUnfocusCommit))
    }

    @Test
    fun onlyTranslatesSinglePrintableAsciiForRawEditors() {
        for (text in listOf("a", "4", "?", " ")) assertTrue(needsRemoteKeyEvents(InputType.TYPE_NULL, text))
        for (text in listOf("", "你好", "🙂", "a中", "xy", "\n")) {
            assertFalse(needsRemoteKeyEvents(InputType.TYPE_NULL, text))
        }
        assertFalse(needsRemoteKeyEvents(InputType.TYPE_CLASS_TEXT, "a"))
        assertFalse(needsRemoteKeyEvents(InputType.TYPE_CLASS_NUMBER, "1"))
    }
}
