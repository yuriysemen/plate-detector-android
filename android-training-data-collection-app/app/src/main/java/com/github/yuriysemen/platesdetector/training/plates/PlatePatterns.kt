package com.github.yuriysemen.platesdetector.training.plates

/**
 * Plate formats issued, or still legally on the road, since 2010: Ukraine plus EU countries
 * (REQ-045). Rows marked VERIFY in the requirement still need checking against an official source.
 */
object PlatePatterns {

    private val LATIN = ('A'..'Z').toSet()
    private fun latinWithout(excluded: String) = LATIN - excluded.toSet()

    /** The 12 Cyrillic letters issued on UA plates, as their Latin look-alikes. */
    val UA_LETTERS = "ABCEHIKMOPTX".toSet()

    /** BG uses the same look-alike idea, with `Y` (У) instead of `I`. */
    private val BG_LETTERS = "ABCEHKMOPTXY".toSet()

    /**
     * UA region codes: the 2004 set (A*, B*, C*) and the second set added in 2013 (K*, H*, I*).
     * VERIFY against the current official MVS/HSC table.
     */
    val UA_REGIONS: Set<String> = setOf(
        // 2004
        "AA", "AB", "AC", "AE", "AH", "AI", "AK", "AM", "AO", "AP", "AT", "AX",
        "BA", "BB", "BC", "BE", "BH", "BI", "BK", "BM", "BO", "BT", "BX",
        "CA", "CB", "CE", "CH",
        // 2013 second set
        "KA", "KB", "KC", "KE", "KH", "KI", "KK", "KM", "KO", "KP", "KT", "KX",
        "HA", "HB", "HC", "HE", "HH", "HI", "HK", "HM", "HO", "HT", "HX",
        "IA", "IB", "IE", "IH",
    )

    private val BG_REGIONS = setOf(
        "A", "B", "BH", "BP", "BT", "E", "EB", "EH", "K", "KH", "M", "H", "OB", "P", "PA", "PB",
        "PK", "PP", "C", "CA", "CB", "CH", "CM", "CO", "CC", "CT", "T", "TX", "X", "Y",
    )

    private val RO_COUNTIES = setOf(
        "AB", "AG", "AR", "BC", "BH", "BN", "BR", "BT", "BV", "BZ", "CJ", "CL", "CS", "CT", "CV",
        "DB", "DJ", "GJ", "GL", "GR", "HD", "HR", "IF", "IL", "IS", "MH", "MM", "MS", "NT", "OT",
        "PH", "SB", "SJ", "SM", "SV", "TL", "TM", "TR", "VL", "VN", "VS",
    )

    /** Tie-break order between countries: UA first, then neighbours and common transit countries. */
    val COUNTRY_ORDER: List<String> = listOf(
        "UA", "PL", "SK", "HU", "RO", "BG", "DE", "CZ", "LT", "LV", "EE", "FR", "IT", "ES", "PT", "BE", "NL",
    )

    val UA: List<PlatePattern> = listOf(
        PlatePattern(
            id = "UA_STANDARD_2004", country = "UA", layout = "LL DDDD LL", letters = UA_LETTERS,
            regionCodes = UA_REGIONS, validFrom = 2004,
        ),
        // Square/motorcycle plates read as two lines "2345" / "AA BC". Shown in the standard order.
        PlatePattern(
            id = "UA_STANDARD_2004_TWO_ROW", country = "UA", layout = "DDDD LL LL", letters = UA_LETTERS,
            regionCodes = UA_REGIONS, regionGroup = 1, validFrom = 2004, priority = 1,
            displayOrder = intArrayOf(4, 5, 0, 1, 2, 3, 6, 7), displayLayout = "LL DDDD LL",
        ),
    )

    private val DE: List<PlatePattern> = buildList {
        // District (1–3 letters), 1–2 letters, 1–4 digits, optional E (electric) / H (historic).
        // At most 8 characters. No district whitelist yet, so these never skip extra characters.
        for (a in 1..3) for (b in 1..2) for (d in 1..4) for (suffix in listOf("", "[EH]")) {
            val len = a + b + d + if (suffix.isEmpty()) 0 else 1
            if (len > 8) continue
            add(
                PlatePattern(
                    id = "DE_${a}_${b}_${d}${if (suffix.isEmpty()) "" else "_EH"}", country = "DE",
                    layout = "L".repeat(a) + " " + "L".repeat(b) + " " + "D".repeat(d) + suffix,
                    letters = LATIN, validFrom = 1956, priority = 2, allowSkip = false, requireLayout = true,
                )
            )
        }
    }

    private val PL: List<PlatePattern> = run {
        // Voivodeship letter + district letter(s), then the resource part. Resource letters exclude
        // B D I O Z. VERIFY the full list of 3-letter-district variants.
        val voivodeship = "[BCDEFGKLNOPRSTWZ]"
        val resource = "[" + latinWithout("BDIOZ").sorted().joinToString("") + "]"
        val twoLetter = listOf("DDDDD", "DDDDL", "DDDLL", "DLDDD", "DLLDD")
        val threeLetter = listOf(
            "LDDD", "DDLL", "DLDD", "DDLD", "DLLD", "LDDL", "LDLL", "LLDD", "DDDDD", "DDDDL", "DDDLL",
        )
        fun res(s: String) = s.map { if (it == 'L') resource else "D" }.joinToString("")
        twoLetter.map {
            PlatePattern("PL_2_$it", "PL", "${voivodeship}L ${res(it)}", LATIN, validFrom = 2000, priority = 2, allowSkip = false, requireLayout = true)
        } + threeLetter.map {
            PlatePattern("PL_3_$it", "PL", "${voivodeship}LL ${res(it)}", LATIN, validFrom = 2000, priority = 2, allowSkip = false, requireLayout = true)
        }
    }

    private val NL: List<PlatePattern> = run {
        // Side-codes 4–14: all still on the road after 2010. No vowels, no C or Q.
        val nl = "BDFGHJKLMNPRSTVXZ".toSet()
        listOf(
            4 to "LL-DD-LL", 5 to "LL-LL-DD", 6 to "DD-LL-LL", 7 to "DD-LLL-D", 8 to "D-LLL-DD",
            9 to "LL-DDD-L", 10 to "L-DDD-LL", 11 to "LLL-DD-L", 12 to "L-DD-LLL", 13 to "D-LL-DDD",
            14 to "DDD-LL-D",
        ).map { (code, layout) ->
            PlatePattern("NL_SIDECODE_$code", "NL", layout, nl, validFrom = 1978, priority = 1, allowSkip = false)
        }
    }

    private val CZ_REGION = "[ABCEHJKLMPSTUZ]"

    private val OTHER_EU: List<PlatePattern> = listOf(
        PlatePattern("FR_SIV_2009", "FR", "LL-DDD-LL", latinWithout("IOU"), validFrom = 2009),
        PlatePattern("IT_1994", "IT", "LL DDD LL", latinWithout("IOQU"), validFrom = 1994),
        PlatePattern("ES_2000", "ES", "DDDD LLL", "BCDFGHJKLMNPRSTVWXYZ".toSet(), validFrom = 2000),
        PlatePattern("PT_2020", "PT", "LL-DD-LL", LATIN, validFrom = 2020),
        PlatePattern("PT_2005", "PT", "DD-LL-DD", LATIN, validFrom = 2005, priority = 1),
        PlatePattern("PT_1992", "PT", "DD-DD-LL", LATIN, validFrom = 1992, priority = 1),
        PlatePattern("PT_1937", "PT", "LL-DD-DD", LATIN, validFrom = 1937, priority = 2),
        PlatePattern("CZ_2001_DIGIT", "CZ", "D${CZ_REGION}D DDDD", LATIN, validFrom = 2001),
        PlatePattern("CZ_2001_LETTER", "CZ", "D${CZ_REGION}L DDDD", LATIN, validFrom = 2001, priority = 1),
        // VERIFY: Slovakia's 2023 format (no district) is not included yet.
        // The coat of arms between the groups always shows up as a gap in the OCR text.
        PlatePattern("SK_1997", "SK", "LL-DDDLL", LATIN, validFrom = 1997, requireLayout = true),
        PlatePattern("HU_1990", "HU", "LLL-DDD", LATIN, validFrom = 1990),
        PlatePattern("HU_2022", "HU", "LL LL-DDD", LATIN, validFrom = 2022),
        PlatePattern("RO_COUNTY", "RO", "LL DD LLL", LATIN, regionCodes = RO_COUNTIES, strictRegion = true, validFrom = 1992),
        PlatePattern("RO_BUCHAREST_2", "RO", "[B] DD LLL", LATIN, validFrom = 1992),
        PlatePattern("RO_BUCHAREST_3", "RO", "[B] DDD LLL", LATIN, validFrom = 1992),
        PlatePattern("BG_2_LETTER", "BG", "LL DDDD LL", BG_LETTERS, regionCodes = BG_REGIONS, strictRegion = true, validFrom = 1986),
        PlatePattern("BG_1_LETTER", "BG", "L DDDD LL", BG_LETTERS, regionCodes = BG_REGIONS, strictRegion = true, validFrom = 1986),
        PlatePattern("LT_2004", "LT", "LLL DDD", LATIN, validFrom = 2004),
        PlatePattern("LV_1992", "LV", "LL-DDDD", LATIN, validFrom = 1992),
        PlatePattern("EE_1993", "EE", "DDD LLL", LATIN, validFrom = 1993),
        PlatePattern("BE_2010", "BE", "D-LLL-DDD", LATIN, validFrom = 2010),
        PlatePattern("BE_1973", "BE", "LLL-DDD", LATIN, validFrom = 1973, priority = 1),
    )

    /** The full catalogue, limited to formats still in use since 2010. */
    val ALL: List<PlatePattern> = (UA + OTHER_EU + PL + DE + NL).filter { it.inUseSince(2010) }

    /** Codes printed on the plate's country band (blue `UA` strip or EU band), mapped to countries. */
    val BAND_CODES: Map<String, String> = mapOf(
        "UA" to "UA", "PL" to "PL", "D" to "DE", "CZ" to "CZ", "SK" to "SK", "H" to "HU",
        "RO" to "RO", "BG" to "BG", "LT" to "LT", "LV" to "LV", "EST" to "EE", "F" to "FR",
        "I" to "IT", "E" to "ES", "P" to "PT", "B" to "BE", "NL" to "NL",
    )
}
