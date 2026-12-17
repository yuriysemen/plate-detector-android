package com.github.yuriysemen.platesdetector.training

import org.junit.Assert.assertEquals
import org.junit.Test

class DetectionStatusTextTest {
    @Test
    fun noDetectionsShowsDetecting() = assertEquals("DETECTING...", detectionStatusText(0))

    @Test
    fun oneDetectionShowsDetected() = assertEquals("DETECTED", detectionStatusText(1))

    @Test
    fun manyDetectionsShowNoCount() = assertEquals("DETECTED", detectionStatusText(5))
}
