// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/** A tap is relative to the touch slot, never to the screen. No event stream is serialized. */
internal class KeyTap(val layout: Int, val dx: Int, val dy: Int) {
    init { require(layout in 0..3 && dx in -4..4 && dy in -4..4) }

    companion object {
        fun from(x: Float, y: Float, width: Int, height: Int, landscape: Boolean, expanded: Boolean): KeyTap? {
            if (width <= 0 || height <= 0 || !x.isFinite() || !y.isFinite() ||
                x < 0 || x >= width || y < 0 || y >= height) return null
            val layout = (if (landscape) 2 else 0) + (if (expanded) 1 else 0)
            return KeyTap(layout, (8*x/width - 4).roundToInt(), (8*y/height - 4).roundToInt())
        }
    }
}

internal data class KeyEdit(val index: Int, val pattern: String)

/** One bucket per layout and error type. Only substitutions have a uniquely identifiable contact. */
internal class KeyUpdate(val bucket: Int, val tap: KeyTap?) {
    companion object {
        fun of(edit: KeyEdit, contact: KeyTap): KeyUpdate {
            val from = edit.pattern.substringBefore('>')
            val to = edit.pattern.substringAfter('>')
            val substitute = from.length == 1 && to.length == 1
            val category = when {
                substitute -> (from.first() - 'a') * 26 + (to.first() - 'a')
                from.isEmpty() -> 676 + (to.first() - 'a')
                to.isEmpty() -> 702 + (from.first() - 'a')
                from.length > to.length -> 728 + (from.first() - 'a')
                else -> 754 + (from.first() - 'a') * 26 + (from.last() - 'a')
            }
            return KeyUpdate(contact.layout * 1430 + category, contact.takeIf { substitute })
        }
    }
}

internal class KeyStatistics private constructor(private val bins: Map<Int, Bin>) {
    constructor() : this(emptyMap())

    private data class Bin(
        val count: Int, val sumX: Int, val sumY: Int, val xx: Int = 0, val yy: Int = 0, val xy: Int = 0
    )
    val empty get() = bins.isEmpty()

    fun add(event: KeyUpdate): KeyStatistics {
        val b = bins[event.bucket] ?: Bin(0,0,0)
        val divisor = if (b.count == 128) 2 else 1
        val x = event.tap?.dx ?: 0
        val y = event.tap?.dy ?: 0
        val updated = Bin(b.count / divisor + 1, b.sumX / divisor + x, b.sumY / divisor + y,
            b.xx / divisor + x*x, b.yy / divisor + y*y, b.xy / divisor + x*y)
        return KeyStatistics(bins + (event.bucket to updated))
    }

    /** Never admit an otherwise ineligible edit. Small bounded bias within the existing shortlist. */
    fun bonus(event: KeyUpdate): Double {
        val b = bins[event.bucket] ?: return 0.0
        if (b.count < 3) return 0.0
        val tap = event.tap
        val similarity = if (tap == null) 0.5 else {
            // Regularize the 2D covariance by one quantization cell. A row of identical
            // contacts, or the first observations after decay, must not make it singular.
            val n = b.count.toDouble()
            val x = b.sumX / n
            val y = b.sumY / n
            val a = (b.xx / n - x*x).coerceAtLeast(0.0) + 1.0
            val d = (b.yy / n - y*y).coerceAtLeast(0.0) + 1.0
            val c = b.xy / n - x*y
            val dx = tap.dx - x
            val dy = tap.dy - y
            val determinant = a*d - c*c
            if (determinant <= 0.0) return 0.0
            exp(-0.5 * (d*dx*dx + a*dy*dy - 2*c*dx*dy) / determinant).coerceIn(0.0,1.0)
        }
        // Closely clustered, repeated substitutions deserve more weight than scattered taps.
        val stability = if (tap == null) 0.0 else {
            val n = b.count.toDouble()
            val spread = (b.xx + b.yy) / n - (b.sumX.toDouble()*b.sumX + b.sumY.toDouble()*b.sumY) / (n*n)
            1.0 / (1.0 + spread.coerceAtLeast(0.0))
        }
        return 0.6 * (b.count / (b.count + 5.0 - 2.0 * stability)) * similarity
    }

    fun encode(): ByteArray {
        val buffer = ByteBuffer.allocate(4+bins.size*RECORD).putInt(1)
        for ((bucket, bin) in bins.toSortedMap()) {
            buffer.putShort(bucket.toShort()).putShort(bin.count.toShort())
                .putShort(bin.sumX.toShort()).putShort(bin.sumY.toShort())
                .putShort(bin.xx.toShort()).putShort(bin.yy.toShort()).putShort(bin.xy.toShort())
        }
        return buffer.array()
    }

    companion object {
        private const val RECORD = 14
        const val MAX_BYTES = 4 + 4 * 1430 * RECORD
        fun decode(bytes: ByteArray): KeyStatistics {
            require(bytes.size in 4..MAX_BYTES && bytes.size % RECORD == 4)
            val buffer = ByteBuffer.wrap(bytes)
            require(buffer.int == 1)
            val bins = mutableMapOf<Int,Bin>()
            while (buffer.hasRemaining()) {
                val bucket = buffer.short.toInt()
                val bin = Bin(buffer.short.toInt(), buffer.short.toInt(), buffer.short.toInt(),
                    buffer.short.toInt(), buffer.short.toInt(), buffer.short.toInt())
                require(bucket in 0 until 4*1430 && bin.count in 1..128)
                require(abs(bin.sumX) <= 4*bin.count && abs(bin.sumY) <= 4*bin.count)
                require(bin.xx in 0..16*bin.count && bin.yy in 0..16*bin.count && abs(bin.xy) <= 16*bin.count)
                require(bucket%1430 < 676 || bin == Bin(bin.count, 0, 0))
                require(bins.put(bucket,bin) == null)
            }
            return KeyStatistics(bins)
        }
    }
}

/** Editor-owned transient observations. Drop the entire attribution if a physical key, gesture,
 * cursor move or input method transformation makes the code differ from the tap sequence. */
internal class KeyTrace {
    private val letters = StringBuilder()
    private val taps = mutableListOf<KeyTap>()
    private var deleted: Pair<Char,KeyTap>? = null
    private var replacement: Pair<KeyEdit, KeyTap>? = null
    private var changed = false
    @Synchronized fun hasTaps() = taps.isNotEmpty()

    @Synchronized fun clear(firstTap: Char? = null) {
        // A new letter is queued just before the engine dismisses the preceding suggestions.
        if (firstTap != null && !changed && letters.singleOrNull() == firstTap) return
        letters.clear()
        taps.clear()
        deleted = null
        replacement = null
        changed = false
    }

    @Synchronized fun press(letter: Char?, tap: KeyTap?) {
        if (tap == null || taps.firstOrNull()?.layout?.let { it != tap.layout } == true) return clear()
        if (letter == '\b') {
            // Deleting the last letter ends the composition. Multiple edits are ambiguous.
            if (taps.size <= 1 || changed) return clear()
            deleted = letters.last() to taps.removeAt(taps.lastIndex)
            letters.deleteAt(letters.lastIndex)
            changed = true
            return
        }
        if (letter == null || letter !in 'a'..'z' || taps.size >= 128) return clear()
        deleted?.let { (previous, point) ->
            if (previous != letter && point.layout == tap.layout && PinyinLexicon.adjacent(previous, letter)) {
                replacement = KeyEdit(taps.size, "$previous>$letter") to point
            }
        }
        deleted = null
        letters.append(letter)
        taps.add(tap)
    }

    @Synchronized fun evidence(raw: String, rules: FuzzyPinyin, calibration: KeyStatistics?,
                               preedit: String = raw): KeyEvidence? {
        if (calibration == null || raw.isEmpty() || !raw.contentEquals(letters)) {
            clear()
            return if (rules.active) KeyEvidence(rules) else null
        }
        val manual = replacement?.let { (edit, point) ->
            if (rules.explainsReplacement(raw, preedit, edit)) null else KeyUpdate.of(edit, point)
        }
        // After a manual change only its own confirmed replacement can be attributed.
        return KeyEvidence(rules, if (changed) emptyList() else taps.toList(), calibration, manual)
    }
}

internal class KeyEvidence(
    val fuzzy: FuzzyPinyin,
    private val taps: List<KeyTap> = emptyList(),
    private val calibration: KeyStatistics = KeyStatistics(),
    private val manual: KeyUpdate? = null
) {
    fun update(edit: KeyEdit?): KeyUpdate? {
        if (edit == null) return manual
        if (manual != null) return null // Two corrections cannot be attributed to one contact.
        val contact = if (edit.index == taps.size && edit.pattern.startsWith('>')) taps.lastOrNull()
            else taps.getOrNull(edit.index)
        if (contact == null) return null
        return KeyUpdate.of(edit, contact)
    }
    fun bonus(edit: KeyEdit) = update(edit)?.let(calibration::bonus) ?: 0.0
}
