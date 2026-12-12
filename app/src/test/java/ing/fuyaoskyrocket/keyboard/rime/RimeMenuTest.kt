// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RimeMenuTest {
    private fun leaf(path: String, value: String) =
        RimeConfigLeaf.fromRow(arrayOf("/switches/$path", "string", value))

    @Test fun binarySwitchesUseCurrentStateAndKeepAsciiMode() {
        val leaves = listOf(
            leaf("@0/name", "ascii_mode"), leaf("@0/states/@0", "中文"), leaf("@0/states/@1", "西文"),
            leaf("@0/abbrev/@0", "中"), leaf("@0/abbrev/@1", "Ａ"),
            leaf("@1/name", "emoji"), leaf("@1/states/@0", "💀"), leaf("@1/states/@1", "😄"),
            leaf("@2/name", "ascii_punct"), leaf("@2/states/@0", "¥"), leaf("@2/states/@1", "$")
        )
        val switches = readMenuSwitches(leaves) { it == "emoji" }
        assertEquals(listOf("ascii_mode", "emoji", "ascii_punct"), switches.map { it.name })
        assertEquals(listOf("中", "😄", "¥"), switches.map { it.icon })
        assertEquals("中文", switches.first().label)
        assertEquals(listOf("Ａ", "💀", "$"), readMenuSwitches(leaves) { it != "emoji" }.map { it.icon })
    }

    @Test fun multiOptionLabelsAndAbbreviationsFollowTheCheckedItem() {
        val leaves = listOf(
            leaf("@0/options/@0", "zh_hant"), leaf("@0/options/@1", "zh_hans"),
            leaf("@0/states/@0", "傳統漢字"), leaf("@0/states/@1", "简化字"),
            leaf("@0/abbrev/@0", "漢"), leaf("@0/abbrev/@1", "简")
        )
        val switch = readMenuSwitches(leaves) { it == "zh_hans" }.single()
        assertEquals("简化字", switch.label)
        assertEquals("简", switch.icon)
        assertEquals("zh_hans", switch.options[switch.index])
        assertEquals("简化字", readMenuSwitches(leaves.dropLast(1)) { it == "zh_hans" }.single().icon)
    }

    @Test fun malformedStatesNeverShiftOptionPositions() {
        val leaves = listOf(
            leaf("@0/name", "ascii_mode"), leaf("@0/states/@1", "A"),
            leaf("@1/options/@0", "one"), leaf("@1/options/@2", "three"),
            leaf("@1/states/@0", "1"), leaf("@1/states/@1", "2"), leaf("@1/states/@2", "3")
        )
        assertTrue(readMenuSwitches(leaves) { error("Must not query incomplete switches") }.isEmpty())
    }
}
