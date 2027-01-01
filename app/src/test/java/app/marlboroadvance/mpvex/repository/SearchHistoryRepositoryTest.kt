package app.marlboroadvance.mpvex.repository

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchHistoryRepositoryTest {
  @Test
  fun trimsAndIgnoresBlankQueries() {
    assertEquals(listOf("avatar"), SearchHistoryRepository.updatedHistory(emptyList(), "  avatar  "))
    assertEquals(listOf("avatar"), SearchHistoryRepository.updatedHistory(listOf("avatar"), "   "))
  }

  @Test
  fun newestQueryComesFirst() {
    assertEquals(
      listOf("matrix", "avatar"),
      SearchHistoryRepository.updatedHistory(listOf("avatar"), "matrix"),
    )
  }

  @Test
  fun duplicateMovesToFrontCaseInsensitivelyAndKeepsLatestCasing() {
    assertEquals(
      listOf("Avatar", "matrix", "inception"),
      SearchHistoryRepository.updatedHistory(listOf("matrix", "avatar", "inception"), "Avatar"),
    )
  }

  @Test
  fun capsAtFiveEntries() {
    val current = listOf("e", "d", "c", "b", "a")
    assertEquals(
      listOf("f", "e", "d", "c", "b"),
      SearchHistoryRepository.updatedHistory(current, "f"),
    )
  }

  @Test
  fun normalizesStoredHistoryFromSettingsImportOrOldVersions() {
    val stored = listOf(" avatar ", "", "Avatar", "matrix", "inception", "dune", "heat", "up")
    assertEquals(
      listOf("avatar", "matrix", "inception", "dune", "heat"),
      SearchHistoryRepository.normalize(stored),
    )
  }

  @Test
  fun duplicateMoveCleansExistingDuplicatesAndBlankEntries() {
    assertEquals(
      listOf("matrix", "avatar", "inception"),
      SearchHistoryRepository.updatedHistory(listOf("", "avatar", "Avatar", " matrix ", "inception"), "matrix"),
    )
  }

  @Test
  fun blankQueryNormalizesExistingEntriesWithoutAddingOne() {
    assertEquals(
      listOf("avatar", "matrix"),
      SearchHistoryRepository.updatedHistory(listOf("avatar", " matrix ", "avatar"), "   "),
    )
  }
}
