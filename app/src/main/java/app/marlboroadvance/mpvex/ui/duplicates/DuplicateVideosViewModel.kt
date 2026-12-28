package app.marlboroadvance.mpvex.ui.duplicates

import android.app.Application
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.marlboroadvance.mpvex.domain.duplicates.DuplicateMatch
import app.marlboroadvance.mpvex.domain.duplicates.DuplicateSelection
import app.marlboroadvance.mpvex.domain.duplicates.DuplicateVideoDetector
import app.marlboroadvance.mpvex.domain.media.model.Video
import app.marlboroadvance.mpvex.repository.DuplicateDeletionPreparation
import app.marlboroadvance.mpvex.repository.DuplicateLibrary
import app.marlboroadvance.mpvex.repository.DuplicateVideoRepository
import app.marlboroadvance.mpvex.utils.media.MediaFormatUtils
import app.marlboroadvance.mpvex.utils.permission.PermissionUtils.StorageOps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

@Immutable
data class DuplicateGroupUi(
  val sha256: String,
  val videos: List<Video>,
  val sizeBytes: Long,
)

sealed interface DuplicateVideosUiState {
  data object Loading : DuplicateVideosUiState

  data object Intro : DuplicateVideosUiState

  data class Scanning(
    val processed: Int,
    val total: Int,
    val currentName: String?,
  ) : DuplicateVideosUiState

  data class Results(
    val groups: List<DuplicateGroupUi>,
    val selectedPaths: Set<String>,
    val selectedCount: Int,
    val selectedBytes: Long,
    val canDelete: Boolean,
    val keepRuleViolated: Boolean,
    val skippedCount: Int,
  ) : DuplicateVideosUiState

  data class Error(val message: String) : DuplicateVideosUiState
}

class DuplicateVideosViewModel(
  application: Application,
) : AndroidViewModel(application), KoinComponent {
  private val repository: DuplicateVideoRepository by inject()

  private val _uiState = MutableStateFlow<DuplicateVideosUiState>(DuplicateVideosUiState.Loading)
  val uiState: StateFlow<DuplicateVideosUiState> = _uiState.asStateFlow()

  private val _isDeleting = MutableStateFlow(false)
  val isDeleting: StateFlow<Boolean> = _isDeleting.asStateFlow()

  private val messageChannel = Channel<String>(Channel.BUFFERED)
  val messages: Flow<String> = messageChannel.receiveAsFlow()

  private var currentVideos: Map<String, Video> = emptyMap()
  private var currentMatches: List<DuplicateMatch> = emptyList()
  private var currentGroups: List<DuplicateGroupUi> = emptyList()
  private var currentSkippedCount: Int = 0
  private var scanJob: Job? = null
  private var loadJob: Job? = null
  @Volatile
  private var scanGeneration = 0
  private var scanRestoreState: DuplicateVideosUiState = DuplicateVideosUiState.Intro

  /**
   * Revalidates cached results whenever the screen is entered. The ViewModel is owned by
   * the activity, so init{} alone would leave old results on subsequent visits.
   */
  fun onScreenEntered() {
    reloadCachedResults()
  }

  /** Refreshes cached results when returning to the screen from the background. */
  fun onScreenResumed() {
    reloadCachedResults()
  }

  /** Called when the user actually leaves the screen so a stale selection is not restored later. */
  fun onScreenLeft() {
    val state = _uiState.value
    if (state is DuplicateVideosUiState.Results && state.selectedPaths.isNotEmpty()) {
      _uiState.value = buildResultsState(emptySet())
    }
  }

  fun startScan() {
    if (
      _uiState.value is DuplicateVideosUiState.Scanning ||
      _uiState.value is DuplicateVideosUiState.Loading ||
      _isDeleting.value
    ) {
      return
    }
    val previousState = _uiState.value
    loadJob?.cancel()
    val generation = ++scanGeneration
    scanRestoreState = previousState as? DuplicateVideosUiState.Results ?: DuplicateVideosUiState.Intro
    _uiState.value = DuplicateVideosUiState.Scanning(processed = 0, total = 0, currentName = null)

    scanJob = viewModelScope.launch {
      try {
        val library =
          repository.scan { progress ->
            if (generation == scanGeneration && _uiState.value is DuplicateVideosUiState.Scanning) {
              _uiState.value =
                DuplicateVideosUiState.Scanning(
                  processed = progress.processed,
                  total = progress.total,
                  currentName = progress.currentName,
                )
            }
          }
        if (generation == scanGeneration) applyLibrary(library)
      } catch (e: CancellationException) {
        if (generation == scanGeneration && _uiState.value is DuplicateVideosUiState.Scanning) {
          _uiState.value = scanRestoreState
        }
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Duplicate scan failed", e)
        if (generation == scanGeneration) {
          _uiState.value = DuplicateVideosUiState.Error("Couldn't scan videos. Try again.")
        }
      }
    }
  }

  fun cancelScan() {
    if (_uiState.value is DuplicateVideosUiState.Scanning) {
      scanGeneration++
      scanJob?.cancel()
      _uiState.value = scanRestoreState
    }
  }

  fun toggleSelection(path: String) {
    if (_isDeleting.value) return
    val state = _uiState.value as? DuplicateVideosUiState.Results ?: return
    val selected = state.selectedPaths.toMutableSet()
    if (!selected.add(path)) selected.remove(path)
    _uiState.value = buildResultsState(selected)
  }

  fun deleteSelected() {
    if (_isDeleting.value) return
    val state = _uiState.value as? DuplicateVideosUiState.Results ?: return
    if (!state.canDelete) return
    val selectedPaths = state.selectedPaths

    _isDeleting.value = true
    viewModelScope.launch {
      var needsRefresh = false
      try {
        when (val preparation = repository.prepareDeletion(selectedPaths, currentMatches)) {
          is DuplicateDeletionPreparation.NeedsRefresh -> {
            needsRefresh = true
            sendMessage(preparation.message)
          }

          is DuplicateDeletionPreparation.Ready -> {
            val result = StorageOps.deleteVideosWithResult(getApplication(), preparation.videos)
            val deletedVideos = result.deletedVideos
            if (deletedVideos.isEmpty()) {
              sendMessage("Couldn't delete the selected copies")
              return@launch
            }

            val deletedPaths = deletedVideos.mapTo(mutableSetOf()) { it.path }
            updateAfterDeletion(deletedPaths, selectedPaths)

            val freedBytes = deletedVideos.sumOf { it.size }
            val freedText = MediaFormatUtils.formatFileSize(freedBytes)
            if (result.failedVideos.isEmpty()) {
              val copyLabel = if (deletedVideos.size == 1) "copy" else "copies"
              sendMessage("Deleted ${deletedVideos.size} $copyLabel · freed $freedText")
            } else {
              sendMessage(
                "Deleted ${deletedVideos.size} of ${preparation.videos.size} copies · freed $freedText",
              )
            }

            deleteFingerprintsSafely(deletedPaths)
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Failed to delete duplicate copies", e)
        sendMessage("Couldn't delete the selected copies")
      } finally {
        _isDeleting.value = false
      }
      if (needsRefresh) {
        reloadCachedResults(preserveSelection = false)
      }
    }
  }

  private fun reloadCachedResults(preserveSelection: Boolean = true) {
    if (_isDeleting.value || _uiState.value is DuplicateVideosUiState.Scanning) return
    val previousState = _uiState.value
    val previousResults = previousState as? DuplicateVideosUiState.Results
    val selectionToKeep =
      if (preserveSelection && previousResults != null) previousResults.selectedPaths else emptySet()
    loadJob?.cancel()
    _uiState.value = DuplicateVideosUiState.Loading
    loadJob =
      viewModelScope.launch {
        try {
          val cached = repository.loadCachedLibrary()
          if (cached == null) {
            // A previous session with skipped files can never become fully cached. Keep its
            // results (and skipped notice) on rotation/resume instead of dropping to Intro.
            _uiState.value =
              if (preserveSelection && previousResults != null && previousResults.skippedCount > 0) {
                previousResults
              } else {
                DuplicateVideosUiState.Intro
              }
          } else {
            applyLibrary(cached, selectionToKeep)
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.e(TAG, "Could not load duplicate videos", e)
          _uiState.value = DuplicateVideosUiState.Error("Couldn't load videos. Try again.")
        }
      }
  }

  private fun applyLibrary(
    library: DuplicateLibrary,
    selectedPaths: Set<String> = emptySet(),
  ) {
    currentVideos = library.videosByPath
    currentMatches = library.matches
    currentSkippedCount = library.skippedCount
    currentGroups = buildGroups()
    _uiState.value = buildResultsState(selectedPaths)
  }

  private fun updateAfterDeletion(
    deletedPaths: Set<String>,
    previousSelection: Set<String>,
  ) {
    currentVideos = currentVideos - deletedPaths
    currentMatches =
      DuplicateVideoDetector.sortMatches(
        currentMatches.mapNotNull { match ->
          val remaining = match.copies.filterNot { it.path in deletedPaths }
          if (remaining.size >= 2) match.copy(copies = remaining) else null
        },
      )
    currentGroups = buildGroups()
    _uiState.value = buildResultsState(previousSelection - deletedPaths)
  }

  private suspend fun deleteFingerprintsSafely(paths: Set<String>) {
    try {
      repository.removeFingerprints(paths)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Could not remove fingerprint cache entries", e)
    }
  }

  private fun buildGroups(): List<DuplicateGroupUi> =
    currentMatches.mapNotNull { match ->
      val videos = match.copies.mapNotNull { copy -> currentVideos[copy.path] }
      if (videos.size >= 2) {
        DuplicateGroupUi(sha256 = match.sha256, videos = videos, sizeBytes = match.sizeBytes)
      } else {
        null
      }
    }

  private fun buildResultsState(selectedPaths: Set<String>): DuplicateVideosUiState.Results {
    val existingPaths = currentGroups.flatMap { group -> group.videos.map { it.path } }.toSet()
    val validSelection = selectedPaths.filterTo(LinkedHashSet()) { it in existingPaths }
    val summary = DuplicateSelection.summarize(currentMatches, validSelection)
    return DuplicateVideosUiState.Results(
      groups = currentGroups,
      selectedPaths = validSelection,
      selectedCount = summary.selectedCount,
      selectedBytes = summary.selectedBytes,
      canDelete = summary.canDelete,
      keepRuleViolated = summary.keepRuleViolated,
      skippedCount = currentSkippedCount,
    )
  }

  private fun sendMessage(message: String) {
    messageChannel.trySend(message)
  }

  companion object {
    private const val TAG = "DuplicateVideosViewModel"

    fun factory(application: Application) =
      object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
          DuplicateVideosViewModel(application) as T
      }
  }
}
