package com.github.yuriysemen.platesdetector.training

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrMinSizeTest {

    @Test
    fun cropAtMinimumSizeIsAccepted() {
        assertTrue(PlateOCR.isLargeEnoughForOcr(32, 32))
        assertTrue(PlateOCR.isLargeEnoughForOcr(200, 50))
    }

    @Test
    fun cropBelowMinimumOnEitherSideIsSkipped() {
        assertFalse(PlateOCR.isLargeEnoughForOcr(31, 100))
        assertFalse(PlateOCR.isLargeEnoughForOcr(100, 31))
        assertFalse(PlateOCR.isLargeEnoughForOcr(0, 0))
    }
}
