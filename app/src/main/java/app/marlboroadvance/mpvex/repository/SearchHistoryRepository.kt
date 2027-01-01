package app.marlboroadvance.mpvex.repository

import app.marlboroadvance.mpvex.preferences.BrowserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Recent video search queries, stored in preferences as a JSON list (newest first).
 *
 * Reads and writes are normalized: whitespace is trimmed, blank entries are dropped,
 * duplicates are removed case-insensitively (first occurrence wins) and the list is
 * capped at [MAX_ENTRIES]. Normalizing on read also sanitizes values that arrived
 * through settings import or from an older app version.
 */
class SearchHistoryRepository(
  private val browserPreferences: BrowserPreferences,
) {
  val history: Flow<List<String>> = browserPreferences.searchHistory.changes().map(::normalize)

  fun current(): List<String> = normalize(browserPreferences.searchHistory.get())

  fun record(rawQuery: String) {
    val query = rawQuery.trim()
    if (query.isEmpty()) return
    val stored = browserPreferences.searchHistory.get()
    val updated = updatedHistory(stored, query)
    if (updated != stored) browserPreferences.searchHistory.set(updated)
  }

  fun clear() {
    browserPreferences.searchHistory.delete()
  }

  companion object {
    internal const val MAX_ENTRIES = 5

    /** Trims, drops blanks, de-duplicates case-insensitively (first wins) and caps at [MAX_ENTRIES]. */
    internal fun normalize(raw: List<String>): List<String> =
      raw.map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }
        .take(MAX_ENTRIES)

    /**
     * Normalized newest-first list with [rawQuery] at the front. Existing duplicates,
     * blanks and over-cap entries are cleaned up; a blank query leaves the list
     * normalized but otherwise unchanged.
     */
    internal fun updatedHistory(current: List<String>, rawQuery: String): List<String> {
      val query = rawQuery.trim()
      if (query.isEmpty()) return normalize(current)
      return normalize(listOf(query) + current)
    }
  }
}
