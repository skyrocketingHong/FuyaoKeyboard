// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.core

import android.icu.text.SimpleDateFormat
import android.icu.util.ULocale
import androidx.annotation.Keep
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.UUID

/** Independent of the active Rime session, scheme, and prediction mode. */
@Keep
object SmartConversion {
    private object Rules {
        init { System.loadLibrary("fuyao-conversion") }
        @JvmStatic external fun convertChinese(directory: String, text: String, traditional: Boolean): String?
        @JvmStatic external fun convert(text: String, manual: Boolean, pinyin: Boolean): String?
    }

    fun convertChinese(directory: String, text: String, traditional: Boolean): String? =
        Rules.convertChinese(directory, text, traditional)

    fun results(text: String, manual: Boolean = false, pinyin: Boolean = false): List<String> {
        if (text.isEmpty() || text.length > 192 || text.any(Char::isISOControl)) return emptyList()
        val output = Rules.convert(text, manual, pinyin) ?: return emptyList()
        return output.split('\n').mapNotNull { item ->
            when {
                item == "\tuuid" -> UUID.randomUUID().toString()
                item.startsWith('\t') -> runCatching {
                    val day = LocalDate.parse(item.drop(1)).atTime(12, 0).atZone(ZoneId.systemDefault())
                    val calendar = SimpleDateFormat("U年MMMMd日", ULocale("zh_CN@calendar=chinese"))
                    calendar.format(Date.from(day.toInstant()))
                }.getOrNull()
                else -> item.ifEmpty { null }
            }
        }
    }
}
