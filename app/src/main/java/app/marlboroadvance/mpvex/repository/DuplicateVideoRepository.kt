package app.marlboroadvance.mpvex.repository

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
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
   * Revalidates the selected groups by re-resolving each copy's current file/MediaStore row
   * immediately before removal. Only copies belonging to touched groups are checked, avoiding
   * a full library rescan. Returns fresh [Video] objects only when every copy in each selected
   * group still has the same path, metadata, and valid fingerprint, and at least one unselected
   * copy still remains.
   */
  suspend fun prepareDeletion(
    selectedPaths: Set<String>,
    matches: List<DuplicateMatch>,
    videosByPath: Map<String, Video>,
  ): DuplicateDeletionPreparation =
    withContext(Dispatchers.IO) {
      val relatedCopies =
        matches
          .filter { match -> match.copies.any { it.path in selectedPaths } }
          .flatMap { it.copies }
      val freshCopiesByPath = mutableMapOf<String, FreshCopy>()
      for (copy in relatedCopies) {
        val video = videosByPath[copy.path] ?: continue
        val fresh =
          try {
            freshCopyForDeletion(video)
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            Log.w(TAG, "Could not verify ${copy.path}", e)
            null
          }
        if (fresh != null) freshCopiesByPath[copy.path] = fresh
      }
      val freshFilesByPath =
        freshCopiesByPath.mapValues { (path, fresh) ->
          DuplicateFile(path = path, size = fresh.size, dateModified = fresh.dateModified)
        }
      val cached = fingerprintDao.getAll().associateBy { it.path }
      val verifiedFiles =
        freshCopiesByPath
          .filter { entry -> cached[entry.key]?.isValidFor(entry.value.video) == true }
          .mapValues { entry ->
            DuplicateFile(path = entry.key, size = entry.value.size, dateModified = entry.value.dateModified)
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
          DuplicateDeletionPreparation.Ready(
            validation.selectedPaths.mapNotNull { freshCopiesByPath[it]?.video },
          )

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

  private data class FreshCopy(
    val video: Video,
    val size: Long,
    val dateModified: Long,
  )

  private data class FreshRow(
    val data: String?,
    val size: Long,
    val dateModified: Long,
    val id: Long,
    val volumeName: String?,
  )

  /**
   * Re-reads a copy's current metadata immediately before removal. For content URIs this
   * re-resolves the MediaStore row, requires its DATA to still match the scanned path, opens
   * the content to reject stale provider rows, and returns a volume-specific URI for system
   * Trash. For file URIs it stats the file directly.
   */
  private fun freshCopyForDeletion(video: Video): FreshCopy? {
    if (video.uri.scheme != "content") {
      val file = File(video.path)
      if (!file.exists()) return null
      val size = file.length()
      val modified = file.lastModified() / 1000L
      return FreshCopy(video.copy(size = size, dateModified = modified), size, modified)
    }

    val projection =
      buildList {
        add(MediaStore.Video.Media.DATA)
        add(MediaStore.Video.Media.SIZE)
        add(MediaStore.Video.Media.DATE_MODIFIED)
        add(MediaStore.Video.Media._ID)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          add(MediaStore.Video.Media.VOLUME_NAME)
        }
      }.toTypedArray()
    val row =
      context.contentResolver.query(video.uri, projection, null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        FreshRow(
          data = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATA)),
          size = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)),
          dateModified = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)),
          id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)),
          volumeName =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
              cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Video.Media.VOLUME_NAME))
            } else {
              null
            },
        )
      } ?: return null
    if (row.data != video.path) {
      Log.w(TAG, "Path changed since scan: ${video.path} -> ${row.data}")
      return null
    }

    val descriptor = context.contentResolver.openAssetFileDescriptor(video.uri, "r") ?: return null
    val actualSize =
      descriptor.use { afd ->
        val length = afd.length
        if (length >= 0L) length else afd.parcelFileDescriptor.statSize
      }
    if (actualSize < 0L || actualSize != row.size) return null

    val freshUri =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        contentUriForVolume(row.volumeName, row.id) ?: video.uri
      } else {
        video.uri
      }
    return FreshCopy(
      video = video.copy(uri = freshUri, size = row.size, dateModified = row.dateModified),
      size = row.size,
      dateModified = row.dateModified,
    )
  }

  @RequiresApi(Build.VERSION_CODES.R)
  private fun contentUriForVolume(volumeName: String?, id: Long): Uri? =
    volumeName?.takeIf { it.isNotBlank() }?.let { MediaStore.Video.Media.getContentUri(it, id) }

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
