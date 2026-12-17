package com.github.yuriysemen.platesdetector.training

import com.github.yuriysemen.platesdetector.training.plates.PlateNumberResolver
import com.github.yuriysemen.platesdetector.training.plates.PlatePatterns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlateNumberResolverTest {

    private fun resolve(s: String) = PlateNumberResolver.resolve(s)

    // --- Ukraine -----------------------------------------------------------------------------

    @Test
    fun uaExactIsFormatted() {
        val p = resolve("AA2345BC")!!
        assertEquals("AA 2345 BC", p.formatted)
        assertEquals("AA2345BC", p.normalized)
        assertEquals("UA", p.country)
        assertEquals(0, p.repairs)
        assertEquals(true, p.regionKnown)
    }

    @Test
    fun uaLetterInDigitSlotIsRepaired() {
        val p = resolve("AA 234B BC")!!
        assertEquals("AA 2348 BC", p.formatted)
        assertEquals(1, p.repairs)
    }

    @Test
    fun uaDigitInLetterSlotIsRepaired() {
        val p = resolve("8A 2345 BC")!!
        assertEquals("BA 2345 BC", p.formatted)
        assertEquals("UA", p.country)
    }

    @Test
    fun uaZeroInSeriesBecomesO() {
        assertEquals("AA 2345 OO", resolve("AA 2345 00")!!.formatted)
    }

    @Test
    fun uaRepairNotAllowedWhenLetterIsNotIssued() {
        // 5 → S would be needed, but S is not a UA plate letter.
        assertNotEquals("UA", resolve("5A2345BC")?.country)
    }

    @Test
    fun uaLetterNotIssuedIsRejected() {
        assertNotEquals("UA", resolve("AA2345BS")?.country)
    }

    @Test
    fun uaBandIsStrippedAndUsedAsHint() {
        assertEquals("AA 2345 BC", resolve("UA AA 2345 BC")!!.formatted)
        val p = resolve("UA\nAA 2345 BC")!!
        assertEquals("AA 2345 BC", p.formatted)
        assertEquals(0, p.skippedChars)
    }

    @Test
    fun cyrillicLookAlikesAreAccepted() {
        assertEquals("AA 2345 BC", resolve("АА 2345 ВС")!!.formatted)
    }

    @Test
    fun junkAroundThePlateIsSkipped() {
        val p = resolve("AUTO AA 2345 BC")!!
        assertEquals("AA 2345 BC", p.formatted)
        assertEquals(4, p.skippedChars)
    }

    @Test
    fun unknownRegionStillResolvesButRanksLower() {
        val p = resolve("OO2345BC")!!
        assertEquals("OO 2345 BC", p.formatted)
        assertEquals(false, p.regionKnown)
        assertTrue(p.confidence < resolve("AA2345BC")!!.confidence)
    }

    @Test
    fun twoRowPlateInEitherLineOrder() {
        assertEquals("AA 2345 BC", resolve("2345\nAA BC")!!.formatted)
        assertEquals("AA 2345 BC", resolve("AA BC\n2345")!!.formatted)
    }

    @Test
    fun tooManyRepairsIsRejected() {
        // B, B, 8 all need repairs: 3 > the 2 allowed.
        assertNull(resolve("88 2BB5 BC"))
    }

    // --- Pattern-specific repairs and EU -----------------------------------------------------

    @Test
    fun spainRepairsEightToB() {
        val p = resolve("1234 8CD")!!
        assertEquals("ES", p.country)
        assertEquals("1234 BCD", p.formatted)
    }

    @Test
    fun spainNeverRepairsToVowel() {
        // 4 → A would be needed, but Spanish plates have no vowels. (0 → D stays valid.)
        assertNotEquals("ES", resolve("1234 4CD")?.country)
        assertEquals("1234 DCD", resolve("1234 0CD")!!.formatted)
    }

    @Test
    fun countryHintBreaksAmbiguity() {
        // CA is a valid region in both UA and BG; UA wins by default, the BG band flips it.
        assertEquals("UA", resolve("CA 1234 AB")!!.country)
        assertEquals("BG", resolve("BG\nCA 1234 AB")!!.country)
    }

    @Test
    fun franceAndItaly() {
        val fr = resolve("AB-123-CD")!!
        assertEquals("FR", fr.country)
        assertEquals("AB-123-CD", fr.formatted)
        val it = resolve("I AB 123 CD")!!
        assertEquals("IT", it.country)
        assertEquals("AB 123 CD", it.formatted)
    }

    @Test
    fun germany() {
        val p = resolve("B AB 1234")!!
        assertEquals("DE", p.country)
        assertEquals("B AB 1234", p.formatted)
    }

    @Test
    fun poland() {
        val p = resolve("PL WA 12345")!!
        assertEquals("PL", p.country)
        assertEquals("WA 12345", p.formatted)
    }

    @Test
    fun belgiumNewFormat() {
        val p = resolve("1-ABC-123")!!
        assertEquals("BE", p.country)
        assertEquals("1-ABC-123", p.formatted)
    }

    @Test
    fun ocrSpacingPicksBetweenSameCharacterFormats() {
        // FR (LL-DDD-LL) and SK (LL-DDDLL) share characters; the OCR's hyphens decide.
        assertEquals("FR", resolve("AB-123-CD")!!.country)
        assertEquals("SK", resolve("BA-123CD")!!.country)
    }

    @Test
    fun onlyWholeTokensAreSkipped() {
        // Skipping just the "8" of "8A" would leave a BG-shaped plate; it must be repaired instead.
        assertEquals("UA", resolve("8A 2345 BC")!!.country)
    }

    @Test
    fun germanyNeedsItsSpacing() {
        assertNull(resolve("HELLO"))
        assertNotEquals("DE", resolve("BAB1234")?.country)
    }

    // Readings captured on the SM-A266B on 2026-12-11.
    @Test
    fun onDeviceCzechPlate() {
        val p = resolve("6AP 3017")!!
        assertEquals("CZ", p.country)
        assertEquals("6AP 3017", p.formatted)
    }

    @Test
    fun onDeviceFalsePositivesAreRejected() {
        // A UK plate: AX is not a Romanian county, and the UK is not in the catalogue.
        assertNull(resolve("AX08 JVA"))
        // Garbage whose hyphen contradicts every 6-slot layout.
        assertNull(resolve("694-966"))
        assertNull(resolve("996-V69"))
    }

    @Test
    fun onDeviceUkrainianReadings() {
        val cases = mapOf(
            "BH9503 KC" to "BH 9503 KC",
            "CE 8278.AM" to "CE 8278 AM",
            "KAD891 AC" to "KA 0891 AC",
            "KAO891 AC" to "KA 0891 AC",
            "AI S067 KB" to "AI 5067 KB",
            "BX 3784HA\n1" to "BX 3784 HA",
            // A stray character glued to either end.
            "BX 3784HAJ" to "BX 3784 HA",
            "EKI 2172PI" to "KI 2172 PI",
            "KI 2172PIL" to "KI 2172 PI",
            // L read for I.
            "KI 2172PL" to "KI 2172 PI",
            // A widely spaced series split by OCR.
            "AA 0084 T K" to "AA 0084 TK",
        )
        for ((raw, expected) in cases) {
            val p = resolve(raw)
            assertEquals("for '$raw'", expected, p?.formatted)
            assertEquals("for '$raw'", "UA", p?.country)
        }
    }

    @Test
    fun onDeviceMissingCharacterIsNotReadAsSlovak() {
        assertNotEquals("SK", resolve("BI5871B")?.country)
        assertNotEquals("SK", resolve("KI272PI")?.country)
        assertEquals("SK", resolve("BA-123CD")?.country)
    }

    @Test
    fun onDeviceInvalidUkrainianLettersStayUnresolved() {
        // Z and Y are never issued on UA plates (synthetic samples).
        assertNotEquals("UA", resolve("BX 8093ZA")?.country)
        assertNotEquals("UA", resolve("BC 3618 YA")?.country)
    }

    @Test
    fun garbageIsUnresolved() {
        assertNull(resolve("HELLO"))
        assertNull(resolve(""))
        assertNull(resolve("---"))
    }

    // --- Catalogue ---------------------------------------------------------------------------

    @Test
    fun catalogueOnlyHasFormatsInUseSince2010() {
        assertTrue(PlatePatterns.ALL.all { it.inUseSince(2010) })
        assertEquals(PlatePatterns.ALL.size, PlatePatterns.ALL.map { it.id }.toSet().size)
    }

    @Test
    fun resolutionIsFast() {
        val inputs = listOf("AA2345BC", "UA AA 234B BC", "AUTO AA 2345 BC", "HELLO", "1234 8CD")
        repeat(50) { inputs.forEach { resolve(it) } } // warm-up
        val t0 = System.nanoTime()
        repeat(200) { inputs.forEach { resolve(it) } }
        val perCallMs = (System.nanoTime() - t0) / 1e6 / (200 * inputs.size)
        assertTrue("resolve took $perCallMs ms per call", perCallMs < 5.0)
    }
}
