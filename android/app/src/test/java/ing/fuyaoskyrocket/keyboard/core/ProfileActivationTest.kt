// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.core

import ing.fuyaoskyrocket.keyboard.rime.RimeFrame
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileActivationTest {
    private fun receipt(id: String = "pinyin", ascii: Boolean = false, input: String = "", output: String = "") =
        RimeFrame(output, input, input.length, id, "Test", ascii, 0, false, false, emptyArray(), true, false)

    @Test fun explicitRimeActivationRequiresTheRequestedSchemaInNonAsciiMode() {
        assertTrue(receipt().confirmsActivation("pinyin"))
        assertFalse(receipt("other").confirmsActivation("pinyin"))
        assertFalse(receipt("").confirmsActivation(""))
        assertFalse(receipt(ascii = true).confirmsActivation("pinyin"))
    }

    @Test fun aMissingFrameOrPendingTextCannotConfirmTheSwitch() {
        val missing: RimeFrame? = null
        assertFalse(missing.confirmsActivation("pinyin"))
        assertFalse(receipt(input = "ni").confirmsActivation("pinyin"))
        assertFalse(receipt(output = "你").confirmsActivation("pinyin"))
    }
}
