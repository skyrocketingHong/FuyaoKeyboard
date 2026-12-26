/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import java.time.DateTimeException
import java.time.LocalDate

/**
 * Version of a Rime config release, written `YYYYMMDD` or `YYYYMMDD-vN` for the Nth revision of a day.
 * Ordered by day, then revision: `20261210` < `20261210-v2` < `20261211`.
 */
data class RimeReleaseVersion(val day: Int, val revision: Int = 1) : Comparable<RimeReleaseVersion> {

    init {
        require(isValidDay(day)) { "$day is not a calendar date" }
        require(revision in 1..MAX_REVISION) { "Invalid revision: $revision" }
    }

    override fun compareTo(other: RimeReleaseVersion): Int =
        compareValuesBy(this, other, { it.day }, { it.revision })

    /** `YYYYMMDD`, with `-vN` appended when the revision is not 1. */
    override fun toString(): String =
        if (revision == 1) day.toString() else "$day-v$revision"

    companion object {
        private const val MAX_REVISION = 9999
        private val PATTERN = Regex("([0-9]{8})(?:-v([1-9][0-9]{0,3}))?")

        /** The version written in [raw] as `YYYYMMDD` or `YYYYMMDD-vN`, or null when malformed or not a real date. */
        fun parse(raw: String): RimeReleaseVersion? {
            val match = PATTERN.matchEntire(raw) ?: return null
            val day = match.groupValues[1].toInt()
            val revision = match.groupValues[2].toIntOrNull() ?: 1
            if (!isValidDay(day)) return null
            return RimeReleaseVersion(day, revision)
        }

        fun of(date: LocalDate): RimeReleaseVersion =
            RimeReleaseVersion(date.year * 10_000 + date.monthValue * 100 + date.dayOfMonth)

        /** Today's date in the device time zone. */
        fun today(): RimeReleaseVersion = of(LocalDate.now())

        private fun isValidDay(day: Int): Boolean {
            // eight digits, with a year from 0001 on
            if (day !in 10_101..99_991_231) return false
            return try {
                LocalDate.of(day / 10_000, day / 100 % 100, day % 100)
                true
            } catch (e: DateTimeException) {
                false
            }
        }
    }
}
