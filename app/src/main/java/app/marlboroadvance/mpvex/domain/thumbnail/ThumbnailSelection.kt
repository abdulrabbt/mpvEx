package app.marlboroadvance.mpvex.domain.thumbnail

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** Bump when the thumbnail frame-selection algorithm changes so cached thumbnails are regenerated. */
internal const val THUMBNAIL_SELECTION_VERSION = 2

private val FIRST_PASS_FRACTIONS = doubleArrayOf(0.10, 0.17, 0.24, 0.31, 0.39, 0.46, 0.53, 0.60)
private val FALLBACK_FRACTIONS = doubleArrayOf(0.65, 0.75, 0.85, 0.90)

internal fun thumbnailCandidateTimes(durationMs: Long): List<Double> =
  candidateTimesFor(durationMs, FIRST_PASS_FRACTIONS)

internal fun thumbnailFallbackTimes(durationMs: Long): List<Double> =
  candidateTimesFor(durationMs, FALLBACK_FRACTIONS)

private fun candidateTimesFor(durationMs: Long, fractions: DoubleArray): List<Double> {
  if (durationMs <= 0L) return emptyList()
  val durationSec = durationMs / 1000.0
  val lastSafe = (durationSec - 0.05).coerceAtLeast(0.0)
  val minPosition = if (durationSec >= 15.0) 1.5 else 0.0
  return fractions.map { fraction ->
    val position = (durationSec * fraction).coerceAtLeast(minPosition).coerceAtMost(lastSafe)
    (position * 1000.0).roundToLong() / 1000.0
  }
    .filter { it > 0.0 || durationSec < 1.0 }
    .distinct()
    .sorted()
}

internal data class FrameStats(
  val meanLuma: Double,
  val contrast: Double,
  val sharpness: Double,
  val entropy: Double,
  val colorfulness: Double,
)

/** Brightness, contrast, Laplacian sharpness, luminance entropy and colourfulness of one frame. */
internal fun analyzeFrame(pixels: IntArray, width: Int, height: Int): FrameStats {
  require(width > 0 && height > 0 && pixels.size >= width * height) { "Invalid frame pixels" }
  val pixelCount = width * height
  val luma = DoubleArray(pixelCount)
  val histogram = IntArray(256)

  var sumLuma = 0.0
  var sumLumaSq = 0.0
  var sumRg = 0.0
  var sumRgSq = 0.0
  var sumYb = 0.0
  var sumYbSq = 0.0

  for (i in 0 until pixelCount) {
    val color = pixels[i]
    val r = (color ushr 16) and 0xFF
    val g = (color ushr 8) and 0xFF
    val b = color and 0xFF
    val y = 0.2126 * r + 0.7152 * g + 0.0722 * b
    luma[i] = y
    sumLuma += y
    sumLumaSq += y * y
    histogram[y.toInt().coerceIn(0, 255)]++
    val rg = r - g
    val yb = (r + g) * 0.5 - b
    sumRg += rg
    sumRgSq += rg * rg
    sumYb += yb
    sumYbSq += yb * yb
  }

  val mean = sumLuma / pixelCount
  val contrast = sqrt((sumLumaSq / pixelCount - mean * mean).coerceAtLeast(0.0))

  var lapSum = 0.0
  var lapSqSum = 0.0
  var lapCount = 0
  for (y in 1 until height - 1) {
    val row = y * width
    for (x in 1 until width - 1) {
      val i = row + x
      val lap = 4.0 * luma[i] - luma[i - 1] - luma[i + 1] - luma[i - width] - luma[i + width]
      lapSum += lap
      lapSqSum += lap * lap
      lapCount++
    }
  }
  val sharpness = if (lapCount > 0) {
    (lapSqSum / lapCount - (lapSum / lapCount) * (lapSum / lapCount)).coerceAtLeast(0.0)
  } else {
    0.0
  }

  var entropy = 0.0
  for (count in histogram) {
    if (count > 0) {
      val p = count.toDouble() / pixelCount
      entropy -= p * ln(p) / ln(2.0)
    }
  }

  val meanRg = sumRg / pixelCount
  val meanYb = sumYb / pixelCount
  val rgStd = sqrt((sumRgSq / pixelCount - meanRg * meanRg).coerceAtLeast(0.0))
  val ybStd = sqrt((sumYbSq / pixelCount - meanYb * meanYb).coerceAtLeast(0.0))
  val colorfulness = sqrt(rgStd * rgStd + ybStd * ybStd) + 0.3 * sqrt(meanRg * meanRg + meanYb * meanYb)

  return FrameStats(mean, contrast, sharpness, entropy, colorfulness)
}

internal fun lumaOf(pixels: IntArray): DoubleArray = DoubleArray(pixels.size) { i ->
  val color = pixels[i]
  val r = (color ushr 16) and 0xFF
  val g = (color ushr 8) and 0xFF
  val b = color and 0xFF
  0.2126 * r + 0.7152 * g + 0.0722 * b
}

internal fun meanAbsLumaDifference(a: DoubleArray, b: DoubleArray): Double {
  val count = minOf(a.size, b.size)
  if (count == 0) return 0.0
  var sum = 0.0
  for (i in 0 until count) sum += abs(a[i] - b[i])
  return sum / count
}

/** Normalized 4x4x4 RGB histogram used to group visually similar candidates. */
internal fun colorHistogram(pixels: IntArray): FloatArray {
  val histogram = FloatArray(64)
  for (color in pixels) {
    val r = ((color ushr 16) and 0xFF) shr 6
    val g = ((color ushr 8) and 0xFF) shr 6
    val b = (color and 0xFF) shr 6
    histogram[(r shl 4) or (g shl 2) or b] += 1f
  }
  for (i in histogram.indices) histogram[i] /= pixels.size.toFloat()
  return histogram
}

internal fun histogramIntersection(a: FloatArray, b: FloatArray): Double {
  val count = minOf(a.size, b.size)
  var sum = 0.0
  for (i in 0 until count) sum += minOf(a[i], b[i])
  return sum
}

internal fun isUsableFrame(stats: FrameStats): Boolean =
  stats.meanLuma in 35.0..220.0 &&
    stats.contrast >= 18.0 &&
    stats.entropy >= 3.0

/** Relative visual-quality score in 0..1; sharpness carries the most weight. */
internal fun aestheticScore(stats: FrameStats): Double {
  val exposure = (1.0 - abs(stats.meanLuma - 128.0) / 128.0).coerceIn(0.0, 1.0)
  val contrast = (stats.contrast / 80.0).coerceIn(0.0, 1.0)
  val sharpness = stats.sharpness / (stats.sharpness + 500.0)
  val entropy = (stats.entropy / 8.0).coerceIn(0.0, 1.0)
  val color = (stats.colorfulness / 80.0).coerceIn(0.0, 1.0)
  return 0.40 * sharpness + 0.20 * contrast + 0.15 * exposure + 0.15 * entropy + 0.10 * color
}

/** Groups visually similar candidates; returns the largest group (ties go to the higher-quality group). */
internal fun largestRepresentativeCluster(
  histograms: List<FloatArray>,
  scores: List<Double>,
  similarityThreshold: Double = 0.65,
): List<Int> {
  require(histograms.size == scores.size)
  val remaining = histograms.indices.toMutableSet()
  var bestCluster: List<Int> = emptyList()
  var bestScore = Double.NEGATIVE_INFINITY
  while (remaining.isNotEmpty()) {
    val seed = remaining.maxByOrNull { scores[it] } ?: break
    val cluster = remaining
      .filter { histogramIntersection(histograms[seed], histograms[it]) >= similarityThreshold }
      .sortedByDescending { scores[it] }
    remaining.removeAll(cluster.toSet())
    val clusterScore = cluster.maxOf { scores[it] }
    if (cluster.size > bestCluster.size || (cluster.size == bestCluster.size && clusterScore > bestScore)) {
      bestCluster = cluster
      bestScore = clusterScore
    }
  }
  return bestCluster
}
