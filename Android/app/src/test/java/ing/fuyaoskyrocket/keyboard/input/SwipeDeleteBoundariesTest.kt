// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class SwipeDeleteBoundariesTest {
    private fun checkUnits(vararg units: String, byWord: Boolean = true) {
        val offsets = units.runningFold(0) { end, unit -> end + unit.length }
        assertArrayEquals(offsets.reversed().toIntArray(),
            swipeDeleteBoundaries(units.joinToString(""), byWord, truncated = false))
    }

    @Test fun eachWordTakesItsLeadingSpace() {
        checkUnits("See", " you", " Friday", " after", " work")
        checkUnits("Hello", ",", "  world", "!", "   ")
        checkUnits("第一", "，", "第二", "。", "\r\n", "  Next", " 3.14")
    }

    @Test fun neverSplitAGrapheme() {
        for (byWord in listOf(false, true)) {
            checkUnits("👨‍👩‍👧‍👦", "🇨🇳", "2️⃣", "👍🏽", "e\u0301", byWord = byWord)
        }
        checkUnits("你", "好", " ", "a", "b", "\r\n", byWord = false)
    }

    @Test fun aClippedPrefixCannotDeleteAPartialUnit() {
        assertArrayEquals(intArrayOf(9, 4), swipeDeleteBoundaries("iday work", byWord = true, truncated = true))
        for (byWord in listOf(false, true)) {
            for (partial in listOf("\uDC69\u200D👧", "\uDC69🏽\u200D👧", "\u0301", "🇨🇳🇺")) {
                assertArrayEquals(intArrayOf(partial.length + 1, partial.length),
                    swipeDeleteBoundaries(partial + "!", byWord, truncated = true))
            }
        }
    }

    @Test fun noStopBeyondAnEmptyOrBrokenCaret() {
        checkUnits()
        assertArrayEquals(intArrayOf(2), swipeDeleteBoundaries("a\uD83D", byWord = true, truncated = false))
    }
}
