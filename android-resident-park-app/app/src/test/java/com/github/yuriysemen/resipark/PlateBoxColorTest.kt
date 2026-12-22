package com.github.yuriysemen.resipark

import org.junit.Assert.assertEquals
import org.junit.Test

class PlateBoxColorTest {
    private fun det(ocrText: String?) = Detection(0f, 0f, 10f, 10f, 0.8f, 0, ocrText = ocrText)
    private val allowed: (String) -> Boolean = { it == "AA 2345 BC" }

    @Test
    fun allowedNumberIsGreen() = assertEquals(PLATE_ALLOWED_COLOR, plateBoxColor(det("AA 2345 BC"), allowed))

    @Test
    fun readButNotAllowedIsRed() = assertEquals(PLATE_DENIED_COLOR, plateBoxColor(det("BC 9999 AA"), allowed))

    @Test
    fun noNumberIsYellow() = assertEquals(PLATE_UNREAD_COLOR, plateBoxColor(det(null), allowed))

    @Test
    fun emptyNumberIsYellow() = assertEquals(PLATE_UNREAD_COLOR, plateBoxColor(det(""), allowed))
}
