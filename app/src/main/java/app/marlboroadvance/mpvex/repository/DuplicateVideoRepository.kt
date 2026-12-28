package app.marlboroadvance.mpvex.repository

import android.content.Context
import android.provider.MediaStore
import android.util.Log
import app.marlboroadvance.mpvex.database.dao.VideoFingerprintDao
import app.marlboroadvance.mpvex.database.entities.VideoFingerprintEntity
import app.marlboroadvance.mpvex.domain.duplicates.DuplicateDeletionValidation
import app.marlboroadvance.mpvex.domain.duplicates.DuplicateDeletionValidator
import app.marlboroadvance.mpvex.domain.duplicates.DuplicateFile
import app.marlboroadvance.mpvex.domain.duplicates.DuplicateMatch
import app.marlboroadvance.mpvex.domain.duplicates.DuplicateVideoDetector
import app.marlboroadvance.mpvex.domain.duplicates.VideoContentHasher
import app.marlboroadvance.mpvex.domain.media.model.Video
import app.marlboroadvance.mpvex.preferences.FoldersPreferences
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DuplicateLibrary(
  val videosByPath: Map<String, Video>,
  val matches: List<DuplicateMatch>,
  val skippedCount: Int = 0,
)

data class DuplicateScanProgress(
  val processed: Int,
  val total: Int,
  val currentName: String?,
)

sealed interface DuplicateDeletionPreparation {
  data class Ready(val videos: List<Video>) : DuplicateDeletionPreparation

  data class NeedsRefresh(val message: String) : DuplicateDeletionPreparation
}

/**
 * Finds exact duplicate videos using cached full-file SHA-256 digests.
 * Only files sharing a byte size with another file are ever hashed.
 */
class DuplicateVideoRepository(
  private val context: Context,
  private val fingerprintDao: VideoFingerprintDao,
  private val foldersPreferences: FoldersPreferences,
) {
  /**
   * Returns cached duplicate groups without hashing anything.
   * Returns null when some candidate files still need a scan, so the UI can offer one.
   */
  suspend fun loadCachedLibrary(): DuplicateLibrary? =
    withContext(Dispatchers.IO) {
      val videosByPath = loadVideos().associateBy { it.path }
      if (videosByPath.isEmpty()) return@withContext null
      val candidates = findCandidates(videosByPath.values)
      val cached = fingerprintDao.getAll().associateBy { it.path }
      val digests = buildMap {
        for (candidate in candidates) {
          val video = videosByPath[candidate.path] ?: continue
          val entry = cached[candidate.path] ?: continue
          if (entry.isValidFor(video)) put(candidate.path, entry.sha256)
        }
      }
      if (digests.size != candidates.size) return@withContext null

      DuplicateLibrary(
        videosByPath = videosByPath,
        matches = DuplicateVideoDetector.findMatches(candidates, digests),
      )
    }

  /**
   * Scans the current local library, reusing valid cached digests and hashing
   * only missing or changed candidates. Completed digests are saved immediately.
   */
  suspend fun scan(onProgress: (DuplicateScanProgress) -> Unit): DuplicateLibrary =
    withContext(Dispatchers.IO) {
      onProgress(DuplicateScanProgress(processed = 0, total = 0, currentName = null))
      val videosByPath = loadVideos().associateBy { it.path }
      val candidates = findCandidates(videosByPath.values)
      val cached = fingerprintDao.getAll().associateBy { it.path }

      if (candidates.isEmpty()) {
        deleteFingerprints(cached.keys.filterNot { it in videosByPath })
        return@withContext DuplicateLibrary(videosByPath, emptyList())
      }

      val digests = ConcurrentHashMap<String, String>()
      for (candidate in candidates) {
        val video = videosByPath[candidate.path] ?: continue
        cached[candidate.path]?.takeIf { it.isValidFor(video) }?.let { digests[candidate.path] = it.sha256 }
      }

      val missing = candidates.filter { !digests.containsKey(it.path) }
      if (missing.isNotEmpty()) {
        onProgress(DuplicateScanProgress(0, missing.size, null))
      }
      val skippedCount = hashMissing(missing, videosByPath, digests, onProgress)
      deleteFingerprints(cached.keys.filterNot { it in videosByPath })

      DuplicateLibrary(
        videosByPath = videosByPath,
        matches = DuplicateVideoDetector.findMatches(candidates, digests.toMap()),
        skippedCount = skippedCount,
      )
    }

  suspend fun removeFingerprints(paths: Collection<String>) =
    withContext(Dispatchers.IO) {
      deleteFingerprints(paths)
    }

  /**
   * Revalidates the selected copies against the current library and fingerprint cache
   * immediately before deletion. Returns fresh [Video] objects only when every copy in
   * each selected group is unchanged and at least one unselected copy still remains.
   */
  suspend fun prepareDeletion(
    selectedPaths: Set<String>,
    matches: List<DuplicateMatch>,
  ): DuplicateDeletionPreparation =
    withContext(Dispatchers.IO) {
      val freshVideosByPath = loadVideos().associateBy { it.path }
      val freshFilesByPath =
        freshVideosByPath.mapValues { (_, video) ->
          DuplicateFile(path = video.path, size = video.size, dateModified = video.dateModified)
        }
      val cached = fingerprintDao.getAll().associateBy { it.path }
      val verifiedFiles =
        freshFilesByPath.filterValues { file ->
          cached[file.path]?.isValidFor(freshVideosByPath.getValue(file.path)) == true
        }

      when (
        val validation =
          DuplicateDeletionValidator.validate(
            matches = matches,
            selectedPaths = selectedPaths,
            freshFiles = freshFilesByPath,
            verifiedFiles = verifiedFiles,
          )
      ) {
        is DuplicateDeletionValidation.Valid ->
          DuplicateDeletionPreparation.Ready(validation.selectedPaths.mapNotNull { freshVideosByPath[it] })

        DuplicateDeletionValidation.Stale ->
          DuplicateDeletionPreparation.NeedsRefresh("Files changed since the scan. Refreshing…")

        DuplicateDeletionValidation.KeepAtLeastOne ->
          DuplicateDeletionPreparation.NeedsRefresh("Keep at least one copy per group. Refreshing…")

        DuplicateDeletionValidation.NoSelection ->
          DuplicateDeletionPreparation.NeedsRefresh("Select copies to remove.")
      }
    }

  private suspend fun hashMissing(
    missing: List<DuplicateFile>,
    videosByPath: Map<String, Video>,
    digests: ConcurrentHashMap<String, String>,
    onProgress: (DuplicateScanProgress) -> Unit,
  ): Int =
    coroutineScope {
      val nextIndex = AtomicInteger(0)
      val skipped = AtomicInteger(0)
      val progressLock = Any()
      var completed = 0
      val total = missing.size
      val workerCount = minOf(HASH_WORKERS, total)

      repeat(workerCount) {
        launch(Dispatchers.IO) {
          while (isActive) {
            val index = nextIndex.getAndIncrement()
            if (index >= total) break
            val candidate = missing[index]
            val video = videosByPath[candidate.path]
            val digest = video?.let { hashVideo(it) }

            if (video == null || digest == null) {
              skipped.incrementAndGet()
            } else {
              digests[candidate.path] = digest
              fingerprintDao.upsert(
                VideoFingerprintEntity(
                  path = candidate.path,
                  size = video.size,
                  dateModified = video.dateModified,
                  sha256 = digest,
                  algorithmVersion = ALGORITHM_VERSION,
                  computedAt = System.currentTimeMillis(),
                ),
              )
            }

            synchronized(progressLock) {
              completed++
              onProgress(
                DuplicateScanProgress(
                  processed = completed,
                  total = total,
                  currentName = video?.displayName,
                ),
              )
            }
          }
        }
      }

      skipped.get()
    }

  private suspend fun hashVideo(video: Video): String? =
    try {
      val input = context.contentResolver.openInputStream(video.uri) ?: return null
      val contentDigest = input.use { VideoContentHasher.sha256(it) }
      val readComplete = contentDigest.byteCount == video.size
      val currentStat = if (readComplete) currentStat(video) else null
      val unchanged =
        currentStat != null &&
          currentStat.first == video.size &&
          currentStat.second == video.dateModified
      if (!readComplete || !unchanged) {
        Log.w(TAG, "Skipping ${video.path}: file changed while reading")
        null
      } else {
        contentDigest.sha256
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Could not hash ${video.path}", e)
      null
    }

  /** Fresh metadata for a video, used to ensure a digest was computed from unchanged content. */
  private fun currentStat(video: Video): Pair<Long, Long>? {
    if (video.uri.scheme == "content") {
      return context.contentResolver
        .query(
          video.uri,
          arrayOf(MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DATE_MODIFIED),
          null,
          null,
          null,
        )
        ?.use { cursor ->
          if (cursor.moveToFirst()) cursor.getLong(0) to cursor.getLong(1) else null
        }
    }
    val file = File(video.path)
    return if (file.exists()) file.length() to (file.lastModified() / 1000L) else null
  }

  private suspend fun loadVideos(): List<Video> {
    val blacklist = foldersPreferences.blacklistedFolders.get()
    return MediaFileRepository
      .getAllVideosStrict(context)
      .asSequence()
      .filter { it.path.isNotBlank() && it.bucketId !in blacklist }
      .distinctBy { it.path }
      .toList()
  }

  private fun findCandidates(videos: Collection<Video>): List<DuplicateFile> =
    DuplicateVideoDetector.findCandidates(
      videos.map { DuplicateFile(path = it.path, size = it.size, dateModified = it.dateModified) },
    )

  private suspend fun deleteFingerprints(paths: Collection<String>) {
    if (paths.isEmpty()) return
    paths.toList().chunked(SQLITE_BIND_LIMIT).forEach { fingerprintDao.deleteByPaths(it) }
  }

  private fun VideoFingerprintEntity.isValidFor(video: Video): Boolean =
    size == video.size &&
      dateModified == video.dateModified &&
      algorithmVersion == ALGORITHM_VERSION

  private companion object {
    const val TAG = "DuplicateVideoRepository"
    const val ALGORITHM_VERSION = 1
    const val HASH_WORKERS = 2
    const val SQLITE_BIND_LIMIT = 500
  }
}
