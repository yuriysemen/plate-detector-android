package com.github.yuriysemen.platesdetector

import org.junit.Assert.assertEquals
import org.junit.Test

class DetectionStatusTextTest {
    @Test
    fun noDetectionsShowsDetecting() = assertEquals("DETECTING...", detectionStatusText(0))

    @Test
    fun oneDetectionIsSingular() = assertEquals("Detected: 1 item", detectionStatusText(1))

    @Test
    fun manyDetectionsArePlural() = assertEquals("Detected: 5 items", detectionStatusText(5))
}
