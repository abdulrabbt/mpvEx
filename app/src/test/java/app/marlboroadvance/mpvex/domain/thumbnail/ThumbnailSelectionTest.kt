package app.marlboroadvance.mpvex.domain.thumbnail

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbnailSelectionTest {
    private fun framePixels(width: Int, height: Int, luminance: (Int) -> Int): IntArray =
        IntArray(width * height) { i ->
            val v = luminance(i).coerceIn(0, 255)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }

    @Test
    fun firstPassUsesEightPositionsBetweenTenAndSixtyPercent() {
        val times = thumbnailCandidateTimes(60_000)
        assertEquals(8, times.size)
        assertEquals(6.0, times.first(), 0.001)
        assertEquals(36.0, times.last(), 0.001)
        assertEquals(times.sorted(), times)
        assertTrue(times.all { it in 0.0..60.0 })
    }

    @Test
    fun fallbackUsesTheLastPartOfTheVideo() {
        val times = thumbnailFallbackTimes(60_000)
        assertEquals(listOf(39.0, 45.0, 51.0, 54.0), times)
    }

    @Test
    fun shortVideosUseFractionsInsteadOfTheOnePointFiveSecondMinimum() {
        val times = thumbnailCandidateTimes(3_000)
        assertEquals(0.3, times.first(), 0.001)
        assertEquals(1.8, times.last(), 0.001)
        assertEquals(times.size, times.distinct().size)
    }

    @Test
    fun invalidDurationHasNoCandidates() {
        assertTrue(thumbnailCandidateTimes(0).isEmpty())
        assertTrue(thumbnailCandidateTimes(-1000).isEmpty())
        assertTrue(thumbnailFallbackTimes(0).isEmpty())
    }

    @Test
    fun flatOrDarkFramesAreNotUsable() {
        val flat = analyzeFrame(framePixels(32, 18) { 128 }, 32, 18)
        assertFalse(isUsableFrame(flat))
        val dark = analyzeFrame(framePixels(32, 18) { 8 }, 32, 18)
        assertFalse(isUsableFrame(dark))
    }

    @Test
    fun texturedMidBrightnessFrameIsUsable() {
        val random = Random(7)
        val pixels = IntArray(64 * 36) {
            val v = random.nextInt(40, 220)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val stats = analyzeFrame(pixels, 64, 36)
        assertTrue(isUsableFrame(stats))
        assertTrue(stats.sharpness > 100.0)
        assertTrue(aestheticScore(stats) > 0.0)
    }

    @Test
    fun sharpFrameScoresHigherThanFlatFrame() {
        val flat = analyzeFrame(framePixels(32, 18) { 128 }, 32, 18)
        val random = Random(11)
        val noisy = analyzeFrame(IntArray(32 * 18) { random.nextInt(255) }, 32, 18)
        assertTrue(aestheticScore(noisy) > aestheticScore(flat))
    }

    @Test
    fun histogramIntersectionGroupsSimilarCandidates() {
        val a = FloatArray(64).also { it[0] = 0.8f; it[1] = 0.2f }
        val b = FloatArray(64).also { it[0] = 0.7f; it[1] = 0.3f }
        val c = FloatArray(64).also { it[2] = 0.9f; it[3] = 0.1f }
        val d = FloatArray(64).also { it[2] = 0.85f; it[3] = 0.15f }
        val cluster = largestRepresentativeCluster(listOf(a, b, c, d), listOf(0.5, 0.8, 0.9, 0.85))
        assertEquals(setOf(2, 3), cluster.toSet())
        assertEquals(1.0, histogramIntersection(a, a), 0.001)
    }

    @Test
    fun meanAbsoluteLumaDifferenceMeasuresMotion() {
        assertEquals(0.0, meanAbsLumaDifference(doubleArrayOf(0.0, 100.0), doubleArrayOf(0.0, 100.0)), 0.001)
        assertEquals(10.0, meanAbsLumaDifference(doubleArrayOf(0.0, 100.0), doubleArrayOf(10.0, 110.0)), 0.001)
    }
}
