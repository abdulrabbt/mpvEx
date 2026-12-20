package app.marlboroadvance.mpvex.domain.thumbnail

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import app.marlboroadvance.mpvex.domain.media.model.Video
import app.marlboroadvance.mpvex.utils.media.MediaInfoOps
import `is`.xyz.mpv.FastThumbnails
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

class ThumbnailRepository(
  private val context: Context,
) {
  private val diskCacheDimension = 1024
  private val diskJpegQuality = 85
  private val thumbnailSampleDimension = 256
  private val memoryCache: LruCache<String, Bitmap>
  private val diskDir: File = File(context.filesDir, "thumbnails").apply { mkdirs() }
  private val ongoingOperations = ConcurrentHashMap<String, Deferred<Bitmap?>>()

  private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val maxconcurrentfolders = 3

  private data class FolderState(
    val signature: String,
    @Volatile var nextIndex: Int = 0,
  )

  private val folderStates = ConcurrentHashMap<String, FolderState>()
  private val folderJobs = ConcurrentHashMap<String, Job>()
  
  private val _thumbnailReadyKeys =
    MutableSharedFlow<String>(
      extraBufferCapacity = 256,
    )
  val thumbnailReadyKeys: SharedFlow<String> = _thumbnailReadyKeys.asSharedFlow()

  init {
    val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
    val cacheSizeKb = maxMemoryKb / 6
    memoryCache =
      object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(
          key: String,
          value: Bitmap,
        ): Int = value.byteCount / 1024
      }

    val cachePrefs = context.getSharedPreferences("thumbnail_cache", Context.MODE_PRIVATE)
    if (cachePrefs.getInt("selection_version", 0) != THUMBNAIL_SELECTION_VERSION) {
      clearThumbnailCache()
      cachePrefs.edit().putInt("selection_version", THUMBNAIL_SELECTION_VERSION).apply()
    }
  }

  suspend fun getThumbnail(
    video: Video,
    widthPx: Int,
    heightPx: Int,
  ): Bitmap? =
    withContext(Dispatchers.IO) {
      val key = thumbnailKey(video, widthPx, heightPx)

      if (isNetworkUrl(video.path)) {
        return@withContext null
      }

      memoryCache.get(key)?.let { return@withContext it }

      ongoingOperations[key]?.let {
        return@withContext it.await()
      }

      val deferred =
        async {
          try {
            loadFromDisk(video, widthPx)?.let { thumbnail ->
              memoryCache.put(key, thumbnail)
              _thumbnailReadyKeys.tryEmit(key)
              return@async thumbnail
            }

            if (isNetworkUrl(video.path)) {
              return@async null
            }

            // MediaStore is Android's shared, cached representative thumbnail (the same source many
            // gallery apps show). Prefer it; fall back to the scored frame picker when it is absent.
            val thumbnail = generateWithMediaStore(video, diskCacheDimension)
              ?: generateWithFastThumbnails(video, diskCacheDimension)

            if (thumbnail == null) {
              return@async null
            }

            memoryCache.put(key, thumbnail)
            _thumbnailReadyKeys.tryEmit(key)
            writeToDisk(video, thumbnail)

            thumbnail
          } finally {
            ongoingOperations.remove(key)
          }
        }

      ongoingOperations[key] = deferred
      return@withContext deferred.await()
    }

  suspend fun getCachedThumbnail(
    video: Video,
    widthPx: Int,
    heightPx: Int,
  ): Bitmap? =
    withContext(Dispatchers.IO) {
      if (isNetworkUrl(video.path)) {
        return@withContext null
      }
      
      val key = thumbnailKey(video, widthPx, heightPx)
      synchronized(memoryCache) { memoryCache.get(key) }?.let { return@withContext it }
      loadFromDisk(video, widthPx)?.let { thumbnail ->
        synchronized(memoryCache) { memoryCache.put(key, thumbnail) }
        return@withContext thumbnail
      }
      null
    }

  fun getThumbnailFromMemory(
    video: Video,
    widthPx: Int,
    heightPx: Int,
  ): Bitmap? {
    if (isNetworkUrl(video.path)) {
      return null
    }
    
    val key = thumbnailKey(video, widthPx, heightPx)
    return synchronized(memoryCache) { memoryCache.get(key) }
  }

  fun clearThumbnailCache() {
    folderJobs.values.forEach { it.cancel() }
    folderJobs.clear()
    folderStates.clear()
    ongoingOperations.clear()

    synchronized(memoryCache) {
      memoryCache.evictAll()
    }

    runCatching {
      if (diskDir.exists()) {
        diskDir.listFiles()?.forEach { it.delete() }
      }
    }
  }

  fun startFolderThumbnailGeneration(
    folderId: String,
    videos: List<Video>,
    widthPx: Int,
    heightPx: Int,
  ) {
    if (videos.isEmpty()) return
    
    folderJobs.remove(folderId)?.cancel()
    folderJobs[folderId] =
      repositoryScope.launch(Dispatchers.Default) {
        val filteredVideos = videos.filterNot { isNetworkUrl(it.path) }

        if (filteredVideos.isEmpty() || !isActive) return@launch

        folderJobs.entries.removeAll { !it.value.isActive }

        if (folderJobs.size >= maxconcurrentfolders && !folderJobs.containsKey(folderId)) {
          folderJobs.entries.firstOrNull()?.let { (oldestId, job) ->
            job.cancel()
            folderJobs.remove(oldestId)
            folderStates.remove(oldestId)
          }
        }

        val signature = folderSignature(filteredVideos, widthPx, heightPx)
        val state =
          folderStates.compute(folderId) { _, existing ->
            if (existing == null || existing.signature != signature) {
              FolderState(signature = signature, nextIndex = 0)
            } else {
              existing
            }
          }!!

        var i = state.nextIndex
        while (i < filteredVideos.size && isActive) {
          val video = filteredVideos[i]
          getThumbnail(video, widthPx, heightPx)
          i++
          state.nextIndex = i
        }
      }
  }

  fun thumbnailKey(
    video: Video,
    width: Int,
    height: Int,
  ): String {
    val base = videoBaseKey(video)
    return "$base|$width|$height"
  }

  private fun videoBaseKey(video: Video): String {
    if (isNetworkUrl(video.path)) {
      val base = video.path.ifBlank { video.uri.toString() }
      return "$base|network"
    }
    
    return "${video.size}|${video.dateModified}|${video.duration}"
  }

  private fun keyToFileName(key: String): String {
    val md = MessageDigest.getInstance("MD5")
    val digest = md.digest(key.toByteArray())
    val hex = digest.joinToString("") { b -> "%02x".format(b) }
    return "$hex.jpg"
  }

  private fun diskKey(video: Video): String {
    val baseKey = videoBaseKey(video)
    return "$baseKey|disk|d$diskCacheDimension|s$THUMBNAIL_SELECTION_VERSION"
  }

  private fun loadFromDisk(video: Video, targetWidthPx: Int = 0): Bitmap? {
    val diskFile = File(diskDir, keyToFileName(diskKey(video)))
    if (!diskFile.exists()) return null
    return runCatching {
      val options =
        BitmapFactory.Options().apply {
          inPreferredConfig = Bitmap.Config.RGB_565
          if (targetWidthPx > 0) {
            inJustDecodeBounds = true
            BitmapFactory.decodeFile(diskFile.absolutePath, this)
            var sampleSize = 1
            var w = outWidth
            while (w / 2 >= targetWidthPx) {
              w /= 2
              sampleSize *= 2
            }
            inSampleSize = sampleSize
            inJustDecodeBounds = false
          }
        }
      BitmapFactory.decodeFile(diskFile.absolutePath, options)
    }.getOrNull()
  }

  private fun writeToDisk(video: Video, bitmap: Bitmap) {
    val diskFile = File(diskDir, keyToFileName(diskKey(video)))
    runCatching {
      FileOutputStream(diskFile).use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, diskJpegQuality, out)
        out.flush()
      }
    }
  }

  private suspend fun rotateIfNeeded(
    video: Video,
    bitmap: Bitmap
  ): Bitmap {
    val rotation = MediaInfoOps.getRotation(context, video.uri, video.displayName)
    if (rotation == 0) return bitmap
    val matrix = android.graphics.Matrix()
    matrix.postRotate(rotation.toFloat())
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
  }

  private class ThumbnailCandidate(
    val timeSeconds: Double,
    val luma: DoubleArray,
    val histogram: FloatArray,
    val aesthetic: Double,
    val usable: Boolean,
  )

  private suspend fun generateWithFastThumbnails(
    video: Video,
    dimension: Int,
  ): Bitmap? {
    val path = video.path.ifBlank { video.uri.toString() }
    val selected = runCatching { selectFastThumbnail(video, path, dimension) }.getOrNull()
    if (selected != null) return selected

    // Last resort: the previous single fixed frame.
    return runCatching {
      val bmp = FastThumbnails.generateAsync(path, preferredPositionSeconds(video), dimension, useHwDec = false)
        ?: return@runCatching null
      rotateIfNeeded(video, bmp)
    }.getOrNull()
  }

  private suspend fun selectFastThumbnail(video: Video, path: String, dimension: Int): Bitmap? {
    var candidates = sampleCandidates(path, thumbnailCandidateTimes(video.duration))
    if (candidates.none { it.usable }) {
      candidates = candidates + sampleCandidates(path, thumbnailFallbackTimes(video.duration))
    }

    val usable = candidates.filter { it.usable }
    if (usable.isEmpty()) return null

    val cluster = largestRepresentativeCluster(
      histograms = usable.map { it.histogram },
      scores = usable.map { it.aesthetic },
    ).map { usable[it] }.sortedByDescending { it.aesthetic }

    val finalists = cluster.take(3)
    val chosen = if (finalists.size == 1) finalists.first() else pickMostStill(path, finalists, video.duration)
    android.util.Log.d(
      "ThumbnailRepository",
      "Selected frame at " + "%.2f".format(chosen.timeSeconds) + "s for " + video.displayName +
        " (aesthetic=" + "%.2f".format(chosen.aesthetic) + ")",
    )

    val bitmap = FastThumbnails.generateAsync(path, chosen.timeSeconds, dimension, useHwDec = false)
      ?: return null
    return rotateIfNeeded(video, bitmap)
  }

  private suspend fun sampleCandidates(path: String, times: List<Double>): List<ThumbnailCandidate> {
    if (times.isEmpty()) return emptyList()
    val bitmaps = FastThumbnails.generateMultipleAsync(path, times, thumbnailSampleDimension, useHwDec = false)
    return times.mapIndexedNotNull { index, time ->
      val bitmap = bitmaps.getOrNull(index) ?: return@mapIndexedNotNull null
      val pixels = IntArray(bitmap.width * bitmap.height)
      bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
      val stats = analyzeFrame(pixels, bitmap.width, bitmap.height)
      ThumbnailCandidate(
        timeSeconds = time,
        luma = lumaOf(pixels),
        histogram = colorHistogram(pixels),
        aesthetic = aestheticScore(stats),
        usable = isUsableFrame(stats),
      )
    }
  }

  private suspend fun pickMostStill(
    path: String,
    finalists: List<ThumbnailCandidate>,
    durationMs: Long,
  ): ThumbnailCandidate {
    val durationSec = durationMs / 1000.0
    val neighbourTimes = finalists.map { candidate ->
      val after = candidate.timeSeconds + 0.3
      if (after <= durationSec - 0.05) after else (candidate.timeSeconds - 0.3).coerceAtLeast(0.0)
    }
    val neighbours = FastThumbnails.generateMultipleAsync(path, neighbourTimes, thumbnailSampleDimension, useHwDec = false)
    val motions = finalists.mapIndexed { index, candidate ->
      val bitmap = neighbours.getOrNull(index) ?: return@mapIndexed null
      val pixels = IntArray(bitmap.width * bitmap.height)
      bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
      meanAbsLumaDifference(candidate.luma, lumaOf(pixels))
    }
    val known = motions.filterNotNull()
    if (known.isEmpty()) return finalists.first()
    val minMotion = known.min()
    val maxMotion = known.max()

    var best = finalists.first()
    var bestScore = Double.NEGATIVE_INFINITY
    for (i in finalists.indices) {
      val stillness = when {
        motions[i] == null -> 0.5
        maxMotion - minMotion < 0.01 -> 0.5
        else -> 1.0 - (motions[i]!! - minMotion) / (maxMotion - minMotion)
      }
      val score = 0.7 * finalists[i].aesthetic + 0.3 * stillness
      if (score > bestScore) {
        bestScore = score
        best = finalists[i]
      }
    }
    return best
  }

  private suspend fun generateWithMediaStore(
    video: Video,
    dimension: Int,
  ): Bitmap? {
    // MediaStore only works for local files, not network URLs
    if (isNetworkUrl(video.path)) {
      android.util.Log.w("ThumbnailRepository", "Cannot use MediaStore for network URL: ${video.path}")
      return null
    }
    
    return withContext(Dispatchers.IO) {
      // Try MediaStore first
      val mediaStoreThumbnail = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
          // Use modern API for Android Q+
          // Build proper MediaStore content URI
          val contentUri = android.content.ContentUris.withAppendedId(
            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            video.id
          )
          android.util.Log.d("ThumbnailRepository", "Generating MediaStore thumbnail for ${video.displayName} using loadThumbnail")
          val thumbnail = context.contentResolver.loadThumbnail(
            contentUri,
            android.util.Size(dimension, dimension),
            null
          )
          android.util.Log.d("ThumbnailRepository", "MediaStore thumbnail generated successfully for ${video.displayName}")
          thumbnail
        } else {
          // Use legacy API for older versions
          android.util.Log.d("ThumbnailRepository", "Generating MediaStore thumbnail for ${video.displayName} using getThumbnail")
          @Suppress("DEPRECATION")
          val thumbnail = android.provider.MediaStore.Video.Thumbnails.getThumbnail(
            context.contentResolver,
            video.id,
            android.provider.MediaStore.Video.Thumbnails.MINI_KIND,
            null
          )
          if (thumbnail != null) {
            // Scale to desired dimension
            val scaled = Bitmap.createScaledBitmap(
              thumbnail,
              dimension,
              (dimension * thumbnail.height) / thumbnail.width,
              true
            )
            if (scaled != thumbnail) {
              thumbnail.recycle()
            }
            android.util.Log.d("ThumbnailRepository", "MediaStore thumbnail generated successfully for ${video.displayName}")
            rotateIfNeeded(video, scaled)
          } else {
            android.util.Log.w("ThumbnailRepository", "MediaStore returned null thumbnail for ${video.displayName}")
            null
          }
        }
      }.onFailure { e ->
        android.util.Log.w("ThumbnailRepository", "MediaStore thumbnail failed for ${video.displayName}, will try ThumbnailUtils: ${e.message}")
      }.getOrNull()
      
      // If MediaStore failed, try ThumbnailUtils as last resort
      if (mediaStoreThumbnail != null) {
        return@withContext mediaStoreThumbnail
      }
      
      // Fallback to ThumbnailUtils (extracts directly from file)
      runCatching {
        android.util.Log.d("ThumbnailRepository", "Generating thumbnail using ThumbnailUtils for ${video.displayName}")
        val file = java.io.File(video.path)
        if (!file.exists()) {
          android.util.Log.e("ThumbnailRepository", "File does not exist: ${video.path}")
          return@runCatching null
        }
        
        val thumbnail = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
          android.media.ThumbnailUtils.createVideoThumbnail(
            file,
            android.util.Size(dimension, dimension),
            null
          )
        } else {
          @Suppress("DEPRECATION")
          android.media.ThumbnailUtils.createVideoThumbnail(
            video.path,
            android.provider.MediaStore.Video.Thumbnails.MINI_KIND
          )?.let { thumb ->
            // Scale to desired dimension
            Bitmap.createScaledBitmap(
              thumb,
              dimension,
              (dimension * thumb.height) / thumb.width,
              true
            ).also {
              if (it != thumb) thumb.recycle()
            }
          }
        }
        
        if (thumbnail != null) {
          android.util.Log.d("ThumbnailRepository", "ThumbnailUtils thumbnail generated successfully for ${video.displayName}")
          rotateIfNeeded(video, thumbnail)
        } else {
          android.util.Log.e("ThumbnailRepository", "ThumbnailUtils returned null for ${video.displayName}")
          null
        }
      }.onFailure { e ->
        android.util.Log.e("ThumbnailRepository", "ThumbnailUtils thumbnail generation failed for ${video.displayName}", e)
      }.getOrNull()
    }
  }

  private fun preferredPositionSeconds(video: Video): Double {
    val durationSec = video.duration / 1000.0
    
    if (durationSec <= 0.0 || durationSec < 20.0) return 0.0
    
    val candidate = 3.0
    
    return candidate.coerceIn(0.0, max(0.0, durationSec - 0.1))
  }
  
  private fun isNetworkUrl(path: String): Boolean {
    return path.startsWith("http://", ignoreCase = true) ||
      path.startsWith("https://", ignoreCase = true) ||
      path.startsWith("rtmp://", ignoreCase = true) ||
      path.startsWith("rtsp://", ignoreCase = true) ||
      path.startsWith("ftp://", ignoreCase = true) ||
      path.startsWith("sftp://", ignoreCase = true)
  }

  private fun folderSignature(
    videos: List<Video>,
    widthPx: Int,
    heightPx: Int,
  ): String {
    val md = MessageDigest.getInstance("MD5")
    md.update("$widthPx|$heightPx|".toByteArray())
    for (v in videos) {
      md.update(v.path.toByteArray())
      md.update("|".toByteArray())
      md.update(v.size.toString().toByteArray())
      md.update("|".toByteArray())
      md.update(v.dateModified.toString().toByteArray())
      md.update(";".toByteArray())
    }
    return md.digest().joinToString("") { b -> "%02x".format(b) }
  }
}
