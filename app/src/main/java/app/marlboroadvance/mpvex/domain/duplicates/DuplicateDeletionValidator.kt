package app.marlboroadvance.mpvex.domain.duplicates

sealed interface DuplicateDeletionValidation {
  data class Valid(val selectedPaths: List<String>) : DuplicateDeletionValidation

  data object Stale : DuplicateDeletionValidation

  data object KeepAtLeastOne : DuplicateDeletionValidation

  data object NoSelection : DuplicateDeletionValidation
}

/**
 * Safety check run immediately before deleting copies from a previously scanned group.
 *
 * Every copy in a selected group must still exist, be unchanged since the scan, and have
 * a valid cached fingerprint. At least one unselected copy must remain in the group.
 */
object DuplicateDeletionValidator {
  fun validate(
    matches: List<DuplicateMatch>,
    selectedPaths: Set<String>,
    freshFiles: Map<String, DuplicateFile>,
    verifiedFiles: Map<String, DuplicateFile>,
  ): DuplicateDeletionValidation {
    if (selectedPaths.isEmpty()) return DuplicateDeletionValidation.NoSelection

    val selectedInMatches = LinkedHashSet<String>()
    for (match in matches) {
      val selectedInGroup = match.copies.filter { it.path in selectedPaths }
      if (selectedInGroup.isEmpty()) continue

      for (scannedCopy in match.copies) {
        val fresh = freshFiles[scannedCopy.path] ?: return DuplicateDeletionValidation.Stale
        val verified = verifiedFiles[scannedCopy.path] ?: return DuplicateDeletionValidation.Stale
        val unchangedSinceScan =
          fresh.size == scannedCopy.size && fresh.dateModified == scannedCopy.dateModified
        val fingerprintStillValid =
          verified.size == fresh.size && verified.dateModified == fresh.dateModified
        if (!unchangedSinceScan || !fingerprintStillValid) return DuplicateDeletionValidation.Stale
      }

      if (match.copies.none { it.path !in selectedPaths }) {
        return DuplicateDeletionValidation.KeepAtLeastOne
      }
      selectedInGroup.forEach { selectedInMatches += it.path }
    }

    if (selectedInMatches != selectedPaths) return DuplicateDeletionValidation.Stale
    return DuplicateDeletionValidation.Valid(selectedInMatches.toList())
  }
}
