package com.github.yuriysemen.platesdetector.training

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlateMeteringTargetTest {
    private fun det(l: Float, t: Float, r: Float, b: Float) = Detection(l, t, r, b, 0.8f, 0)

    @Test
    fun noDetectionsNoTarget() = assertNull(plateMeteringTarget(emptyList(), 480, 640, 1080f, 1440f))

    @Test
    fun unknownSizesNoTarget() = assertNull(plateMeteringTarget(listOf(det(0f, 0f, 10f, 10f)), 0, 0, 0f, 0f))

    @Test
    fun picksLargestPlateCentre() {
        val small = det(0f, 0f, 20f, 10f)
        val large = det(100f, 200f, 300f, 260f) // centre (200, 230)
        // 480x640 frame into a 960x1280 view: scale 2, no letterbox.
        val p = plateMeteringTarget(listOf(small, large), 480, 640, 960f, 1280f)!!
        assertEquals(400f, p.x, 0.01f)
        assertEquals(460f, p.y, 0.01f)
    }

    @Test
    fun accountsForFillCenterCrop() {
        // 360x640 frame into a 1080x2400 view: scale max(3, 3.75) = 3.75 -> picture 1350x2400,
        // offX = -135 (sides cropped), offY = 0.
        val p = plateMeteringTarget(listOf(det(0f, 0f, 360f, 640f)), 360, 640, 1080f, 2400f)!!
        assertEquals(540f, p.x, 0.01f)
        assertEquals(1200f, p.y, 0.01f)
        val q = plateMeteringTarget(listOf(det(100f, 100f, 120f, 120f)), 360, 640, 1080f, 2400f)!!
        assertEquals(-135f + 110f * 3.75f, q.x, 0.01f)
        assertEquals(110f * 3.75f, q.y, 0.01f)
    }
}
