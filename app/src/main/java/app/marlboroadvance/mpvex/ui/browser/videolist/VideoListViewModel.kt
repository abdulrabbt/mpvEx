package app.marlboroadvance.mpvex.ui.browser.videolist

import android.app.Application
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.marlboroadvance.mpvex.domain.media.model.Video
import app.marlboroadvance.mpvex.domain.playbackstate.repository.PlaybackStateRepository
import app.marlboroadvance.mpvex.preferences.FoldersPreferences
import app.marlboroadvance.mpvex.repository.MediaFileRepository
import app.marlboroadvance.mpvex.ui.browser.base.BaseBrowserViewModel
import app.marlboroadvance.mpvex.utils.history.RecentlyPlayedOps
import app.marlboroadvance.mpvex.utils.media.MediaIdentifier
import app.marlboroadvance.mpvex.utils.media.MediaLibraryEvents
import app.marlboroadvance.mpvex.utils.media.MetadataRetrieval
import app.marlboroadvance.mpvex.utils.storage.FileTypeUtils
import app.marlboroadvance.mpvex.repository.VideoStatCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import androidx.compose.runtime.Immutable

@Immutable
data class VideoWithPlaybackInfo(
  val video: Video,
  val timeRemaining: Long? = null, // in seconds
  val progressPercentage: Float? = null, // 0.0 to 1.0
  val isOldAndUnplayed: Boolean = false, // true if video is older than threshold and never played
  val isWatched: Boolean = false, // true if video has any playback history
)

class VideoListViewModel(
  application: Application,
  private val bucketId: String?,
) : BaseBrowserViewModel(application),
  KoinComponent {
  private val playbackStateRepository: PlaybackStateRepository by inject()
  private val appearancePreferences: app.marlboroadvance.mpvex.preferences.AppearancePreferences by inject()
  private val browserPreferences: app.marlboroadvance.mpvex.preferences.BrowserPreferences by inject()
  private val recentlyPlayedRepository: app.marlboroadvance.mpvex.domain.recentlyplayed.repository.RecentlyPlayedRepository by inject()
  private val foldersPreferences: FoldersPreferences by inject()
  // Using MediaFileRepository singleton directly

  // Memory-only lookup. Disk parsing happens in the IO bootstrap below so constructing the
  // ViewModel (on the main thread) never streams a large folder JSON.
  private val cacheKey = bucketId ?: VideoStatCache.ALL_VIDEOS_KEY
  private val initialEntry = VideoStatCache.peek(cacheKey)
  private val initialVideos =
    initialEntry?.videos?.let { cached ->
      if (bucketId == null) cached.filter { it.bucketId !in foldersPreferences.blacklistedFolders.get() } else cached
    } ?: emptyList()

  private val _videos = MutableStateFlow(initialVideos)
  val videos: StateFlow<List<Video>> = _videos.asStateFlow()

  private val _videosWithPlaybackInfo = MutableStateFlow(
    initialVideos.map { VideoWithPlaybackInfo(it) }
  )
  val videosWithPlaybackInfo: StateFlow<List<VideoWithPlaybackInfo>> = _videosWithPlaybackInfo.asStateFlow()

  private val _isLoading = MutableStateFlow(initialVideos.isEmpty())
  val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

  private val _hasCompletedInitialLoad = MutableStateFlow(initialVideos.isNotEmpty())
  val hasCompletedInitialLoad: StateFlow<Boolean> = _hasCompletedInitialLoad.asStateFlow()

  // Track if items were deleted/moved leaving folder empty
  private val _videosWereDeletedOrMoved = MutableStateFlow(false)
  val videosWereDeletedOrMoved: StateFlow<Boolean> = _videosWereDeletedOrMoved.asStateFlow()

  val lastPlayedInFolderPath: StateFlow<String?> =
    recentlyPlayedRepository
      .observeRecentlyPlayed(limit = 100)
      .map { recentlyPlayedList ->
        val folderPath = bucketId?.let {
          _videos.value.firstOrNull()?.path?.let { path -> File(path).parent }
        }
        if (folderPath != null) {
          recentlyPlayedList.firstOrNull { entity ->
            try {
              File(entity.filePath).parent == folderPath
            } catch (_: Exception) {
              false
            }
          }?.filePath
        } else {
          null
        }
      }
      .distinctUntilChanged()
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

  // Track previous video count to detect if folder became empty
  private var previousVideoCount = 0

  // Single tracked job to prevent concurrent load race conditions
  private var loadJob: Job? = null

  // Playback info is loaded in a separate cancellable job. A generation counter prevents a
  // slow watch-history read from overwriting the UI with an older snapshot after the video
  // list has been replaced (for example by metadata enrichment).
  private var playbackInfoJob: Job? = null
  @Volatile
  private var videosGeneration = 0L

  private var cachedFolderLastModified: Long = 0L

  // Timestamp of the most recent MediaStore refresh request. When this screen re-enters
  // composition (tab switch or backstack) after a while, refreshIfStale() uses it to avoid
  // showing a list that missed a download without re-querying on every recomposition.
  @Volatile
  private var lastMediaRefreshRequestAt = 0L

  private val tag = "VideoListViewModel"

  init {
    previousVideoCount = initialVideos.size
    lastMediaRefreshRequestAt = android.os.SystemClock.elapsedRealtime()
    Log.d(tag, "VM created (+${sinceProcessStartMs()} ms since process start), memory cache=${initialVideos.size}")

    // Paint from the last persisted snapshot as soon as it can be parsed off the main thread.
    // Then reconcile with MediaStore after the first frame has settled. Without a snapshot
    // (fresh install) the MediaStore read starts immediately, exactly like a gallery app.
    viewModelScope.launch(Dispatchers.IO) {
      var loadedFromCache = initialVideos.isNotEmpty()

      if (loadedFromCache) {
        cachedFolderLastModified = initialEntry?.folderLastModified ?: 0L
        refreshPlaybackInfoAsync(initialVideos)
        Log.d(tag, "Using in-memory list (+${sinceProcessStartMs()} ms)")
      } else {
        val entry = VideoStatCache.load(getApplication(), cacheKey)
        val cached = entry?.videos?.let { videos ->
          if (bucketId == null) {
            val blacklist = foldersPreferences.blacklistedFolders.get()
            videos.filter { it.bucketId !in blacklist }
          } else {
            videos
          }
        } ?: emptyList()

        if (cached.isNotEmpty() && _videos.value.isEmpty()) {
          cachedFolderLastModified = entry?.folderLastModified ?: 0L
          applyCachedVideos(cached)
          refreshPlaybackInfoAsync(cached)
          loadedFromCache = true
          Log.d(tag, "Disk cache painted ${cached.size} videos (+${sinceProcessStartMs()} ms)")
        }
      }

      if (loadedFromCache) {
        // Defer background media sync so the cached list's first frame is not contested.
        delay(400)
      }
      Log.d(tag, "Starting MediaStore refresh from cache=$loadedFromCache (+${sinceProcessStartMs()} ms)")
      loadVideos(isBackgroundRefresh = loadedFromCache)
    }

    // Listen for global media library changes and refresh silently in background
    viewModelScope.launch(Dispatchers.IO) {
      MediaLibraryEvents.changes.collectLatest {
        refresh()
      }
    }

    // Blacklist changes do not emit MediaLibraryEvents; keep the all-videos list in sync.
    if (bucketId == null) {
      viewModelScope.launch(Dispatchers.IO) {
        foldersPreferences.blacklistedFolders.changes().drop(1).collectLatest {
          loadVideos(isBackgroundRefresh = true)
        }
      }
    }
  }

  override fun refresh() {
    Log.d(tag, "Refreshing video list for bucket: $bucketId")
    cachedFolderLastModified = 0L // Force full stat refresh
    if (bucketId != null) {
      VideoStatCache.invalidate(bucketId)
    } else {
      VideoStatCache.invalidate(VideoStatCache.ALL_VIDEOS_KEY)
    }
    _isLoading.value = true
    viewModelScope.launch(Dispatchers.IO) {
      triggerMediaScan()
      loadVideos(isBackgroundRefresh = false)
    }
  }

  /**
   * Fast refresh of playback state (watch progress, watched status)
   * without clearing cache, rescanning disk, or showing a loading indicator.
   */
  fun refreshPlaybackInfo() {
    val currentVideos = _videos.value
    if (currentVideos.isNotEmpty()) {
      refreshPlaybackInfoAsync(currentVideos)
    } else {
      loadVideos(isBackgroundRefresh = false)
    }
  }

  /**
   * Reconciles the visible list with the existing MediaStore index without starting a
   * full-storage MediaScanner pass. Called when the app returns to the foreground, so a video
   * downloaded and indexed by another app while this screen was in the background appears
   * automatically. Watch progress is refreshed along with it.
   */
  fun refreshFromMediaStore() {
    Log.d(tag, "Refreshing video list from MediaStore on resume")
    loadVideos(isBackgroundRefresh = _videos.value.isNotEmpty())
  }

  /**
   * Refreshes from MediaStore when this screen becomes visible again (for example after a
   * tab switch) and the last index read is older than [maxAgeMs]. A fresh initial composition
   * skips this because the ViewModel bootstrap just requested the same read.
   */
  fun refreshIfStale(maxAgeMs: Long = 1_500L) {
    val now = android.os.SystemClock.elapsedRealtime()
    if (now - lastMediaRefreshRequestAt >= maxAgeMs) {
      refreshFromMediaStore()
    }
  }

  private fun loadVideos(isBackgroundRefresh: Boolean = false) {
    lastMediaRefreshRequestAt = android.os.SystemClock.elapsedRealtime()
    // Cancel any previous in-flight load job to prevent race conditions
    loadJob?.cancel()
    loadJob = viewModelScope.launch(Dispatchers.IO) {
      try {
        if (!isBackgroundRefresh && _videos.value.isEmpty()) {
          _isLoading.value = true
        }

        val folderFile = bucketId?.let { File(it) }
        val currentFolderMod = if (folderFile != null && folderFile.exists()) folderFile.lastModified() else 0L
        val needsMetadata = MetadataRetrieval.isVideoMetadataNeeded(browserPreferences)
        val isMissingMetadata = needsMetadata && _videos.value.any { it.width > 0 && it.fps == 0f && !it.resolution.contains("@") }

        // Fast stat check: if folder's filesystem lastModified hasn't changed AND metadata is already present,
        // no files were added, deleted, or renamed. Skip heavy rescan completely!
        if (bucketId != null && isBackgroundRefresh && currentFolderMod > 0L && (currentFolderMod == cachedFolderLastModified || VideoStatCache.isFolderStatUnchanged(bucketId, currentFolderMod)) && _videos.value.isNotEmpty() && !isMissingMetadata) {
          Log.d(tag, "Folder stat unchanged and metadata complete ($currentFolderMod), skipping rescan")
          refreshPlaybackInfoAsync(_videos.value)
          return@launch
        }

        // Fast query of basic video info from MediaStore (or filesystem fallback)
        var videoList = queryVideos()
        Log.d(tag, "MediaStore query returned ${videoList.size} videos (+${sinceProcessStartMs()} ms)")

        if (!isActive) return@launch

        // Check if folder became empty after having videos
        if (previousVideoCount > 0 && videoList.isEmpty()) {
          _videosWereDeletedOrMoved.value = true
          Log.d(tag, "Folder became empty (had $previousVideoCount videos before)")
        } else if (videoList.isNotEmpty()) {
          // Reset flag if folder now has videos
          _videosWereDeletedOrMoved.value = false
        }

        // Update previous count
        previousVideoCount = videoList.size

        if (videoList.isEmpty()) {
          // Retry once even when a cached list is visible. A transient empty result (for
          // example while MediaStore is being updated) must not be accepted as "all videos
          // were deleted" and overwrite the warm snapshot; a genuine deletion still resolves
          // to empty after this targeted rescan + retry.
          Log.d(tag, "No videos found for bucket $bucketId - attempting media rescan")
          triggerMediaScan()
          delay(1000)
          if (!isActive) return@launch
          var retryVideoList = queryVideos()
          if (!isActive) return@launch

          if (previousVideoCount > 0 && retryVideoList.isEmpty()) {
            _videosWereDeletedOrMoved.value = true
          } else if (retryVideoList.isNotEmpty()) {
            _videosWereDeletedOrMoved.value = false
          }
          previousVideoCount = retryVideoList.size
          videoList = retryVideoList
        }

        if (!isActive) return@launch

        // INCREMENTAL UPDATE BASED ON FILE STATS:
        // Match existing cached videos by path. If a file's size & dateModified match AND it already has metadata,
        // reuse the cached metadata directly without re-extracting!
        val existingMap = _videos.value.associateBy { it.path }
        val needsEnrichment = mutableListOf<Video>()
        val reconciledVideos = videoList.map { scanned ->
          val cached = existingMap[scanned.path]
          val hasFps = cached != null && (cached.fps > 0f || (cached.width > 0 && cached.resolution.contains("@")))
          val isCachedEnriched = cached != null && (
            (!browserPreferences.showFramerateInResolution.get() || hasFps) &&
            (!browserPreferences.showSubtitleIndicator.get() || cached.hasEmbeddedSubtitles || cached.subtitleCodec.isNotEmpty() || hasFps)
          )
          if (cached != null && cached.size == scanned.size && cached.dateModified == scanned.dateModified && (!needsMetadata || isCachedEnriched)) {
            // Unchanged file with complete metadata: reuse cached metadata directly
            cached
          } else {
            // New, modified, or missing metadata: needs enrichment
            needsEnrichment.add(scanned)
            scanned
          }
        }

        // Publish the scanned list immediately. Watch history and optional metadata extraction
        // are enrichments: they must never gate the first frame, otherwise opening a library
        // with thousands of videos feels like a loading screen instead of a gallery.
        if (_videos.value != reconciledVideos) {
          publishVideos(reconciledVideos)
          // Only rewrite the persisted snapshot when something actually changed. A normal
          // resume or startup refresh usually returns the same list; skipping the multi-MB
          // cache write keeps that path cheap (and avoids IO competing with thumbnails).
          saveToCache(reconciledVideos, currentFolderMod)
          Log.d(tag, "List published with ${reconciledVideos.size} videos (+${sinceProcessStartMs()} ms)")
        } else {
          Log.d(tag, "List unchanged (${reconciledVideos.size} videos, +${sinceProcessStartMs()} ms)")
        }
        _isLoading.value = false
        _hasCompletedInitialLoad.value = true
        refreshPlaybackInfoAsync(reconciledVideos)

        // Only enrich new, modified, or missing metadata files, after the list is visible.
        if (needsEnrichment.isNotEmpty() && needsMetadata) {
          val enrichedNew = MetadataRetrieval.enrichVideosIfNeeded(
            context = getApplication(),
            videos = needsEnrichment,
            browserPreferences = browserPreferences,
            metadataCache = metadataCache,
          ).associateBy { it.path }

          if (!isActive) return@launch

          val finalVideos = reconciledVideos.map { enrichedNew[it.path] ?: it }
          if (finalVideos != _videos.value) {
            publishVideos(finalVideos)
            refreshPlaybackInfoAsync(finalVideos)
            saveToCache(finalVideos, currentFolderMod)
          }
        }
      } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        Log.e(tag, "Error loading videos for bucket $bucketId", e)
        if (_videos.value.isEmpty()) {
          videosGeneration++
          _videos.value = emptyList()
          _videosWithPlaybackInfo.value = emptyList()
        }
      } finally {
        if (isActive) {
          _isLoading.value = false
          _hasCompletedInitialLoad.value = true
        }
      }
    }
  }

  /**
   * Set flag indicating videos were deleted or moved
   */
  fun setVideosWereDeletedOrMoved() {
    _videosWereDeletedOrMoved.value = true
  }

  private suspend fun queryVideos(): List<Video> =
    if (bucketId == null) {
      val blacklist = foldersPreferences.blacklistedFolders.get()
      // Propagate MediaStore failures so loadVideos keeps the cached list instead of
      // publishing an empty library and overwriting the snapshot.
      MediaFileRepository.getAllVideos(getApplication(), propagateErrors = true)
        .filter { it.bucketId !in blacklist }
    } else {
      MediaFileRepository.getVideosInFolder(getApplication(), bucketId)
    }

  private fun applyCachedVideos(cached: List<Video>) {
    videosGeneration++
    previousVideoCount = cached.size
    _videos.value = cached
    _videosWithPlaybackInfo.value = cached.map { VideoWithPlaybackInfo(it) }
    _isLoading.value = false
    _hasCompletedInitialLoad.value = true
  }

  /** Replaces the list while keeping already-computed watch progress for unchanged paths. */
  private fun publishVideos(videos: List<Video>) {
    videosGeneration++
    val existingInfoMap = _videosWithPlaybackInfo.value.associateBy { it.video.path }
    _videos.value = videos
    _videosWithPlaybackInfo.value = videos.map { video ->
      existingInfoMap[video.path]?.copy(video = video) ?: VideoWithPlaybackInfo(video)
    }
  }

  private fun saveToCache(videos: List<Video>, folderLastModified: Long) {
    if (bucketId != null) {
      cachedFolderLastModified = folderLastModified
      VideoStatCache.save(getApplication(), bucketId, folderLastModified, videos)
    } else {
      VideoStatCache.saveAllVideos(getApplication(), videos)
    }
  }

  private fun refreshPlaybackInfoAsync(videos: List<Video>) {
    playbackInfoJob?.cancel()
    if (videos.isEmpty()) {
      _videosWithPlaybackInfo.value = emptyList()
      return
    }
    val generation = videosGeneration
    playbackInfoJob = viewModelScope.launch(Dispatchers.IO) {
      try {
        val info = buildPlaybackInfo(videos)
        if (generation == videosGeneration) {
          _videosWithPlaybackInfo.value = info
        }
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(tag, "Error loading playback info", e)
      }
    }
  }

  /**
   * Builds watch-progress data using one playback-state query and one preferences read for the
   * whole list. The previous implementation issued a Room query per video, which meant thousands
   * of sequential IPC/DB round-trips while the list was already visible.
   */
  private suspend fun buildPlaybackInfo(videos: List<Video>): List<VideoWithPlaybackInfo> {
    val playbackStates =
      playbackStateRepository.getAllPlaybackStates().associateBy { it.mediaTitle }
    val watchedThreshold = browserPreferences.watchedThreshold.get()
    val thresholdMillis = appearancePreferences.unplayedOldVideoDays.get() * 24 * 60 * 60 * 1000L
    val now = System.currentTimeMillis()

    return videos.map { video ->
        val playbackState = playbackStates[MediaIdentifier.forLocalPath(video.path)]

        // Calculate watch progress (0.0 to 1.0)
        val durationSeconds = if (playbackState != null) {
          if (video.duration > 0) {
            video.duration / 1000
          } else {
            (playbackState.lastPosition + playbackState.timeRemaining).toLong()
          }
        } else 0L

        val progress = if (playbackState != null && durationSeconds > 0) {
          val watched = playbackState.lastPosition.toLong()
          val progressValue = (watched.toFloat() / durationSeconds.toFloat()).coerceIn(0f, 1f)

          // Only show progress for videos that are 1-99% complete
          if (progressValue in 0.01f..0.99f) progressValue else null
        } else {
          null
        }

        // Check if video is "new" (recently added) and unplayed.
        // A video qualifies if:
        //   1. It has no playback state (never been played), AND
        //   2. It was added/modified within the configured threshold days.
        val isUnplayed = playbackState == null
        val videoAge = now - (video.dateModified * 1000L)
        val isOldAndUnplayed = isUnplayed && videoAge <= thresholdMillis

        val isWatched = if (playbackState != null) {
          if (durationSeconds > 0) {
            val watched = playbackState.lastPosition.toLong()
            val progressValue = (watched.toFloat() / durationSeconds.toFloat()).coerceIn(0f, 1f)
            val calculatedWatched = progressValue >= (watchedThreshold / 100f)
            playbackState.hasBeenWatched || calculatedWatched
          } else {
            playbackState.hasBeenWatched
          }
        } else {
          false
        }

        VideoWithPlaybackInfo(
          video = video,
          timeRemaining = playbackState?.timeRemaining?.toLong(),
          progressPercentage = progress,
          isOldAndUnplayed = isOldAndUnplayed,
          isWatched = isWatched,
        )
      }
  }

  private fun sinceProcessStartMs(): Long =
    android.os.SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()

  private suspend fun triggerMediaScan() = withContext(Dispatchers.IO) {
    try {
      // Trigger a targeted media scan for the specific folder
      val folder = bucketId?.let { File(it) }
      
      if (folder != null && folder.exists() && folder.isDirectory) {
        // Scan all video files in the folder
        val videoFiles = folder.listFiles { file ->
          file.isFile && FileTypeUtils.isVideoFile(file)
        }
        
        if (!videoFiles.isNullOrEmpty()) {
          val filePaths = videoFiles.map { it.absolutePath }.toTypedArray()
          
          android.media.MediaScannerConnection.scanFile(
            getApplication(),
            filePaths,
            null, // Let MediaScanner detect MIME types
          ) { path, uri ->
            Log.d(tag, "Media scan completed for: $path -> $uri")
          }
          
          Log.d(tag, "Triggered media scan for ${filePaths.size} files in: $bucketId")
        } else {
          Log.d(tag, "No video files found in folder: $bucketId")
        }
      } else {
        // Fallback to scanning external storage root
        val externalStorage = android.os.Environment.getExternalStorageDirectory()
        android.media.MediaScannerConnection.scanFile(
          getApplication(),
          arrayOf(externalStorage.absolutePath),
          arrayOf("video/*"),
        ) { path, uri ->
          Log.d(tag, "Media scan completed for: $path -> $uri")
        }
        Log.d(tag, "Triggered media scan for: ${externalStorage.absolutePath}")
      }
    } catch (e: Exception) {
      Log.e(tag, "Failed to trigger media scan", e)
    }
  }

  companion object {
    fun factory(
      application: Application,
      bucketId: String?,
    ) = object : ViewModelProvider.Factory {
      @Suppress("UNCHECKED_CAST")
      override fun <T : ViewModel> create(modelClass: Class<T>): T = VideoListViewModel(application, bucketId) as T
    }
  }
}
