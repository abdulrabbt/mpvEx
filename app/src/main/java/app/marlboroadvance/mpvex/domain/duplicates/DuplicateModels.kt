package app.marlboroadvance.mpvex.domain.duplicates

/** A local video candidate for exact-duplicate detection. */
data class DuplicateFile(
  val path: String,
  val size: Long,
  val dateModified: Long,
)

/** A group of two or more byte-identical video files. */
data class DuplicateMatch(
  val sha256: String,
  val copies: List<DuplicateFile>,
) {
  val sizeBytes: Long get() = copies.first().size

  /** Space freed if every copy except one is removed. */
  val potentialSavingsBytes: Long
    get() = if (copies.size < 2) 0L else copies.sumOf { it.size } - copies.maxOf { it.size }
}
