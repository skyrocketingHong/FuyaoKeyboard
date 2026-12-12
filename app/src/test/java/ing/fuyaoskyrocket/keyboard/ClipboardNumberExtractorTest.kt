// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.data.clipboard.extractClipboardNumbers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardNumberExtractorTest {
    @Test fun extractsNumbersBetweenWordsAndPunctuation() {
        assertEquals(listOf("5", "15"), extractClipboardNumbers("已完成本轮修改，共5项，耗时15分钟", false))
        assertEquals(listOf("3", "07"), extractClipboardNumbers("v3.07beta", false))
    }

    @Test fun keepsVerificationCodesAsText() {
        assertEquals(listOf("482910", "5"), extractClipboardNumbers("验证码 482910，5分钟有效", false))
        assertEquals(listOf("0042", "１２"), extractClipboardNumbers("Code:0042 / １２", false))
    }

    @Test fun deduplicatesBeforeLimitingInFirstSeenOrder() {
        assertEquals(listOf("5", "7", "3", "1", "02", "2"),
            extractClipboardNumbers("5,7 7 3 5 1 02 2 9", false))
        assertEquals(listOf("123"), extractClipboardNumbers("123,123", false))
    }

    @Test fun skipsEmptyAndStandaloneNumbers() {
        for (text in listOf("", "   ", "无数字", "123456", " \n00123\t")) {
            assertTrue(extractClipboardNumbers(text, false).isEmpty())
        }
    }

    @Test fun skipsMaskedContent() {
        assertTrue(extractClipboardNumbers("OTP 482910 (5 min)", masked = true).isEmpty())
    }
}
