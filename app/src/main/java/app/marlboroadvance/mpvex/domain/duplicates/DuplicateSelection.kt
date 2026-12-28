package app.marlboroadvance.mpvex.domain.duplicates

data class DuplicateSelectionSummary(
  val selectedCount: Int,
  val selectedBytes: Long,
  val canDelete: Boolean,
  val keepRuleViolated: Boolean,
)

/** Selection totals and the rule that at least one copy from each group must remain. */
object DuplicateSelection {
  fun summarize(
    matches: List<DuplicateMatch>,
    selectedPaths: Set<String>,
  ): DuplicateSelectionSummary {
    var selectedCount = 0
    var selectedBytes = 0L
    var keepRuleViolated = false

    for (match in matches) {
      var selectedInGroup = 0
      for (copy in match.copies) {
        if (copy.path in selectedPaths) {
          selectedInGroup++
          selectedCount++
          selectedBytes += copy.size
        }
      }
      if (selectedInGroup == match.copies.size) {
        keepRuleViolated = true
      }
    }

    return DuplicateSelectionSummary(
      selectedCount = selectedCount,
      selectedBytes = selectedBytes,
      canDelete = selectedCount > 0 && !keepRuleViolated,
      keepRuleViolated = keepRuleViolated,
    )
  }
}
