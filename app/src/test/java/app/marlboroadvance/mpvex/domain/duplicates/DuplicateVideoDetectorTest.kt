package app.marlboroadvance.mpvex.domain.duplicates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicateVideoDetectorTest {
  @Test
  fun findCandidatesKeepsOnlyFilesThatShareASize() {
    val files =
      listOf(
        file("a", 10),
        file("b", 20),
        file("c", 10),
        file("d", 20),
        file("e", 20),
        file("unique", 30),
        file("zero1", 0),
        file("zero2", 0),
      )

    val candidates = DuplicateVideoDetector.findCandidates(files)

    assertEquals(setOf("a", "b", "c", "d", "e"), candidates.map { it.path }.toSet())
  }

  @Test
  fun findMatchesGroupsOnlyMatchingDigests() {
    val files = listOf(file("a", 10), file("b", 10), file("c", 10), file("d", 10))
    val matches =
      DuplicateVideoDetector.findMatches(
        candidates = files,
        digestsByPath = mapOf("a" to "same", "b" to "same", "c" to "other"),
      )

    assertEquals(1, matches.size)
    assertEquals("same", matches.single().sha256)
    assertEquals(listOf("a", "b"), matches.single().copies.map { it.path })
  }

  @Test
  fun findMatchesSortsLargestSavingsFirst() {
    val files =
      listOf(
        file("a1", 100), file("a2", 100), file("a3", 100),
        file("b1", 300), file("b2", 300),
      )
    val matches =
      DuplicateVideoDetector.findMatches(
        candidates = files,
        digestsByPath = mapOf(
          "a1" to "a", "a2" to "a", "a3" to "a",
          "b1" to "b", "b2" to "b",
        ),
      )

    assertEquals(listOf("b", "a"), matches.map { it.sha256 })
    assertEquals(200L, matches[1].potentialSavingsBytes)
    assertEquals(300L, matches[0].potentialSavingsBytes)
  }

  @Test
  fun matchesRequireAtLeastTwoCopies() {
    val files = listOf(file("a", 10), file("b", 10))
    val matches =
      DuplicateVideoDetector.findMatches(
        candidates = files,
        digestsByPath = mapOf("a" to "first", "b" to "second"),
      )

    assertTrue(matches.isEmpty())
  }

  @Test
  fun sortMatchesReordersAfterASelectedCopyIsRemoved() {
    val original =
      DuplicateVideoDetector.findMatches(
        candidates =
          listOf(
            file("a1", 100), file("a2", 100), file("a3", 100), file("a4", 100),
            file("b1", 150), file("b2", 150),
          ),
        digestsByPath = mapOf(
          "a1" to "a", "a2" to "a", "a3" to "a", "a4" to "a",
          "b1" to "b", "b2" to "b",
        ),
      )
    assertEquals(listOf("a", "b"), original.map { it.sha256 })

    val shrunk =
      original.mapNotNull { match ->
        val remaining = match.copies.filterNot { it.path == "a1" || it.path == "a2" }
        if (remaining.size >= 2) match.copy(copies = remaining) else null
      }
    val sorted = DuplicateVideoDetector.sortMatches(shrunk)

    assertEquals(listOf("b", "a"), sorted.map { it.sha256 })
  }

  @Test
  fun selectionAllowsRemovingOneOfThreeButNotAllThree() {
    val matches = threeAndTwoCopyMatches()

    val oneOfThree = DuplicateSelection.summarize(matches, setOf("a3"))
    assertEquals(1, oneOfThree.selectedCount)
    assertEquals(100L, oneOfThree.selectedBytes)
    assertTrue(oneOfThree.canDelete)
    assertFalse(oneOfThree.keepRuleViolated)

    val allOfThree = DuplicateSelection.summarize(matches, setOf("a1", "a2", "a3"))
    assertEquals(3, allOfThree.selectedCount)
    assertEquals(300L, allOfThree.selectedBytes)
    assertTrue(allOfThree.keepRuleViolated)
    assertFalse(allOfThree.canDelete)
  }

  @Test
  fun selectionRequiresAtLeastOneCheckedCopy() {
    val matches = threeAndTwoCopyMatches()

    val empty = DuplicateSelection.summarize(matches, emptySet())
    assertEquals(0, empty.selectedCount)
    assertEquals(0L, empty.selectedBytes)
    assertFalse(empty.canDelete)
    assertFalse(empty.keepRuleViolated)
  }

  @Test
  fun selectionSumsAcrossGroupsAndIgnoresUnknownPaths() {
    val matches = threeAndTwoCopyMatches()

    val summary = DuplicateSelection.summarize(matches, setOf("a1", "b2", "not-a-copy"))
    assertEquals(2, summary.selectedCount)
    assertEquals(300L, summary.selectedBytes)
    assertTrue(summary.canDelete)
  }

  private fun threeAndTwoCopyMatches(): List<DuplicateMatch> =
    DuplicateVideoDetector.findMatches(
      candidates =
        listOf(
          file("a1", 100), file("a2", 100), file("a3", 100),
          file("b1", 200), file("b2", 200),
        ),
      digestsByPath = mapOf(
        "a1" to "a", "a2" to "a", "a3" to "a",
        "b1" to "b", "b2" to "b",
      ),
    )

  private fun file(path: String, size: Long): DuplicateFile =
    DuplicateFile(path = path, size = size, dateModified = 1L)
}
