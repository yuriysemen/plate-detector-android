package com.github.yuriysemen.platesdetector.training

import org.junit.Assert.assertEquals
import org.junit.Test

class PlateBoxColorTest {
    private fun det(ocrText: String?) = Detection(0f, 0f, 10f, 10f, 0.8f, 0, ocrText = ocrText)

    @Test
    fun resolvedNumberIsGreen() = assertEquals(PLATE_MATCHED_COLOR, plateBoxColor(det("AA 2345 BC")))

    @Test
    fun noNumberIsRed() = assertEquals(PLATE_UNMATCHED_COLOR, plateBoxColor(det(null)))

    @Test
    fun emptyNumberIsRed() = assertEquals(PLATE_UNMATCHED_COLOR, plateBoxColor(det("")))
}
