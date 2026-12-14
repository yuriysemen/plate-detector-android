package com.github.yuriysemen.platesdetector

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IsInsideDisplayedFrameTest {

    // 360×640 frame in a 1080×2400 view, fill-centre: scale 3.75 → picture 1350×2400, the sides
    // cropped by 135 px each, so the picture covers the whole view.
    private fun inside(x: Float, y: Float) = isInsideDisplayedFrame(Offset(x, y), 360, 640, 1080f, 2400f)

    @Test
    fun centreIsInside() = assertTrue(inside(540f, 1200f))

    @Test
    fun wholeViewIsInsideWithFillCentre() {
        assertTrue(inside(0f, 0f))
        assertTrue(inside(1080f, 2400f))
        assertTrue(inside(0f, 2400f))
        assertTrue(inside(1080f, 0f))
    }

    @Test
    fun pointsOutsideTheViewAndPictureAreOutside() {
        assertFalse(inside(-200f, 1200f))
        assertFalse(inside(540f, 2500f))
    }

    @Test
    fun unknownFrameSizeAcceptsAnyTap() = assertTrue(isInsideDisplayedFrame(Offset(5f, 5f), 0, 0, 1080f, 2000f))
}
