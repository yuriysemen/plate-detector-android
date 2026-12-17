package com.github.yuriysemen.platesdetector.training.plates

/** One character position of a plate pattern: a digit slot, or a letter slot with its allowed letters. */
internal class Slot(val digit: Boolean, val letters: Set<Char>)

/**
 * A plate format, declared with a small layout language (REQ-045 FR-1):
 *
 * - `L`: a letter from [letters]
 * - `D`: a digit
 * - `[XYZ]`: a letter limited to the listed set
 * - space or `-`: a separator, kept as-is when formatting; it also starts a new group
 *
 * Example: `"LL DDDD LL"` formats `AA2345BC` as `AA 2345 BC`.
 *
 * [regionCodes] is an optional whitelist for group [regionGroup] (for example the UA region code). A
 * code that isn't on the list doesn't reject the match, but it ranks lower.
 *
 * [displayOrder] and [displayLayout] let a pattern read in one physical order (such as a two-row
 * plate) be shown in the country's canonical order.
 */
class PlatePattern(
    val id: String,
    val country: String,
    val layout: String,
    val letters: Set<Char>,
    val regionCodes: Set<String>? = null,
    val regionGroup: Int = 0,
    val validFrom: Int,
    val validTo: Int? = null,
    val priority: Int = 0,
    allowSkip: Boolean? = null,
    /**
     * When true, the OCR text must show exactly this pattern's group breaks (spaces, hyphens or
     * line breaks). Used for formats with no code whitelist, such as DE and PL, which would
     * otherwise match ordinary words.
     */
    val requireLayout: Boolean = false,
    /** When true, a region code that isn't in [regionCodes] rejects the match instead of ranking it lower. */
    val strictRegion: Boolean = false,
    private val displayOrder: IntArray? = null,
    private val displayLayout: String? = null,
) {
    internal val slots: List<Slot>
    private val separatorBefore: List<String>
    internal val groups: List<IntRange>

    /** Group break positions (slot index where a new group starts) and their separator. */
    internal val breaks: Map<Int, Char>

    /**
     * Whether extra OCR characters around the match may be skipped. Short or loosely-checked
     * patterns would otherwise match almost any noise, so by default only patterns with 7 or more
     * slots allow it.
     */
    val allowSkip: Boolean

    init {
        val (s, seps) = parse(layout, letters)
        slots = s
        separatorBefore = seps
        val g = mutableListOf<IntRange>()
        var start = 0
        for (i in 1 until slots.size) {
            if (seps[i].isNotEmpty()) {
                g += start until i
                start = i
            }
        }
        g += start until slots.size
        groups = g
        breaks = (1 until slots.size).filter { seps[it].isNotEmpty() }
            .associateWith { if ('-' in seps[it]) '-' else ' ' }
        this.allowSkip = allowSkip ?: (slots.size >= 7)
        require(displayOrder == null || displayOrder.sorted() == slots.indices.toList()) {
            "displayOrder of $id must be a permutation of its slots"
        }
    }

    /** Whether the format was issued, or is still legally on the road, in [year] or later. */
    fun inUseSince(year: Int): Boolean = validTo == null || validTo >= year

    internal fun regionOf(chars: CharArray): String? =
        regionCodes?.let { groups.getOrNull(regionGroup)?.let { r -> String(chars, r.first, r.count()) } }

    /** The plate in canonical character order, without separators. */
    internal fun normalized(chars: CharArray): String =
        if (displayOrder == null) String(chars) else String(CharArray(chars.size) { chars[displayOrder[it]] })

    /** The plate formatted for display, for example `AA 2345 BC`. */
    internal fun format(chars: CharArray): String {
        val canonical = normalized(chars)
        val seps = if (displayLayout == null) separatorBefore else parse(displayLayout, letters).second
        val sb = StringBuilder()
        for (i in canonical.indices) sb.append(seps[i]).append(canonical[i])
        return sb.toString()
    }

    override fun toString(): String = "$id($layout)"

    private companion object {
        fun parse(layout: String, letters: Set<Char>): Pair<List<Slot>, List<String>> {
            val slots = mutableListOf<Slot>()
            val seps = mutableListOf<String>()
            var pending = ""
            var i = 0
            while (i < layout.length) {
                val c = layout[i]
                when {
                    c == 'L' || c == 'D' || c == '[' -> {
                        val slot = when (c) {
                            'L' -> Slot(false, letters)
                            'D' -> Slot(true, emptySet())
                            else -> {
                                val end = layout.indexOf(']', i)
                                require(end > i) { "Unclosed [ in $layout" }
                                val set = layout.substring(i + 1, end).toSet()
                                i = end
                                Slot(false, set)
                            }
                        }
                        slots += slot
                        seps += if (slots.size == 1) "" else pending
                        pending = ""
                    }
                    c == ' ' || c == '-' -> pending += c
                    else -> throw IllegalArgumentException("Bad layout char '$c' in $layout")
                }
                i++
            }
            return slots to seps
        }
    }
}
