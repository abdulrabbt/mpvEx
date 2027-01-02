package app.marlboroadvance.mpvex.utils.sort

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the precomputed-key natural ordering used for large title-sorted video lists.
 * The key pass must preserve the exact ordering of the original per-comparison comparator.
 */
class NaturalOrderSortTest {
  private val comparator = SortUtils.NaturalOrderComparator.DEFAULT

  private fun assertLess(a: String, b: String) {
    assertTrue("'$a' should sort before '$b'", comparator.compare(a, b) < 0)
    assertTrue("'$a' key should sort before '$b' key", comparator.compareKeys(comparator.sortKey(a), comparator.sortKey(b)) < 0)
  }

  @Test
  fun numbersCompareNumericallyNotLexicographically() {
    assertLess("Episode 2", "Episode 10")
    assertLess("clip 001", "clip 2")
    assertLess("Part 9", "Part 100")
  }

  @Test
  fun caseAndWhitespaceAreIgnored() {
    assertEquals(0, comparator.compare("My  Video", "myvideo"))
    assertEquals(0, comparator.compareKeys(comparator.sortKey("My  Video"), comparator.sortKey("myvideo")))
    assertLess("alpha", "Beta")
  }

  @Test
  fun whitespaceInsideDigitsDoesNotJoinNumberRuns() {
    // The old comparator parses "1" then "0" as separate tokens because of the space.
    // Dropping whitespace from the precomputed key would turn it into 10 and sort it after 9.
    assertLess("A 1 0", "A 9")
    assertEquals("a 1 0", comparator.sortKey("A 1 0"))
  }

  @Test
  fun nonAsciiDigitsAreNormalized() {
    // Arabic-Indic digits must order like their ASCII equivalents.
    assertEquals(0, comparator.compare("مقطع ٢", "مقطع 2"))
    assertLess("مقطع ٢", "مقطع ١٠")
  }

  @Test
  fun precomputedKeysPreserveOrderingAcrossMixedNames() {
    val names = listOf("Zebra", "video 10", "Video 2", "alpha beta", "Alpha 1", "", "file001", "file 1")
    val expected = names.sortedWith { a, b -> comparator.compare(a, b) }
    val keyed = names.sortedWith { a, b ->
      comparator.compareKeys(comparator.sortKey(a), comparator.sortKey(b))
    }
    assertEquals(expected, keyed)
  }
}
