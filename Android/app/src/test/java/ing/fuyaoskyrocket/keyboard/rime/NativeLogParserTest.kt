/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeLogParserTest {

    private fun glog(severity: String, message: String) =
        "$severity" + "20261212 07:08:09.123456  1234  5678 rime/deployer.cc:42] $message"

    @Test
    fun errorsAndWarningsAreCollected() {
        val summary = parseNativeLog(
            listOf(
                glog("E", "failed to build dictionary"),
                glog("W", "schema list not defined"),
                glog("F", "assertion failed")
            ).joinToString("\n")
        )
        assertEquals(listOf("failed to build dictionary", "assertion failed"), summary.errors)
        assertEquals(listOf("schema list not defined"), summary.warnings)
    }

    @Test
    fun infoLinesAreIgnored() {
        val summary = parseNativeLog(
            listOf(
                glog("I", "running deployment tasks:"),
                glog("I", "engine disposed."),
                glog("W", "still reported")
            ).joinToString("\n")
        )
        assertTrue(summary.errors.isEmpty())
        assertEquals(listOf("still reported"), summary.warnings)
    }

    @Test
    fun continuationLinesAreAttachedToTheirEntry() {
        val summary = parseNativeLog(
            glog("E", "error deploying: luna_pinyin") + "\n" +
                "  dictionary not found\n" +
                "  giving up\n" +
                glog("W", "next entry") + "\n"
        )
        assertEquals(
            listOf("error deploying: luna_pinyin\n  dictionary not found\n  giving up"),
            summary.errors
        )
        assertEquals(listOf("next entry"), summary.warnings)
    }

    @Test
    fun continuationLinesOfAnInfoEntryAreDropped() {
        val summary = parseNativeLog(
            glog("I", "running deployment tasks:") + "\n" +
                "  this belongs to the info line\n" +
                glog("W", "warning on its own")
        )
        assertEquals(listOf("warning on its own"), summary.warnings)
        assertTrue(summary.errors.isEmpty())
    }

    @Test
    fun nonGlogLinesWithoutAnEntryAreIgnored() {
        val summary = parseNativeLog("some random output\nlibc: fd 2 is not a tty\n\n")
        assertTrue(summary.errors.isEmpty())
        assertTrue(summary.warnings.isEmpty())
    }

    @Test
    fun emptyLogGivesAnEmptySummary() {
        val summary = parseNativeLog("")
        assertTrue(summary.errors.isEmpty())
        assertTrue(summary.warnings.isEmpty())
    }

    @Test
    fun lastEntryIsClosedWithoutATrailingNewline() {
        val summary = parseNativeLog(glog("W", "unterminated"))
        assertEquals(listOf("unterminated"), summary.warnings)
    }

    @Test
    fun standardGlogPrefixWithOnlyThreadIdIsRecognized() {
        val summary = parseNativeLog("E1212 07:08:09.123456  1234 deployer.cc:42] compile failed")
        assertEquals(listOf("compile failed"), summary.errors)
    }
}
