package app.marlboroadvance.mpvex.domain.duplicates

/**
 * Pure duplicate-detection logic. Android I/O (listing videos and hashing content)
 * stays in the repository so this can be unit tested without a device.
 */
object DuplicateVideoDetector {
  /**
   * Exact copies must have equal byte length, so only files sharing a size with
   * another file can be duplicates and need hashing.
   */
  fun findCandidates(files: List<DuplicateFile>): List<DuplicateFile> =
    files
      .asSequence()
      .filter { it.size > 0L && it.path.isNotBlank() }
      .distinctBy { it.path }
      .groupBy { it.size }
      .values
      .filter { it.size >= 2 }
      .flatten()
      .toList()

  /** Groups hashed candidates by digest and returns groups with at least two copies. */
  fun sortMatches(matches: List<DuplicateMatch>): List<DuplicateMatch> =
    matches.sortedWith(
      compareByDescending<DuplicateMatch> { it.potentialSavingsBytes }
        .thenBy { it.copies.first().path },
    )

  fun findMatches(
    candidates: List<DuplicateFile>,
    digestsByPath: Map<String, String>,
  ): List<DuplicateMatch> =
    sortMatches(
      candidates
        .asSequence()
        .mapNotNull { candidate -> digestsByPath[candidate.path]?.let { digest -> digest to candidate } }
        .groupBy({ it.first }, { it.second })
        .map { (sha256, copies) -> DuplicateMatch(sha256, copies.sortedBy { it.path }) }
        .filter { it.copies.size >= 2 },
    )
}
