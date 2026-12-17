package com.github.yuriysemen.platesdetector.training

import org.junit.Assert.assertEquals
import org.junit.Test

class SuppressDuplicatesTest {
    private fun det(l: Float, t: Float, r: Float, b: Float, score: Float, cls: Int = 0) =
        Detection(l, t, r, b, score, cls)

    @Test
    fun paddedRepeatsOfTopDetectionCollapseToOne() {
        // Model output padding seen on device: one plate repeated 43 times.
        val plate = det(65f, 454f, 416f, 640f, 0.766f)
        assertEquals(1, suppressDuplicates(List(43) { plate }).size)
    }

    @Test
    fun distinctPlatesAreKept() {
        val a = det(168f, 401f, 197f, 412f, 0.688f)
        val b = det(280f, 245f, 309f, 255f, 0.669f)
        val c = det(61f, 271f, 88f, 282f, 0.368f)
        val input = listOf(a, a, a, b, c, b)
        assertEquals(listOf(a, b, c), suppressDuplicates(input))
    }

    @Test
    fun heavilyOverlappingBoxKeepsHigherScore() {
        val strong = det(100f, 100f, 200f, 140f, 0.9f)
        val weak = det(102f, 101f, 201f, 141f, 0.5f)
        assertEquals(listOf(strong), suppressDuplicates(listOf(weak, strong)))
    }

    @Test
    fun differentClassesAreNotMerged() {
        val a = det(100f, 100f, 200f, 140f, 0.9f, cls = 0)
        val b = det(100f, 100f, 200f, 140f, 0.8f, cls = 1)
        assertEquals(2, suppressDuplicates(listOf(a, b)).size)
    }

    @Test
    fun identicalZeroAreaBoxesCollapse() {
        val z = det(0f, 0f, 0f, 0f, 0.5f)
        assertEquals(1, suppressDuplicates(listOf(z, z, z)).size)
    }
}
