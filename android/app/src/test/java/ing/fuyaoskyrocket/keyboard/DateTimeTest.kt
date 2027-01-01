// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.utils

import java.text.DateFormat
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class DateTimeTest {
    @Test fun dateTimeUsesTheCurrentAppLanguageEvenWhenTheProcessLocaleDiffers() {
        val time = LocalDateTime.of(2026, 12, 31, 15, 42, 16).atZone(ZoneId.systemDefault())
            .toInstant().toEpochMilli()
        for (tag in listOf("en-US","zh-Hans-CN","zh-Hant-TW","ja-JP","ko-KR","de-DE","es-ES","ru-RU","en-US")) {
            val language = Locale.forLanguageTag(tag)
            val expected = DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.MEDIUM,language)
                .format(Date(time))
            assertEquals(tag, expected, formatDateTime(time,language))
        }
        val chinese = formatDateTime(time,Locale.SIMPLIFIED_CHINESE)
        assertTrue(chinese.contains("12月"))
        assertNotEquals(formatDateTime(time,Locale.US),chinese)
    }

    @Test fun fileDatesRemainUtcRegardlessOfTheDisplayLanguage() {
        formatDateTime(0L,Locale.SIMPLIFIED_CHINESE)
        assertEquals("1970-01-01T00:00:00Z",iso8601UTCDateTime(0L))
    }
}
