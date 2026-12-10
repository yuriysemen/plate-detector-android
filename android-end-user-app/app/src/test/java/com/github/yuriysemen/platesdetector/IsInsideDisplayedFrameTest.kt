package com.github.yuriysemen.platesdetector

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IsInsideDisplayedFrameTest {

    // 480×640 frame in a 1080×2000 view: scale 2.25 → picture 1080×1440, bars of 280 px top/bottom.
    private fun inside(x: Float, y: Float) = isInsideDisplayedFrame(Offset(x, y), 480, 640, 1080f, 2000f)

    @Test
    fun centreIsInside() = assertTrue(inside(540f, 1000f))

    @Test
    fun topAndBottomBarsAreOutside() {
        assertFalse(inside(540f, 100f))
        assertFalse(inside(540f, 1900f))
    }

    @Test
    fun pictureEdgesAreInside() {
        assertTrue(inside(0f, 280f))
        assertTrue(inside(1080f, 1720f))
    }

    @Test
    fun sideBarsAreOutsideInLandscapeView() {
        // 480×640 frame in a 2000×1080 view: scale 1.6875 → picture 810 px wide, bars of 595 px.
        assertFalse(isInsideDisplayedFrame(Offset(100f, 540f), 480, 640, 2000f, 1080f))
        assertTrue(isInsideDisplayedFrame(Offset(1000f, 540f), 480, 640, 2000f, 1080f))
    }

    @Test
    fun unknownFrameSizeAcceptsAnyTap() = assertTrue(isInsideDisplayedFrame(Offset(5f, 5f), 0, 0, 1080f, 2000f))
}
