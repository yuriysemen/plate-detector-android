package com.github.yuriysemen.platesdetector.training.plates

import kotlin.math.min

/** A plate number resolved from OCR text (REQ-045). */
data class PlateNumber(
    /** For display, for example `AA 2345 BC`. */
    val formatted: String,
    /** Without separators, in canonical order, for example `AA2345BC`. */
    val normalized: String,
    /** ISO 3166-1 alpha-2 code, for example `UA`. */
    val country: String,
    val patternId: String,
    /** How many characters were changed by look-alike repair (`8 → B`, `B → 8`, …). */
    val repairs: Int,
    /** Positions (in the matched window, before any reordering) that were repaired. */
    val repairedPositions: List<Int>,
    /** OCR characters around the plate that were ignored (frame text, stickers, …). */
    val skippedChars: Int,
    /** Whether the region code is on the pattern's whitelist; null if the pattern has no whitelist. */
    val regionKnown: Boolean?,
    val rawText: String,
    val confidence: Float,
)

/**
 * Turns raw OCR text into a validated, formatted plate number by matching it against
 * [PlatePatterns] with slot-aware look-alike repair. Pure Kotlin, no Android dependencies.
 */
object PlateNumberResolver {

    /** Most characters ignored around a plate in the OCR text. */
    const val MAX_SKIPPED = 4

    // Scoring weights. Lower score wins.
    private const val REPAIR_COST = 1.0
    private const val SKIP_COST = 0.3
    private const val REGION_KNOWN_BONUS = 1.0
    private const val REGION_UNKNOWN_PENALTY = 0.5
    private const val HINT_BONUS = 1.5
    private const val COUNTRY_RANK_COST = 0.02
    private const val PRIORITY_COST = 0.005
    private const val SHORT_PATTERN_SLOTS = 7
    private const val UNALIGNED_SKIP_COST = 1.2
    private const val EXTRA_BREAK_COST = 0.5
    private const val LAYOUT_MATCH_BONUS = 0.3
    private const val SEPARATOR_MATCH_BONUS = 0.1

    /** A digit read in a letter slot may be any of these letters, if the pattern allows it. */
    private val DIGIT_TO_LETTERS: Map<Char, List<Char>> = mapOf(
        '0' to listOf('O', 'D', 'Q'),
        '1' to listOf('I', 'L', 'J'),
        '2' to listOf('Z'),
        '4' to listOf('A'),
        '5' to listOf('S'),
        '6' to listOf('G'),
        '7' to listOf('T'),
        '8' to listOf('B'),
    )

    /** A letter read in a digit slot becomes this digit. */
    private val LETTER_TO_DIGIT: Map<Char, Char> = mapOf(
        'O' to '0', 'D' to '0', 'Q' to '0',
        'I' to '1', 'L' to '1', 'J' to '1',
        'Z' to '2', 'A' to '4', 'S' to '5', 'G' to '6', 'T' to '7', 'B' to '8',
    )

    /**
     * A letter the pattern doesn't allow may be read as a look-alike letter it does allow. Only
     * pairs seen on device: `L` read for `I` (ML Kit often returns a lowercase-looking l).
     */
    private val LETTER_TO_LETTER: Map<Char, Char> = mapOf('L' to 'I')

    /** Cyrillic look-alikes (upper case) mapped to the Latin letters they're printed as. */
    private val CYRILLIC_TO_LATIN: Map<Char, Char> = mapOf(
        'А' to 'A', 'В' to 'B', 'С' to 'C', 'Е' to 'E', 'Н' to 'H', 'І' to 'I', 'К' to 'K',
        'М' to 'M', 'О' to 'O', 'Р' to 'P', 'Т' to 'T', 'Х' to 'X', 'У' to 'Y',
    )

    /** Short formats leave little evidence, so they get one repair; 8+ slot formats get two. */
    fun maxRepairs(slotCount: Int): Int = min(2, slotCount / 4)

    fun resolve(rawText: String, patterns: List<PlatePattern> = PlatePatterns.ALL): PlateNumber? {
        val lines: List<List<Token>> = rawText.uppercase().lines()
            .map { line -> line.map { CYRILLIC_TO_LATIN[it] ?: it }.joinToString("") }
            .map(::tokenize)
            .filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null

        // Country band: a separate code token at the start of a line, or a line on its own.
        var hint: String? = null
        val withoutBand = lines.map { tokens ->
            val code = tokens.first().text
            val country = PlatePatterns.BAND_CODES[code]
            if (country != null && hint == null && tokens.size + lines.size > 2) hint = country
            // Multi-letter codes are dropped from the text. Single letters stay (they may be part
            // of the plate, for example Bucharest's "B"); whole-token skipping can still drop them.
            if (country != null && code.length >= 2) tokens.drop(1) else tokens
        }.filter { it.isNotEmpty() }

        val texts = LinkedHashMap<String, OcrText>()
        for (variant in listOf(lines, withoutBand)) {
            for (order in permutations(variant)) {
                val t = OcrText.of(order)
                texts.putIfAbsent(t.key, t)
            }
        }

        var best: Candidate? = null
        for (text in texts.values) for (p in patterns) {
            val c = bestMatch(text, p, hint) ?: continue
            if (best == null || c.score < best.score) best = c
        }
        val b = best ?: return null
        val p = b.pattern
        val region = p.regionOf(b.chars)
        val regionKnown = region?.let { it in p.regionCodes!! }
        val confidence = (0.95f - 0.15f * b.repairs - 0.05f * b.skipped -
            (if (regionKnown == false) 0.15f else 0f)).coerceIn(0.1f, 0.95f)
        return PlateNumber(
            formatted = p.format(b.chars),
            normalized = p.normalized(b.chars),
            country = p.country,
            patternId = p.id,
            repairs = b.repairs,
            repairedPositions = b.repaired,
            skippedChars = b.skipped,
            regionKnown = regionKnown,
            rawText = rawText,
            confidence = confidence,
        )
    }

    /** One alphanumeric run of OCR text, with the separator before it (`-` or space). */
    private class Token(val text: String, val sepBefore: Char)

    private fun tokenize(line: String): List<Token> {
        val result = mutableListOf<Token>()
        val re = Regex("[A-Z0-9]+")
        var last = 0
        for (m in re.findAll(line)) {
            val gap = line.substring(last, m.range.first)
            result += Token(m.value, if ('-' in gap) '-' else ' ')
            last = m.range.last + 1
        }
        return result
    }

    /**
     * OCR characters joined without separators, plus where the token breaks were:
     * position → separator (`-` or space; line breaks count as a space).
     */
    private class OcrText(val chars: String, val breaks: Map<Int, Char>) {
        val key = chars + breaks.entries.joinToString(",") { "${it.key}${it.value}" }

        companion object {
            fun of(lines: List<List<Token>>): OcrText {
                val sb = StringBuilder()
                val breaks = mutableMapOf<Int, Char>()
                for ((li, line) in lines.withIndex()) for ((ti, t) in line.withIndex()) {
                    if (sb.isNotEmpty()) breaks[sb.length] = if (ti == 0 && li > 0) ' ' else t.sepBefore
                    sb.append(t.text)
                }
                return OcrText(sb.toString(), breaks)
            }
        }
    }

    private class Candidate(
        val pattern: PlatePattern,
        val chars: CharArray,
        val repairs: Int,
        val repaired: List<Int>,
        val skipped: Int,
        val score: Double,
    )

    private fun bestMatch(text: OcrText, p: PlatePattern, hint: String?): Candidate? {
        val n = p.slots.size
        val len = text.chars.length
        val skipped = len - n
        if (skipped < 0 || skipped > MAX_SKIPPED || (skipped > 0 && !p.allowSkip)) return null
        val baseBudget = maxRepairs(n)
        var best: Candidate? = null
        for (start in 0..skipped) {
            val end = start + n
            // Skipped text should be whole OCR tokens: a plate rarely starts or ends mid-token. The
            // one exception is a single stray character glued to either end of the whole text (a
            // frame edge read as "J", "|" or "E"), which may be cut off at a higher cost.
            var unaligned = 0
            if (start > 0 && start !in text.breaks) {
                if (start == 1) unaligned++ else continue
            }
            if (end < len && end !in text.breaks) {
                if (end == len - 1) unaligned++ else continue
            }
            // Breaks inside the window, relative to the window start.
            val inner = text.breaks.filterKeys { it in (start + 1) until end }.mapKeys { it.key - start }
            // An OCR break where the pattern has none contradicts it (for example "694-966" is not
            // PT "LL-DD-DD"). Missing breaks are fine: OCR often runs groups together. Patterns
            // checked by a region whitelist only pay a penalty, because OCR sometimes splits a
            // widely spaced group ("AA 0084 T K").
            val extraBreaks = inner.keys.count { it !in p.breaks }
            if (extraBreaks > 0 && p.regionCodes == null) continue
            val layoutMatch = extraBreaks == 0 && inner.keys == p.breaks.keys
            if (p.requireLayout && !layoutMatch) continue
            val sepMatch = layoutMatch && inner == p.breaks
            // Short formats without a region whitelist leave too little evidence for a guess:
            // repair them only when the OCR's spacing confirms the layout.
            val budget = if (n <= SHORT_PATTERN_SLOTS && p.regionCodes == null && !layoutMatch) 0 else baseBudget
            val options = Array(n) { i -> slotOptions(text.chars[start + i], p.slots[i]) }
            if (options.any { it.isEmpty() }) continue
            enumerate(options, budget) { chars, repaired ->
                if (p.strictRegion && p.regionOf(chars) !in p.regionCodes!!) return@enumerate
                var score = score(p, chars, repaired.size, skipped, hint) +
                    unaligned * UNALIGNED_SKIP_COST + extraBreaks * EXTRA_BREAK_COST
                if (layoutMatch) score -= LAYOUT_MATCH_BONUS
                if (sepMatch) score -= SEPARATOR_MATCH_BONUS
                if (best == null || score < best!!.score) {
                    best = Candidate(p, chars.copyOf(), repaired.size, repaired.toList(), skipped, score)
                }
            }
        }
        return best
    }

    /** The characters a slot may become, each with its repair cost (0 = read as-is, 1 = repaired). */
    private fun slotOptions(c: Char, slot: Slot): List<Pair<Char, Int>> = when {
        slot.digit && c in '0'..'9' -> listOf(c to 0)
        slot.digit -> LETTER_TO_DIGIT[c]?.let { listOf(it to 1) } ?: emptyList()
        c in 'A'..'Z' -> when {
            c in slot.letters -> listOf(c to 0)
            else -> LETTER_TO_LETTER[c]?.takeIf { it in slot.letters }?.let { listOf(it to 1) } ?: emptyList()
        }
        else -> DIGIT_TO_LETTERS[c].orEmpty().filter { it in slot.letters }.map { it to 1 }
    }

    /** Calls [onResult] for every combination of slot options within the repair [budget]. */
    private fun enumerate(
        options: Array<List<Pair<Char, Int>>>,
        budget: Int,
        onResult: (CharArray, List<Int>) -> Unit,
    ) {
        if (options.sumOf { opts -> if (opts.all { it.second > 0 }) 1 else 0 } > budget) return
        val chars = CharArray(options.size)
        val repaired = ArrayList<Int>()
        fun go(i: Int) {
            if (i == options.size) {
                onResult(chars, repaired)
                return
            }
            for ((ch, cost) in options[i]) {
                if (cost > 0 && repaired.size >= budget) continue
                chars[i] = ch
                if (cost > 0) repaired += i
                go(i + 1)
                if (cost > 0) repaired.removeAt(repaired.size - 1)
            }
        }
        go(0)
    }

    private fun score(p: PlatePattern, chars: CharArray, repairs: Int, skipped: Int, hint: String?): Double {
        var s = repairs * REPAIR_COST + skipped * SKIP_COST
        p.regionOf(chars)?.let { region ->
            s += if (region in p.regionCodes!!) -REGION_KNOWN_BONUS else REGION_UNKNOWN_PENALTY
        }
        if (hint != null && hint == p.country) s -= HINT_BONUS
        val rank = PlatePatterns.COUNTRY_ORDER.indexOf(p.country).let { if (it < 0) PlatePatterns.COUNTRY_ORDER.size else it }
        s += rank * COUNTRY_RANK_COST + p.priority * PRIORITY_COST
        return s
    }

    /** All orders of up to 3 lines (two-row plates may be read in either order); more lines keep their order. */
    private fun <T> permutations(lines: List<T>): List<List<T>> {
        if (lines.size !in 2..3) return listOf(lines)
        val result = mutableListOf<List<T>>()
        fun go(prefix: List<T>, rest: List<T>) {
            if (rest.isEmpty()) result += prefix
            else rest.indices.forEach { i -> go(prefix + rest[i], rest.filterIndexed { j, _ -> j != i }) }
        }
        go(emptyList(), lines)
        return result
    }
}
