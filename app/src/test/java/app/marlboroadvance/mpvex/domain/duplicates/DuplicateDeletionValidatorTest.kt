package app.marlboroadvance.mpvex.domain.duplicates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicateDeletionValidatorTest {
  private val a1 = DuplicateFile("a1", 100, 10)
  private val a2 = DuplicateFile("a2", 100, 10)
  private val a3 = DuplicateFile("a3", 100, 10)
  private val match = DuplicateMatch("digest-a", listOf(a1, a2, a3))
  private val fresh = listOf(a1, a2, a3).associateBy { it.path }
  private val verified = fresh

  @Test
  fun acceptsUnchangedGroupWhenOneUnselectedCopyRemains() {
    val result =
      DuplicateDeletionValidator.validate(
        matches = listOf(match),
        selectedPaths = setOf("a3"),
        freshFiles = fresh,
        verifiedFiles = verified,
      )

    assertEquals(DuplicateDeletionValidation.Valid(listOf("a3")), result)
  }

  @Test
  fun rejectsWhenACopyWasRemovedExternally() {
    val result =
      DuplicateDeletionValidator.validate(
        matches = listOf(match),
        selectedPaths = setOf("a3"),
        freshFiles = mapOf("a1" to a1, "a3" to a3),
        verifiedFiles = mapOf("a1" to a1, "a3" to a3),
      )

    assertEquals(DuplicateDeletionValidation.Stale, result)
  }

  @Test
  fun rejectsWhenACopyChangedSinceScan() {
    val changed = a1.copy(dateModified = 11)
    val result =
      DuplicateDeletionValidator.validate(
        matches = listOf(match),
        selectedPaths = setOf("a3"),
        freshFiles = mapOf("a1" to changed, "a2" to a2, "a3" to a3),
        verifiedFiles = fresh,
      )

    assertEquals(DuplicateDeletionValidation.Stale, result)
  }

  @Test
  fun rejectsWhenFingerprintCacheIsIncomplete() {
    val result =
      DuplicateDeletionValidator.validate(
        matches = listOf(match),
        selectedPaths = setOf("a3"),
        freshFiles = fresh,
        verifiedFiles = mapOf("a1" to a1, "a3" to a3),
      )

    assertEquals(DuplicateDeletionValidation.Stale, result)
  }

  @Test
  fun rejectsSelectingEveryCopyInAGroup() {
    val result =
      DuplicateDeletionValidator.validate(
        matches = listOf(match),
        selectedPaths = setOf("a1", "a2", "a3"),
        freshFiles = fresh,
        verifiedFiles = verified,
      )

    assertEquals(DuplicateDeletionValidation.KeepAtLeastOne, result)
  }

  @Test
  fun rejectsSelectionOutsideCurrentGroupsOrEmptySelection() {
    val unknown =
      DuplicateDeletionValidator.validate(
        matches = listOf(match),
        selectedPaths = setOf("missing"),
        freshFiles = fresh,
        verifiedFiles = verified,
      )
    val empty =
      DuplicateDeletionValidator.validate(
        matches = listOf(match),
        selectedPaths = emptySet(),
        freshFiles = fresh,
        verifiedFiles = verified,
      )

    assertEquals(DuplicateDeletionValidation.Stale, unknown)
    assertEquals(DuplicateDeletionValidation.NoSelection, empty)
  }

  @Test
  fun ignoresUnrelatedGroupsWhenTheyAreStale() {
    val unrelated = DuplicateMatch("digest-b", listOf(DuplicateFile("b1", 200, 1), DuplicateFile("b2", 200, 1)))
    val result =
      DuplicateDeletionValidator.validate(
        matches = listOf(match, unrelated),
        selectedPaths = setOf("a3"),
        freshFiles = fresh,
        verifiedFiles = verified,
      )

    assertTrue(result is DuplicateDeletionValidation.Valid)
  }
}
