/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Resolve the display locale at the UI boundary. Android's per-app language can differ from the process default. */
internal fun formatDateTime(timeMillis: Long, locale: Locale): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM, locale).format(Date(timeMillis))

@Composable
internal fun dateTimeText(timeMillis: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(timeMillis, locale, TimeZone.getDefault()) { formatDateTime(timeMillis, locale) }
}

private val ISO8601DateFormat by lazy {
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
}

fun iso8601UTCDateTime(timeMillis: Long? = null): String {
    return ISO8601DateFormat.format(timeMillis?.let { Date(it) } ?: Date())
}
