package app.marlboroadvance.mpvex.utils.sort

import app.marlboroadvance.mpvex.domain.browser.FileSystemItem
import app.marlboroadvance.mpvex.domain.media.model.Video
import app.marlboroadvance.mpvex.domain.media.model.VideoFolder
import app.marlboroadvance.mpvex.preferences.FolderSortType
import app.marlboroadvance.mpvex.preferences.SortOrder
import app.marlboroadvance.mpvex.preferences.VideoSortType

object SortUtils {
  /**
   * Sort videos by the specified type and order
   */
  fun sortVideos(
    videos: List<Video>,
    sortType: VideoSortType,
    sortOrder: SortOrder,
  ): List<Video> {
    val sorted =
      when (sortType) {
        VideoSortType.Title -> sortNatural(videos, pathOf = { it.path }, textOf = { it.displayName })
        VideoSortType.Duration -> videos.sortedBy { it.duration }
        VideoSortType.Date -> videos.sortedBy { it.dateModified }
        VideoSortType.Size -> videos.sortedBy { it.size }
      }
    return if (sortOrder.isAscending) sorted else sorted.reversed()
  }

  /**
   * Sort folders by the specified type and order
   */
  fun sortFolders(
    folders: List<VideoFolder>,
    sortType: FolderSortType,
    sortOrder: SortOrder,
  ): List<VideoFolder> {
    val sorted =
      when (sortType) {
        FolderSortType.Title -> sortNatural(folders, pathOf = { it.path }, textOf = { it.name })
        FolderSortType.Date -> folders.sortedBy { it.lastModified }
        FolderSortType.Size -> folders.sortedBy { it.totalSize }
        FolderSortType.VideoCount -> folders.sortedBy { it.videoCount }
      }
    return if (sortOrder.isAscending) sorted else sorted.reversed()
  }

  /**
   * Sort filesystem items (folders and videos) by the specified type and order
   * Folders are always shown first, then videos
   */
  fun sortFileSystemItems(
    items: List<FileSystemItem>,
    sortType: FolderSortType,
    sortOrder: SortOrder,
  ): List<FileSystemItem> {
    // Separate folders and videos
    val folders = items.filterIsInstance<FileSystemItem.Folder>()
    val videos = items.filterIsInstance<FileSystemItem.VideoFile>()

    // Sort folders
    val sortedFolders =
      when (sortType) {
        FolderSortType.Title -> sortNatural(folders, pathOf = { it.path }, textOf = { it.name })
        FolderSortType.Date -> folders.sortedBy { it.lastModified }
        FolderSortType.Size -> folders.sortedBy { it.totalSize }
        FolderSortType.VideoCount -> folders.sortedBy { it.videoCount }
      }

    // Sort videos (by corresponding properties)
    val sortedVideos =
      when (sortType) {
        FolderSortType.Title -> sortNatural(videos, pathOf = { it.path }, textOf = { it.name })
        FolderSortType.Date -> videos.sortedBy { it.lastModified }
        FolderSortType.Size -> videos.sortedBy { it.video.size }
        FolderSortType.VideoCount -> videos.sortedBy { it.video.duration } // Use duration for videos
      }

    // Apply sort order
    val orderedFolders = if (sortOrder.isAscending) sortedFolders else sortedFolders.reversed()
    val orderedVideos = if (sortOrder.isAscending) sortedVideos else sortedVideos.reversed()

    // Return folders first, then videos
    return orderedFolders + orderedVideos
  }

  // Legacy string-based sorting (for backward compatibility)
  @Deprecated(
    "Use enum-based sortVideos instead",
    ReplaceWith(
      "sortVideos(videos, VideoSortType.valueOf(sortType), if (sortOrderAsc) SortOrder.Ascending else SortOrder.Descending)",
    ),
  )
  fun sortVideos(
    videos: List<Video>,
    sortType: String,
    sortOrderAsc: Boolean,
  ): List<Video> {
    val type = VideoSortType.entries.find { it.displayName == sortType } ?: VideoSortType.Title
    val order = if (sortOrderAsc) SortOrder.Ascending else SortOrder.Descending
    return sortVideos(videos, type, order)
  }

  @Deprecated(
    "Use enum-based sortFolders instead",
    ReplaceWith(
      "sortFolders(folders, FolderSortType.valueOf(sortType), if (sortOrderAsc) SortOrder.Ascending else SortOrder.Descending)",
    ),
  )
  fun sortFolders(
    folders: List<VideoFolder>,
    sortType: String,
    sortOrderAsc: Boolean,
  ): List<VideoFolder> {
    val type = FolderSortType.entries.find { it.displayName == sortType } ?: FolderSortType.Title
    val order = if (sortOrderAsc) SortOrder.Ascending else SortOrder.Descending
    return sortFolders(folders, type, order)
  }

  class NaturalOrderComparator(
    private val ignoreCase: Boolean,
    private val shouldSkip: (Char) -> Boolean,
  ) : Comparator<String> {

    companion object {
      val DEFAULT = NaturalOrderComparator(
        ignoreCase = true,
        shouldSkip = { it.isWhitespace() },
      )
    }

    override fun compare(a: String, b: String): Int {
      return compareKeys(sortKey(a), sortKey(b))
    }

    /**
     * Pre-normalizes a display name for repeated comparisons: digits mapped to ASCII,
     * case folded, and the result can then be reused across comparisons. Ignored characters
     * stay in the key because whitespace between digits must break a number run; [compareKeys]
     * still skips them at the same points as [compare].
     */
    fun sortKey(text: String): String {
      val normalized = normalizeDigits(text)
      val out = StringBuilder(normalized.length)
      for (c in normalized) {
        out.append(if (ignoreCase) c.lowercaseChar() else c)
      }
      return out.toString()
    }

    /** Compares strings already produced by [sortKey]. */
    fun compareKeys(aText: String, bText: String): Int {
      var ia = 0
      var ib = 0

      while (true) {
        // Skip ignored characters at token boundaries, exactly as the original comparator did.
        while (ia < aText.length && shouldSkip(aText[ia])) ia++
        while (ib < bText.length && shouldSkip(bText[ib])) ib++

        // One or both strings ended => shorter string is smaller
        if (ia >= aText.length || ib >= bText.length) {
          return when {
            ia >= aText.length && ib >= bText.length -> 0
            ia >= aText.length -> -1
            else -> 1
          }
        }

        val numA = parseNumber(aText, ia)
        val numB = parseNumber(bText, ib)

        when {
          numA != null && numB != null -> {
            // Both numeric
            val cmp = compareNumberStrings(numA.digits, numB.digits)
            if (cmp != 0) return cmp
            // Numbers equal => advance past them and continue
            ia = numA.exclusiveEndIndex
            ib = numB.exclusiveEndIndex
          }
          else -> {
            // Compare single character
            val ca = aText[ia]
            val cb = bText[ib]
            val cmp = ca.compareTo(cb)
            if (cmp != 0) return cmp
            ia++
            ib++
          }
        }
      }
    }

    private data class ParsedNumber(val digits: String, val exclusiveEndIndex: Int)

    private fun parseNumber(s: String, start: Int): ParsedNumber? {
      var i = start

      while (i < s.length && s[i] in '0'..'9') i++
      if (i == start) return null

      // Compare arbitrary-length runs as numbers by length then lexicographically.
      var first = start
      while (first < i - 1 && s[first] == '0') first++
      return ParsedNumber(s.substring(first, i), i)
    }

    private fun compareNumberStrings(a: String, b: String): Int =
      when {
        a.length != b.length -> a.length.compareTo(b.length)
        else -> a.compareTo(b)
      }

    private fun normalizeDigits(s: String): String {
      var normalized: StringBuilder? = null
      for (i in s.indices) {
        val c = s[i]
        if (c in '0'..'9') continue
        val digit = Character.digit(c, 10)
        if (digit < 0) continue
        if (normalized == null) normalized = StringBuilder(s)
        normalized.setCharAt(i, ('0' + digit))
      }
      return normalized?.toString() ?: s
    }
  }
}

/**
 * Title sort with precomputed natural-order keys. [pathOf] must be unique per item; the cache
 * hash map guarantees each display name is normalized once instead of once per comparison.
 */
private fun <T> sortNatural(
  items: List<T>,
  pathOf: (T) -> String,
  textOf: (T) -> String,
): List<T> {
  if (items.size < 2) return items
  val comparator = SortUtils.NaturalOrderComparator.DEFAULT
  val keys = HashMap<String, String>(items.size)
  for (item in items) {
    keys[pathOf(item)] = comparator.sortKey(textOf(item))
  }
  return items.sortedWith { a, b ->
    comparator.compareKeys(keys.getValue(pathOf(a)), keys.getValue(pathOf(b)))
  }
}
