// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.candidates

import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardSizeDraft

enum class CandidateIndexStyle(override val stringRes: Int) : ManagedPreferenceEnum {
    Plain(R.string.index_plain), Dot(R.string.index_dot), Bracket(R.string.index_bracket);

    fun format(index: Int): String {
        if (index < 0) return ""
        val number = candidateNumber(index)
        return when (this) {
            Plain -> number
            Dot -> "$number."
            Bracket -> "($number)"
        }
    }
}

internal data class CandidateStyle(
    val font: Int, val side: Int, val radius: Int, val rowHeight: Int,
    val indexSize: Int, val format: CandidateIndexStyle, val gap: Int, val offset: Int, val opacity: Float,
    val portraitColumns: Int, val landscapeColumns: Int
) {
    fun columns(landscape: Boolean, width: Int, minimum: Int): Int =
        (if (landscape) landscapeColumns else portraitColumns).coerceIn(1, maxOf(1, width / minimum.coerceAtLeast(1)))
}

internal fun AppPrefs.Keyboard.candidateStyle(draft: KeyboardSizeDraft? = null): CandidateStyle {
    fun read(field: ManagedPreference.PInt) = draft?.takeIf { it.field === field }?.value ?: field.getValue()
    return CandidateStyle(
        read(softCandidateFontSize).coerceIn(12, 28), read(candidateSidePadding).coerceIn(2, 20),
        read(candidateCorner).coerceIn(0, 20), read(candidateRowHeight).coerceIn(36, 64),
        if (showCandidateIndex.getValue()) read(candidateIndexFontSize).coerceIn(8, 18) else 0,
        candidateIndexStyle.getValue(), read(candidateIndexGap).coerceIn(0, 12),
        read(candidateIndexOffset).coerceIn(-9, 9), read(candidateIndexOpacity).coerceIn(35, 100) / 100f,
        read(expandedCandidateGridSpanCount).coerceIn(4, 12), read(expandedCandidateGridSpanCountLandscape).coerceIn(4, 12)
    )
}

internal const val CANDIDATE_GUTTER_DP = 2

internal fun candidateWidth(text: Float, number: Float, padding: Int, gutter: Int): Float =
    text + number + 2 * (padding + gutter)
