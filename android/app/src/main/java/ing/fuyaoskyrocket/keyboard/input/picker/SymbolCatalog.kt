// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.picker

import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.picker.PickerData.Category

// Unicode 18.0, including assignments newer than the device's ICU. Keep the curated
// entries first and expand only assigned ranges, without splitting surrogate pairs.
internal fun Array<String>.withCodePoints(vararg ranges: IntRange): Array<String> {
    val entries = toCollection(linkedSetOf())
    for (range in ranges) for (point in range) entries.add(Character.toString(point))
    return entries.toTypedArray()
}

private fun group(
    @StringRes title: Int, first: String, vararg ranges: IntRange,
    sequences: List<String> = emptyList()
): Pair<Category, Array<String>> {
    val entries = buildList {
        first.codePoints().forEachOrdered { add(Character.toString(it)) }
        addAll(sequences)
    }
    return Category(title) to entries.toTypedArray().withCodePoints(*ranges)
}

private fun kanaPairs(bases: String, suffixes: String) =
    bases.flatMap { base -> suffixes.map { suffix -> "$base$suffix" } }

internal fun additionalSymbols() = listOf(
    group(R.string.picker_hiragana,
        "あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもやゆよらりるれろわをん" +
            "がぎぐげござじずぜぞだぢづでどばびぶべぼぱぴぷぺぽゔぁぃぅぇぉゃゅょっゎゕゖゐゑーゝゞゟ゛゜",
        0x3041..0x3096, 0x3099..0x309F,
        sequences = kanaPairs("きぎしじちぢにひびぴみり", "ゃゅょ") + kanaPairs("かきくけこ", "\u309A")),
    group(R.string.picker_katakana,
        "アイウエオカキクケコサシスセソタチツテトナニヌネノハヒフヘホマミムメモヤユヨラリルレロワヲン" +
            "ガギグゲゴザジズゼゾダヂヅデドバビブベボパピプペポヴァィゥェォャュョッヮヵヶヰヱヷヸヹヺーヽヾヿ・゠",
        0x30A0..0x30FF, 0x3099..0x309C,
        sequences = kanaPairs("キギシジチヂニヒビピミリ", "ャュョ") +
            kanaPairs("カキクケコセツトㇷ", "\u309A") +
            "イェ ウィ ウェ ウォ クァ グァ シェ ジェ チェ ティ ディ トゥ ドゥ ツァ ツィ ツェ ツォ ファ フィ フェ フォ ヴァ ヴィ ヴェ ヴォ".split(' ')),
    group(R.string.picker_halfwidth_kana,
        "ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉﾊﾋﾌﾍﾎﾏﾐﾑﾒﾓﾔﾕﾖﾗﾘﾙﾚﾛﾜｦﾝ",
        0xFF61..0xFF9F,
        sequences = kanaPairs("ｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾊﾋﾌﾍﾎｳﾜｦ", "ﾞ") + kanaPairs("ﾊﾋﾌﾍﾎ", "ﾟ")),
    group(R.string.picker_kana_extended, "〱〲〳〴〵〼〽\u0305\u0323", 0x31F0..0x31FF,
        0x1B000..0x1B001, 0x1B11F..0x1B128, 0x1B132..0x1B132, 0x1B150..0x1B152,
        0x1B155..0x1B155, 0x1B164..0x1B168, 0x1AFF0..0x1AFF3, 0x1AFF5..0x1AFFB, 0x1AFFD..0x1AFFE),
    group(R.string.picker_kana_enclosed, "", 0x32D0..0x32FE, 0x3300..0x3357, 0x1F200..0x1F202, 0x1F213..0x1F213),
    group(R.string.picker_hentaigana, "", 0x1B002..0x1B11E),
    group(R.string.picker_pinyin,
        "āáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜüêếềńňǹḿŋẑĉŝɡɑ" +
            "ĀÁǍÀĒÉĚÈĪÍǏÌŌÓǑÒŪÚǓÙǕǗǙǛÜÊẾỀŃŇǸḾŊẐĈŜˉˊˇˋ˙",
        sequences = listOf("ê̄", "ê̌", "Ê̄", "Ê̌", "m̄", "m̌", "m̀", "M̄", "M̌", "M̀", "n̄", "N̄")),
    group(R.string.picker_bopomofo, "ˉˊˇˋ˙", 0x3105..0x312F, 0x31A0..0x31BF),
    group(R.string.picker_phonetic, "ˈˌːˑəɚɜɑɔæʃʒθðŋʊɪ", 0x0250..0x02FF, 0x1D00..0x1DBF),
    group(R.string.picker_greek, "ΑΒΓΔΕΖΗΘΙΚΛΜΝΞΟΠΡΣΤΥΦΧΨΩαβγδεζηθικλμνξοπρσςτυφχψω",
        0x0370..0x0377, 0x037A..0x037F, 0x0384..0x038A, 0x038C..0x038C, 0x038E..0x03A1, 0x03A3..0x03FF),
    group(R.string.picker_latin, "ÀÁÂÃÄÅÆÇÈÉÊËÌÍÎÏÐÑÒÓÔÕÖØÙÚÛÜÝÞßàáâãäåæçèéêëìíîïðñòóôõöøùúûüýþÿ",
        0x0100..0x024F, 0x1E00..0x1EFF),
    group(R.string.picker_cyrillic, "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯабвгдеёжзийклмнопрстуфхцчшщъыьэюя", 0x0400..0x04FF),
    group(R.string.picker_hangul, "ㄱㄴㄷㄹㅁㅂㅅㅇㅈㅊㅋㅌㅍㅎㅏㅑㅓㅕㅗㅛㅜㅠㅡㅣ", 0x3131..0x3163, 0x3165..0x318E),
    group(R.string.picker_currency, "¥￥$＄€£₩￦₹₽₿¢¤₫₺฿₱₴₦₭₸₼₾﷼元圓円", 0x20A0..0x20C4),
    group(R.string.picker_units, "℃℉°′″‰‱µΩÅℓ㎜㎝㎞㎡㎥㎏㏄㎖㎐㎑㎒㎓㎾㏑㏒",
        0x3380..0x33DF, 0x33FF..0x33FF),
    group(R.string.picker_scripts, "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ⁿⁱ₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎", 0x2074..0x208E, 0x2090..0x209C),
    group(R.string.picker_fractions, "½⅓⅔¼¾⅕⅖⅗⅘⅙⅚⅐⅛⅜⅝⅞⅑⅒⅟↉⁄"),
    group(R.string.picker_advanced_math, "∮∯∰∱∲∳∴∵", 0x2999..0x29FF, 0x2A00..0x2AFF),
    group(R.string.picker_technical, "⌘⌥⇧⌃⇪⎋⇥↩⌫⌦⏎␣⏏⏯⏸⏹⏺⏭⏮", 0x2300..0x2429, 0x2440..0x244A),
    group(R.string.picker_enclosed, "⓪ⓐⒶ", 0x249C..0x24E9, 0x3220..0x3247, 0x3280..0x32B0,
        0x1F100..0x1F1AE, 0x1F210..0x1F23B, 0x1F240..0x1F248, 0x1F250..0x1F251, 0x1F260..0x1F265),
    group(R.string.picker_lines, "─│┌┐└┘├┤┬┴┼╭╮╰╯╱╲╳", 0x2500..0x259F),
    group(R.string.picker_marks, "©®™℗℠℡№℅℮℞§¶†‡※‽⁂☑☒☞⚠", 0x2100..0x214F, 0x2600..0x26FF),
    group(R.string.picker_more_punctuation, "‥…⋯﹏﹋﹌", 0x2010..0x2027, 0x2030..0x205E, 0x3001..0x303E,
        0x2E00..0x2E5D, 0x2E60..0x2E63, 0xFE10..0xFE19, 0xFE30..0xFE52, 0xFE54..0xFE66, 0xFE68..0xFE6B),
    group(R.string.picker_music, "♩♪♫♬♭♮♯𝄞𝄢𝄡𝄆𝄇", 0x1D100..0x1D172, 0x1D17B..0x1D1FF),
    group(R.string.picker_games, "♠♥♦♣♤♡♢♧♔♕♖♗♘♙♚♛♜♝♞♟⚀⚁⚂⚃⚄⚅",
        0x1F000..0x1F02B, 0x1F030..0x1F093, 0x1F0A0..0x1F0AE, 0x1F0B1..0x1F0BF, 0x1F0C1..0x1F0CF, 0x1F0D1..0x1F0F5),
    group(R.string.picker_calendar, "甲乙丙丁戊己庚辛壬癸子丑寅卯辰巳午未申酉戌亥㋿㍻㍼㍽㍾", 0x32C0..0x32CB, 0x3360..0x3378, 0x33E0..0x33FE),
    group(R.string.picker_strokes, "一丨丿丶乛亅乚", 0x31C0..0x31E5, 0x2FF0..0x2FFF, 0x31EF..0x31EF),
    group(R.string.picker_radicals, "", 0x2F00..0x2FD5, 0x2E80..0x2E99, 0x2E9B..0x2EF3),
    group(R.string.picker_trigrams, "☰☱☲☳☴☵☶☷☯", 0x4DC0..0x4DFF, 0x1D300..0x1D356),
    group(R.string.picker_braille, "", 0x2801..0x28FF)
)

/** Compact tab labels use an item from the same group. The expanded grid keeps its title. */
internal fun symbolMark(title: Int, first: String): String = when (title) {
    R.string.picker_common_punctuation -> "？"
    R.string.picker_numbers_and_symbols -> "#"
    R.string.picker_brackets -> "【"
    R.string.picker_arrows -> "→"
    R.string.picker_math -> "∑"
    R.string.picker_fullwidth -> "Ａ"
    R.string.picker_kana_extended -> "ㇰ"
    R.string.picker_bopomofo -> "ㄅ"
    R.string.picker_greek -> "Ω"
    R.string.picker_latin -> "Æ"
    R.string.picker_cyrillic -> "Я"
    R.string.picker_hangul -> "ㅎ"
    R.string.picker_units -> "℃"
    R.string.picker_scripts -> "²"
    R.string.picker_lines -> "╬"
    R.string.picker_marks -> "※"
    R.string.picker_music -> "♫"
    R.string.picker_games -> "♠"
    R.string.picker_braille -> "⣿"
    else -> first
}

/** Display aids must never be saved to recents or sent to the editor. */
internal inline fun symbolLabel(value: String, hasGlyph: (String) -> Boolean): String {
    if (value.codePointCount(0, value.length) != 1) return value
    val point = value.codePointAt(0)
    if (!hasGlyph(value)) return "U+" + point.toString(16).uppercase().padStart(4, '0')
    return when (Character.getType(point)) {
        Character.NON_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt() -> "◌$value"
        else -> value
    }
}
