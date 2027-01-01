package app.marlboroadvance.mpvex.ui.browser.videolist

import android.content.Intent
import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import app.marlboroadvance.mpvex.utils.media.OpenDocumentTreeContract
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Title
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.ViewModule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.animateFloatingActionButton
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import app.marlboroadvance.mpvex.domain.media.model.Video
import app.marlboroadvance.mpvex.domain.thumbnail.ThumbnailRepository
import app.marlboroadvance.mpvex.preferences.AppearancePreferences
import app.marlboroadvance.mpvex.preferences.BrowserPreferences
import app.marlboroadvance.mpvex.preferences.FolderViewMode
import app.marlboroadvance.mpvex.preferences.GesturePreferences
import app.marlboroadvance.mpvex.preferences.HomeViewMode
import app.marlboroadvance.mpvex.preferences.MediaLayoutMode
import app.marlboroadvance.mpvex.preferences.PlayerPreferences
import app.marlboroadvance.mpvex.preferences.SortOrder
import app.marlboroadvance.mpvex.preferences.VideoSortType
import app.marlboroadvance.mpvex.preferences.preference.collectAsState
import app.marlboroadvance.mpvex.repository.SearchHistoryRepository
import app.marlboroadvance.mpvex.presentation.Screen
import app.marlboroadvance.mpvex.presentation.components.pullrefresh.PullRefreshBox
import app.marlboroadvance.mpvex.BuildConfig
import app.marlboroadvance.mpvex.ui.browser.MainScreen
import app.marlboroadvance.mpvex.ui.browser.cards.VideoCard
import app.marlboroadvance.mpvex.ui.browser.components.BrowserBottomBar
import app.marlboroadvance.mpvex.ui.browser.components.BrowserTopBar
import app.marlboroadvance.mpvex.ui.browser.components.HomeViewModeToggleButton
import app.marlboroadvance.mpvex.ui.browser.components.SearchHistoryPanel
import app.marlboroadvance.mpvex.ui.browser.dialogs.AddToPlaylistDialog
import app.marlboroadvance.mpvex.ui.browser.dialogs.DeleteConfirmationDialog
import app.marlboroadvance.mpvex.ui.browser.dialogs.FileOperationProgressDialog
import app.marlboroadvance.mpvex.ui.browser.dialogs.FolderPickerDialog
import app.marlboroadvance.mpvex.ui.browser.dialogs.GridColumnSelector
import app.marlboroadvance.mpvex.ui.browser.dialogs.LoadingDialog
import app.marlboroadvance.mpvex.ui.browser.dialogs.RenameDialog
import app.marlboroadvance.mpvex.ui.browser.dialogs.SortDialog
import app.marlboroadvance.mpvex.ui.browser.dialogs.ViewModeSelector
import app.marlboroadvance.mpvex.ui.browser.dialogs.VisibilityToggle
import app.marlboroadvance.mpvex.ui.browser.fab.FabScrollHelper
import app.marlboroadvance.mpvex.ui.browser.selection.SelectionManager
import app.marlboroadvance.mpvex.ui.browser.selection.rememberSelectionManager
import app.marlboroadvance.mpvex.ui.browser.states.EmptyState
import app.marlboroadvance.mpvex.ui.utils.LocalBackStack
import app.marlboroadvance.mpvex.utils.history.RecentlyPlayedOps
import app.marlboroadvance.mpvex.utils.media.CopyPasteOps
import app.marlboroadvance.mpvex.utils.media.MediaUtils
import app.marlboroadvance.mpvex.utils.sort.SortUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import my.nanihadesuka.compose.InternalLazyColumnScrollbar
import my.nanihadesuka.compose.InternalLazyVerticalGridScrollbar
import my.nanihadesuka.compose.ScrollbarSelectionActionable
import my.nanihadesuka.compose.ScrollbarSelectionMode
import my.nanihadesuka.compose.ScrollbarSettings
import org.koin.compose.koinInject
import java.io.File
import kotlin.math.roundToInt

private const val SCROLLBAR_VISIBLE_AFTER_SCROLL_MS = 5_000L


@Serializable
data class VideoListScreen(
  /** Folder bucket to show, or null for the all-videos view. */
  private val bucketId: String?,
  private val folderName: String,
) : Screen {
  @OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val isAllVideos = bucketId == null
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val backstack = LocalBackStack.current
    val browserPreferences = koinInject<BrowserPreferences>()
    val searchHistoryRepository = koinInject<SearchHistoryRepository>()
    val playerPreferences = koinInject<PlayerPreferences>()
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val navigationBarHeight = app.marlboroadvance.mpvex.ui.browser.LocalNavigationBarHeight.current

    // ViewModel
    val viewModel: VideoListViewModel =
      viewModel(
        key = if (isAllVideos) "VideoListViewModel_all_videos" else "VideoListViewModel_$bucketId",
        factory = VideoListViewModel.factory(context.applicationContext as android.app.Application, bucketId),
      )
    val videos by viewModel.videos.collectAsState()
    val videosWithPlaybackInfo by viewModel.videosWithPlaybackInfo.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val hasCompletedInitialLoad by viewModel.hasCompletedInitialLoad.collectAsState()
    val recentlyPlayedFilePath by viewModel.recentlyPlayedFilePath.collectAsState()
    val lastPlayedInFolderPath by viewModel.lastPlayedInFolderPath.collectAsState()
    val playlistMode by playerPreferences.playlistMode.collectAsState()
    val videosWereDeletedOrMoved by viewModel.videosWereDeletedOrMoved.collectAsState()

    // Sorting
    val videoSortType by browserPreferences.videoSortType.collectAsState()
    val videoSortOrder by browserPreferences.videoSortOrder.collectAsState()
    // Sorting ~2.5k videos is too much work for the composition thread; keep the
    // loading spinner animating while it runs on the default dispatcher.
    val sortedVideosWithInfo by
      produceState(
        initialValue = emptyList<VideoWithPlaybackInfo>(),
        videos,
        videosWithPlaybackInfo,
        videoSortType,
        videoSortOrder,
      ) {
        value =
          withContext(Dispatchers.Default) {
            if (videos.isEmpty() && videosWithPlaybackInfo.isEmpty()) {
              emptyList()
            } else {
              val infoById = videosWithPlaybackInfo.associateBy { it.video.id }
              val baseVideos = if (videosWithPlaybackInfo.isNotEmpty()) {
                videosWithPlaybackInfo.map { it.video }
              } else {
                videos
              }
              val sortedVideos = SortUtils.sortVideos(baseVideos, videoSortType, videoSortOrder)
              // Maintain the playback info mapping — O(1) lookup per item
              sortedVideos.map { video ->
                infoById[video.id] ?: VideoWithPlaybackInfo(video)
              }
            }
          }
      }

    var isSearching by rememberSaveable { mutableStateOf(false) }
    val searchFieldState = rememberTextFieldState()
    val searchQuery by remember(searchFieldState) { derivedStateOf { searchFieldState.text.toString() } }
    val searchHistory by
      searchHistoryRepository.history.collectAsState(initial = remember { searchHistoryRepository.current() })
    val saveableStateHolder = rememberSaveableStateHolder()
    val isShowingSearchHistory =
      isSearching && searchQuery.isBlank() && searchHistory.isNotEmpty()
    val searchFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val visibleVideosWithInfo =
      remember(sortedVideosWithInfo, isSearching, searchQuery) {
        if (isSearching && searchQuery.isNotBlank()) {
          val query = searchQuery.trim()
          sortedVideosWithInfo.filter { info ->
            info.video.displayName.contains(query, ignoreCase = true) ||
              info.video.path.contains(query, ignoreCase = true)
          }
        } else {
          sortedVideosWithInfo
        }
      }
    val isSorting = videos.isNotEmpty() && sortedVideosWithInfo.isEmpty()

    LaunchedEffect(isSearching) {
      if (isSearching) {
        searchFocusRequester.requestFocus()
        keyboardController?.show()
      }
    }

    // Selection manager
    val selectionManager =
      rememberSelectionManager(
        items = sortedVideosWithInfo.map { it.video },
        getId = { it.id },
        onDeleteItems = { items, _ -> viewModel.deleteVideos(items) },
        onRenameItem = { video, newName -> viewModel.renameVideo(video, newName) },
        onOperationComplete = { viewModel.refresh() },
      )

    // UI State
    val isRefreshing = remember { mutableStateOf(false) }
    val sortDialogOpen = rememberSaveable { mutableStateOf(false) }
    val deleteDialogOpen = rememberSaveable { mutableStateOf(false) }
    val renameDialogOpen = rememberSaveable { mutableStateOf(false) }
    val addToPlaylistDialogOpen = rememberSaveable { mutableStateOf(false) }

    // Copy/Move state
    val folderPickerOpen = rememberSaveable { mutableStateOf(false) }
    val operationType = remember { mutableStateOf<CopyPasteOps.OperationType?>(null) }
    val progressDialogOpen = rememberSaveable { mutableStateOf(false) }
    val operationProgress by CopyPasteOps.operationProgress.collectAsState()
    val treePickerLauncher =
      rememberLauncherForActivityResult(OpenDocumentTreeContract()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val selectedVideos = selectionManager.getSelectedItems()
        if (selectedVideos.isEmpty() || operationType.value == null) return@rememberLauncherForActivityResult

        runCatching {
          context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
          )
        }

        progressDialogOpen.value = true
        coroutineScope.launch {
          when (operationType.value) {
            is CopyPasteOps.OperationType.Copy -> {
              CopyPasteOps.copyFilesToTreeUri(context, selectedVideos, uri)
            }

            is CopyPasteOps.OperationType.Move -> {
              CopyPasteOps.moveFilesToTreeUri(context, selectedVideos, uri)
            }

            else -> {}
          }
        }
      }

    // Private space state
    val movingToPrivateSpace = rememberSaveable { mutableStateOf(false) }
    val showPrivateSpaceCompletionDialog = rememberSaveable { mutableStateOf(false) }
    val privateSpaceMovedCount = remember { mutableIntStateOf(0) }

    val displayFolderName =
      if (isAllVideos) {
        HomeViewMode.AllVideos.displayName
      } else {
        videos.firstOrNull()?.bucketDisplayName ?: folderName
      }

    // FAB visibility state
    val isFabVisible = remember { mutableStateOf(true) }

    // Bottom bar animation state
    var showFloatingBottomBar by remember { mutableStateOf(false) }
    val animationDuration = 300

    // Handle selection mode changes with animation
    LaunchedEffect(selectionManager.isInSelectionMode) {
      if (selectionManager.isInSelectionMode) {
        // Entering selection mode: Show floating bar immediately
        showFloatingBottomBar = true
      } else {
        // Exiting selection mode: Hide floating bar
        showFloatingBottomBar = false
      }
    }

    // All Videos is hosted inside MainScreen's Scaffold. Hide the bottom navigation
    // while selecting so the floating selection actions stay visible.
    LaunchedEffect(isAllVideos, selectionManager.isInSelectionMode) {
      if (isAllVideos) {
        MainScreen.updateBottomBarVisibility(!selectionManager.isInSelectionMode)
        MainScreen.updateSelectionState(
          isInSelectionMode = selectionManager.isInSelectionMode,
          isOnlyVideosSelected = selectionManager.isInSelectionMode,
          selectionManager = selectionManager.takeIf { selectionManager.isInSelectionMode },
        )
      }
    }

    DisposableEffect(isAllVideos) {
      onDispose {
        if (isAllVideos) {
          MainScreen.updateSelectionState(false, false, null)
          MainScreen.updateBottomBarVisibility(true)
        }
      }
    }

    // Predictive back: close search first, then clear selection as before
    BackHandler(enabled = selectionManager.isInSelectionMode || isSearching) {
      if (isSearching) {
        isSearching = false
        searchFieldState.clearText()
      } else {
        selectionManager.clear()
      }
    }

    // Listen for lifecycle resume events to refresh playback progress when returning from player
    DisposableEffect(lifecycleOwner) {
      // The all-videos view can enter composition after MainScreen is already RESUMED.
      // Only skip the initial resume when the screen is being newly shown.
      var isFirstResume = !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
      val observer =
        LifecycleEventObserver { _, event ->
          if (event == Lifecycle.Event.ON_RESUME) {
            if (isFirstResume) {
              isFirstResume = false
            } else {
              viewModel.refreshPlaybackInfo()
            }
          }
        }
      lifecycleOwner.lifecycle.addObserver(observer)
      onDispose {
        lifecycleOwner.lifecycle.removeObserver(observer)
      }
    }

    Scaffold(
      topBar = {
        if (isSearching) {
          SearchBar(
            inputField = {
              SearchBarDefaults.InputField(
                state = searchFieldState,
                onSearch = { query -> searchHistoryRepository.record(query) },
                expanded = false,
                onExpandedChange = { },
                placeholder = { Text("Search all videos...") },
                leadingIcon = {
                  Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = "Search",
                  )
                },
                trailingIcon = {
                  IconButton(
                    onClick = {
                      isSearching = false
                      searchFieldState.clearText()
                    },
                  ) {
                    Icon(
                      imageVector = Icons.Filled.Close,
                      contentDescription = "Cancel",
                    )
                  }
                },
                modifier = Modifier.focusRequester(searchFocusRequester),
              )
            },
            expanded = false,
            onExpandedChange = { },
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp),
            shape = RoundedCornerShape(28.dp),
            tonalElevation = 6.dp,
          ) { }
        } else {
          BrowserTopBar(
            title = displayFolderName,
            isInSelectionMode = selectionManager.isInSelectionMode,
            selectedCount = selectionManager.selectedCount,
            totalCount = visibleVideosWithInfo.size,
            onBackClick = if (isAllVideos) {
              null
            } else {
              {
                if (selectionManager.isInSelectionMode) {
                  selectionManager.clear()
                } else {
                  backstack.removeLastOrNull()
                }
              }
            },
            onCancelSelection = { selectionManager.clear() },
            onSortClick = { sortDialogOpen.value = true },
            onSearchClick = if (isAllVideos) {
              { isSearching = true }
            } else {
              null
            },
            onSettingsClick = {
              backstack.add(app.marlboroadvance.mpvex.ui.preferences.PreferencesScreen)
            },
            additionalActions = {
              if (isAllVideos) {
                HomeViewModeToggleButton(
                  currentMode = HomeViewMode.AllVideos,
                  onModeChange = { browserPreferences.homeViewMode.set(it) },
                )
              }
            },
            isSingleSelection = selectionManager.isSingleSelection,
            onInfoClick = {
              if (selectionManager.isSingleSelection) {
                val video = selectionManager.getSelectedItems().firstOrNull()
                if (video != null) {
                  val intent = Intent(context, app.marlboroadvance.mpvex.ui.mediainfo.MediaInfoActivity::class.java)
                  intent.action = Intent.ACTION_VIEW
                  intent.data = video.uri
                  context.startActivity(intent)
                  selectionManager.clear()
                }
              }
            },
            onShareClick = { selectionManager.shareSelected() },
            onPlayClick = { selectionManager.playSelected(if (isAllVideos) "all_videos" else null) },
            onSelectAll = { selectionManager.selectAll() },
            onInvertSelection = { selectionManager.invertSelection() },
            onDeselectAll = { selectionManager.clear() },
            onAddToPlaylistClick = if (!BuildConfig.ENABLE_UPDATE_FEATURE) {
              { addToPlaylistDialogOpen.value = true }
            } else null,
          )
        }
      },
      floatingActionButton = {
        val navigationBarHeight = app.marlboroadvance.mpvex.ui.browser.LocalNavigationBarHeight.current
        if (visibleVideosWithInfo.isNotEmpty() && !isShowingSearchHistory) {
          TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text("Play recently played or first video") } },
            state = rememberTooltipState(),
          ) {
            FloatingActionButton(
              modifier = Modifier
                .windowInsetsPadding(WindowInsets.systemBars)
                .padding(bottom = navigationBarHeight)
                .animateFloatingActionButton(
                  visible = !selectionManager.isInSelectionMode && isFabVisible.value,
                  alignment = Alignment.BottomEnd,
                ),
              onClick = {
                if (isSearching && searchQuery.isNotBlank()) {
                  searchHistoryRepository.record(searchQuery)
                }
                coroutineScope.launch {
                  if (isAllVideos) {
                    val lastPlayed = RecentlyPlayedOps.getRecentlyPlayed(limit = 1).firstOrNull()
                    val lastPlayedInView =
                      lastPlayed?.filePath?.let { path ->
                        visibleVideosWithInfo.firstOrNull { it.video.path == path }?.video
                      }
                    MediaUtils.playFile(
                      lastPlayedInView ?: visibleVideosWithInfo.first().video,
                      context,
                      "all_videos",
                    )
                  } else {
                    val folderPath = sortedVideosWithInfo.firstOrNull()?.video?.path?.let { File(it).parent } ?: ""
                    val recentlyPlayedVideos = RecentlyPlayedOps.getRecentlyPlayed(limit = 100)
                    val lastPlayedInFolder = recentlyPlayedVideos.firstOrNull {
                      File(it.filePath).parent == folderPath
                    }

                    if (lastPlayedInFolder != null) {
                      MediaUtils.playFile(lastPlayedInFolder.filePath, context, "recently_played_button")
                    } else {
                      MediaUtils.playFile(sortedVideosWithInfo.first().video, context, "first_video_button")
                    }
                  }
                }
              },
            ) {
              Icon(Icons.Filled.PlayArrow, contentDescription = "Play recently played or first video")
            }
          }
        }
      }
    ) { padding ->
      val autoScrollToLastPlayed by browserPreferences.autoScrollToLastPlayed.collectAsState()
      
      Box(modifier = Modifier.fillMaxSize()) {
        if (isShowingSearchHistory) {
          SearchHistoryPanel(
            history = searchHistory,
            onQueryClick = { query ->
              searchFieldState.setTextAndPlaceCursorAtEnd(query)
              searchHistoryRepository.record(query)
            },
            onClearAll = { searchHistoryRepository.clear() },
            bottomPadding = navigationBarHeight,
            modifier = Modifier.padding(padding),
          )
        } else {
          // Preserve the list/grid scroll state while the history panel replaces the list.
          saveableStateHolder.SaveableStateProvider("video_list") {
            VideoListContent(
              folderId = bucketId ?: "all_videos",
              videosWithInfo = visibleVideosWithInfo,
              isLoading = isLoading,
              hasCompletedInitialLoad = hasCompletedInitialLoad,
              isRefreshing = isRefreshing,
              recentlyPlayedFilePath = lastPlayedInFolderPath ?: recentlyPlayedFilePath,
              videosWereDeletedOrMoved = videosWereDeletedOrMoved,
              autoScrollToLastPlayed = autoScrollToLastPlayed,
              onRefresh = { viewModel.refresh() },
              selectionManager = selectionManager,
              onVideoClick = { video ->
                if (selectionManager.isInSelectionMode) {
                  selectionManager.toggle(video)
                } else {
                  if (isSearching && searchQuery.isNotBlank()) {
                    searchHistoryRepository.record(searchQuery)
                  }
                  // Always use MediaUtils.playFile which lets PlayerActivity auto-generate playlist
                  // This avoids TransactionTooLargeException from passing large playlists
                  // PlayerActivity will auto-generate playlist from folder if playlistMode is enabled
                  MediaUtils.playFile(video, context, if (isAllVideos) "all_videos" else "video_list")
                }
              },
              onVideoLongClick = { video -> if (!isSearching) selectionManager.toggle(video) },
              isFabVisible = isFabVisible,
              modifier = Modifier.padding(padding),
              showFloatingBottomBar = showFloatingBottomBar,
              isSorting = isSorting,
              selectionDisabled = isSearching,
              emptyTitle = if (isSearching) "No results found" else if (isAllVideos) "No videos found" else "No videos in this folder",
              emptyMessage = if (isSearching) "Try a different search." else if (isAllVideos) "Videos on your device will appear here" else "Videos you add to this folder will appear here",
            )
          }
        }
        
        // Floating Material 3 Button Group overlay with animation
        // Play Store gating is intentionally bypassed here.
        AnimatedVisibility(
          visible = showFloatingBottomBar,
          enter = slideInVertically(
            animationSpec = tween(durationMillis = animationDuration),
            initialOffsetY = { fullHeight -> fullHeight }
          ),
          exit = slideOutVertically(
            animationSpec = tween(durationMillis = animationDuration),
            targetOffsetY = { fullHeight -> fullHeight }
          ),
          modifier = Modifier.align(Alignment.BottomCenter)
        ) {
          BrowserBottomBar(
            isSelectionMode = true,
            onCopyClick = {
              operationType.value = CopyPasteOps.OperationType.Copy
              if (CopyPasteOps.canUseDirectFileOperations()) {
                folderPickerOpen.value = true
              } else {
                treePickerLauncher.launch(null)
              }
            },
            onMoveClick = {
              operationType.value = CopyPasteOps.OperationType.Move
              if (CopyPasteOps.canUseDirectFileOperations()) {
                folderPickerOpen.value = true
              } else {
                treePickerLauncher.launch(null)
              }
            },
            onRenameClick = { renameDialogOpen.value = true },
            onDeleteClick = { deleteDialogOpen.value = true },
            onAddToPlaylistClick = { addToPlaylistDialogOpen.value = true },
            showRename = selectionManager.isSingleSelection
          )
        }
      }

      // Sort Dialog
      VideoSortDialog(
        isOpen = sortDialogOpen.value,
        onDismiss = { sortDialogOpen.value = false },
        sortType = videoSortType,
        sortOrder = videoSortOrder,
        onSortTypeChange = { browserPreferences.videoSortType.set(it) },
        onSortOrderChange = { browserPreferences.videoSortOrder.set(it) },
        onRefresh = { viewModel.refresh() },
        showFolderOptions = !isAllVideos,
      )

      // Delete Dialog
      DeleteConfirmationDialog(
        isOpen = deleteDialogOpen.value,
        onDismiss = { deleteDialogOpen.value = false },
        onConfirm = { selectionManager.deleteSelected() },
        itemType = "video",
        itemCount = selectionManager.selectedCount,
        itemNames = selectionManager.getSelectedItems().map { it.displayName },
      )

      // Rename Dialog
      if (renameDialogOpen.value && selectionManager.isSingleSelection) {
        val video = selectionManager.getSelectedItems().firstOrNull()
        if (video != null) {
          val baseName = video.displayName.substringBeforeLast('.')
          val extension = "." + video.displayName.substringAfterLast('.', "")
          RenameDialog(
            isOpen = true,
            onDismiss = { renameDialogOpen.value = false },
            onConfirm = { newName -> selectionManager.renameSelected(newName) },
            currentName = baseName,
            itemType = "file",
            extension = if (extension != ".") extension else null,
          )
        }
      }

      // Folder Picker Dialog
      FolderPickerDialog(
        isOpen = folderPickerOpen.value,
        currentPath =
          if (isAllVideos) {
            Environment.getExternalStorageDirectory().absolutePath
          } else {
            videos.firstOrNull()?.let { File(it.path).parent }
              ?: Environment.getExternalStorageDirectory().absolutePath
          },
        onDismiss = { folderPickerOpen.value = false },
        onFolderSelected = { destinationPath ->
          folderPickerOpen.value = false
          val selectedVideos = selectionManager.getSelectedItems()
          if (selectedVideos.isNotEmpty() && operationType.value != null) {
            progressDialogOpen.value = true
            coroutineScope.launch {
              when (operationType.value) {
                is CopyPasteOps.OperationType.Copy -> {
                  CopyPasteOps.copyFiles(context, selectedVideos, destinationPath)
                }

                is CopyPasteOps.OperationType.Move -> {
                  CopyPasteOps.moveFiles(context, selectedVideos, destinationPath)
                }

                else -> {}
              }
            }
          }
        },
      )

      // File Operation Progress Dialog
      if (operationType.value != null) {
        FileOperationProgressDialog(
          isOpen = progressDialogOpen.value,
          operationType = operationType.value!!,
          progress = operationProgress,
          onCancel = {
            CopyPasteOps.cancelOperation()
          },
          onDismiss = {
            progressDialogOpen.value = false
            // Set flag if move operation was successful
            if (operationType.value is CopyPasteOps.OperationType.Move &&
              operationProgress.isComplete &&
              operationProgress.error == null
            ) {
              viewModel.setVideosWereDeletedOrMoved()
            }
            operationType.value = null
            selectionManager.clear()
            viewModel.refresh()
          },
        )
      }

      // Private Space Loading Dialog
      LoadingDialog(
        isOpen = movingToPrivateSpace.value,
        message = "Moving to private space...",
      )

      // Private Space Completion Dialog
      if (showPrivateSpaceCompletionDialog.value) {
        androidx.compose.material3.AlertDialog(
          onDismissRequest = { showPrivateSpaceCompletionDialog.value = false },
          title = {
            Text(
              text = "Moved to Private Space",
              style = MaterialTheme.typography.headlineSmall,
            )
          },
          text = {
            Text(
              text =
                "Successfully moved ${privateSpaceMovedCount.intValue} video(s) to private space.\n\n" +
                  "To access private space, long press on the app name at the top of the main screen.",
              style = MaterialTheme.typography.bodyMedium,
            )
          },
          confirmButton = {
            androidx.compose.material3.Button(
              onClick = { showPrivateSpaceCompletionDialog.value = false },
            ) {
              Text("Close")
            }
          },
        )
      }

      // Add to Playlist Dialog
      AddToPlaylistDialog(
        isOpen = addToPlaylistDialogOpen.value,
        videos = selectionManager.getSelectedItems(),
        onDismiss = { addToPlaylistDialogOpen.value = false },
        onSuccess = {
          selectionManager.clear()
          viewModel.refresh()
        },
      )
    }
  }
}

@Composable
private fun VideoListContent(
  folderId: String,
  videosWithInfo: List<VideoWithPlaybackInfo>,
  isLoading: Boolean,
  hasCompletedInitialLoad: Boolean,
  isRefreshing: androidx.compose.runtime.MutableState<Boolean>,
  recentlyPlayedFilePath: String?,
  videosWereDeletedOrMoved: Boolean,
  autoScrollToLastPlayed: Boolean,
  onRefresh: suspend () -> Unit,
  selectionManager: SelectionManager<Video, Long>,
  onVideoClick: (Video) -> Unit,
  onVideoLongClick: (Video) -> Unit,
  isFabVisible: androidx.compose.runtime.MutableState<Boolean>,
  modifier: Modifier = Modifier,
  showFloatingBottomBar: Boolean = false,
  isSorting: Boolean = false,
  emptyTitle: String = "No videos in this folder",
  emptyMessage: String = "Videos you add to this folder will appear here",
  selectionDisabled: Boolean = false,
) {
  val thumbnailRepository = koinInject<ThumbnailRepository>()
  val gesturePreferences = koinInject<GesturePreferences>()
  val browserPreferences = koinInject<BrowserPreferences>()
  val mediaLayoutMode by browserPreferences.mediaLayoutMode.collectAsState()
  val videoGridColumnsPortrait by browserPreferences.videoGridColumnsPortrait.collectAsState()
  val videoGridColumnsLandscape by browserPreferences.videoGridColumnsLandscape.collectAsState()
  val configuration = androidx.compose.ui.platform.LocalConfiguration.current
  val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
  val videoGridColumns = if (isLandscape) videoGridColumnsLandscape else videoGridColumnsPortrait
  val tapThumbnailToSelect by gesturePreferences.tapThumbnailToSelect.collectAsState()
  val showSubtitleIndicator by browserPreferences.showSubtitleIndicator.collectAsState()
  val showVideoThumbnails by browserPreferences.showVideoThumbnails.collectAsState()
  val density = LocalDensity.current
  val navigationBarHeight = app.marlboroadvance.mpvex.ui.browser.LocalNavigationBarHeight.current
  // Must match the thumbnail size logic inside `VideoCard` for this screen,
  // otherwise the cache keys won't line up and the UI won't receive updates.
  val thumbWidthDp = if (mediaLayoutMode == MediaLayoutMode.GRID) 160.dp else 128.dp
  val aspect = 16f / 9f
  val thumbWidthPx = with(density) { thumbWidthDp.roundToPx() }
  val thumbHeightPx = (thumbWidthPx / aspect).roundToInt()

  LaunchedEffect(folderId, showVideoThumbnails, videosWithInfo.size, thumbWidthPx, thumbHeightPx) {
    if (showVideoThumbnails && videosWithInfo.isNotEmpty()) {
      kotlinx.coroutines.delay(350)
      thumbnailRepository.startFolderThumbnailGeneration(
        folderId = folderId,
        videos = videosWithInfo.map { it.video },
        widthPx = thumbWidthPx,
        heightPx = thumbHeightPx,
      )
    }
  }

  val showLoading = (isLoading || isSorting) && videosWithInfo.isEmpty()
  val showEmpty = videosWithInfo.isEmpty() && !isLoading && (hasCompletedInitialLoad || videosWereDeletedOrMoved)

  when {
    showLoading -> {
      Box(
        modifier = modifier
          .fillMaxSize()
          .padding(bottom = 80.dp), // Account for bottom navigation bar
        contentAlignment = Alignment.Center,
      ) {
        FrameDrivenSpinner()
      }
    }

    showEmpty -> {
      Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
      ) {
        EmptyState(
          icon = Icons.Filled.VideoLibrary,
          title = emptyTitle,
          message = emptyMessage,
        )
      }
    }

    else -> {
      val rememberedListIndex = rememberSaveable { mutableIntStateOf(0) }
      val rememberedListOffset = rememberSaveable { mutableIntStateOf(0) }
      val rememberedGridIndex = rememberSaveable { mutableIntStateOf(0) }
      val rememberedGridOffset = rememberSaveable { mutableIntStateOf(0) }
      
      val initialListIndex = if (rememberedListIndex.intValue > 0) {
          rememberedListIndex.intValue
      } else if (autoScrollToLastPlayed && recentlyPlayedFilePath != null && videosWithInfo.isNotEmpty()) {
          var foundIndex = 0
          for (i in videosWithInfo.indices) {
              if (videosWithInfo[i].video.path == recentlyPlayedFilePath) {
                  foundIndex = i
                  break
              }
          }
          foundIndex
      } else 0
      
      val initialGridIndex = if (rememberedGridIndex.intValue > 0) {
          rememberedGridIndex.intValue
      } else if (autoScrollToLastPlayed && recentlyPlayedFilePath != null && videosWithInfo.isNotEmpty()) {
          var foundIndex = 0
          for (i in videosWithInfo.indices) {
              if (videosWithInfo[i].video.path == recentlyPlayedFilePath) {
                  foundIndex = i
                  break
              }
          }
          foundIndex
      } else 0
      
      val listState = rememberLazyListState(
          initialFirstVisibleItemIndex = initialListIndex,
          initialFirstVisibleItemScrollOffset = rememberedListOffset.intValue
      )
      
      val gridState = rememberLazyGridState(
          initialFirstVisibleItemIndex = initialGridIndex,
          initialFirstVisibleItemScrollOffset = rememberedGridOffset.intValue
      )
      
      LaunchedEffect(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) {
          rememberedListIndex.intValue = listState.firstVisibleItemIndex
          rememberedListOffset.intValue = listState.firstVisibleItemScrollOffset
      }
      
      LaunchedEffect(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset) {
          rememberedGridIndex.intValue = gridState.firstVisibleItemIndex
          rememberedGridOffset.intValue = gridState.firstVisibleItemScrollOffset
      }

      FabScrollHelper.trackScrollForFabVisibility(
        listState = listState,
        gridState = if (mediaLayoutMode == MediaLayoutMode.GRID) gridState else null,
        isFabVisible = isFabVisible,
        expanded = false,
        onExpandedChange = {},
      )
      
      val coroutineScope = rememberCoroutineScope()

      val hasEnoughItems = videosWithInfo.size > 20

      val isScrolling =
        if (mediaLayoutMode == MediaLayoutMode.GRID) gridState.isScrollInProgress
        else listState.isScrollInProgress
      val firstVisibleIndex =
        if (mediaLayoutMode == MediaLayoutMode.GRID) gridState.firstVisibleItemIndex
        else listState.firstVisibleItemIndex
      val firstVisibleOffset =
        if (mediaLayoutMode == MediaLayoutMode.GRID) gridState.firstVisibleItemScrollOffset
        else listState.firstVisibleItemScrollOffset

      // 40 dp draggable strip at the end: 16 dp inset + 8 dp thumb + 16 dp.
      // Tapping anywhere on it jumps straight to that position.
      val scrollbarVisible = rememberScrollbarVisible(
        enabled = hasEnoughItems,
        isScrolling = isScrolling,
        firstVisibleIndex = firstVisibleIndex,
        firstVisibleOffset = firstVisibleOffset,
      )

      val scrollbarSettings = ScrollbarSettings(
        alwaysShowScrollbar = scrollbarVisible,
        scrollbarPadding = 16.dp,
        thumbThickness = 8.dp,
        thumbUnselectedColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
        thumbSelectedColor = MaterialTheme.colorScheme.primary,
        selectionMode = ScrollbarSelectionMode.Full,
        selectionActionable = ScrollbarSelectionActionable.WhenVisible,
        hideDelayMillis = 0, // Visibility is timed above; the library only fades.
        durationAnimationMillis = 300,
      )

      PullRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        listState = listState,
        modifier = modifier.fillMaxSize(),
      ) {

        val columns = when (mediaLayoutMode) {
          MediaLayoutMode.LIST -> 1
          MediaLayoutMode.GRID -> videoGridColumns
        }

        if (mediaLayoutMode == MediaLayoutMode.GRID) {
          Box(
            modifier = Modifier
              .fillMaxSize()
              .padding(bottom = navigationBarHeight)
          ) {
            LazyVerticalGrid(
              columns = GridCells.Fixed(columns),
              state = gridState,
              modifier = Modifier.fillMaxSize(),
              contentPadding = PaddingValues(
                start = 8.dp,
                end = 8.dp,
                bottom = if (showFloatingBottomBar) 88.dp else 16.dp
              ),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
            items(
              count = videosWithInfo.size,
              key = { index -> "${videosWithInfo[index].video.id}_${videosWithInfo[index].video.path}" },
            ) { index ->
              val videoWithInfo = videosWithInfo[index]
              val isRecentlyPlayed = recentlyPlayedFilePath?.let { videoWithInfo.video.path == it } ?: false

              VideoCard(
                video = videoWithInfo.video,
                progressPercentage = videoWithInfo.progressPercentage,
                isRecentlyPlayed = isRecentlyPlayed,
                isSelected = selectionManager.isSelected(videoWithInfo.video),
                isOldAndUnplayed = videoWithInfo.isOldAndUnplayed,
                isWatched = videoWithInfo.isWatched,
                onClick = { onVideoClick(videoWithInfo.video) },
                onLongClick = { onVideoLongClick(videoWithInfo.video) },
                onThumbClick = if (tapThumbnailToSelect && !selectionDisabled) {
                  { onVideoLongClick(videoWithInfo.video) }
                } else {
                  { onVideoClick(videoWithInfo.video) }
                },
                isGridMode = mediaLayoutMode == MediaLayoutMode.GRID,
                gridColumns = videoGridColumns,
                showSubtitleIndicator = showSubtitleIndicator,
                allowThumbnailGeneration = false,
              )
            }
            }
            if (hasEnoughItems) {
              VideoScrollbarTrack(
                visible = scrollbarVisible,
                settings = scrollbarSettings,
                modifier = Modifier.align(Alignment.CenterEnd),
              )
              InternalLazyVerticalGridScrollbar(
                state = gridState,
                modifier = Modifier.matchParentSize(),
                settings = scrollbarSettings,
                indicatorContent = { index, isThumbSelected ->
                  if (isThumbSelected) {
                    ScrollPositionIndicator(
                      index = index,
                      visibleCount = gridState.layoutInfo.visibleItemsInfo.size,
                      total = videosWithInfo.size,
                    )
                  }
                },
              )
            }
          }
        } else {
          Box(
            modifier = Modifier
              .fillMaxSize()
              .padding(bottom = navigationBarHeight)
          ) {
            LazyColumn(
              state = listState,
              modifier = Modifier.fillMaxSize(),
              contentPadding = PaddingValues(
                start = 8.dp,
                end = 8.dp,
                bottom = if (showFloatingBottomBar) 88.dp else 16.dp
              ),
            ) {
              items(
                count = videosWithInfo.size,
                key = { index -> "${videosWithInfo[index].video.id}_${videosWithInfo[index].video.path}" },
              ) { index ->
                val videoWithInfo = videosWithInfo[index]
                val isRecentlyPlayed = recentlyPlayedFilePath?.let { videoWithInfo.video.path == it } ?: false

                VideoCard(
                  video = videoWithInfo.video,
                  progressPercentage = videoWithInfo.progressPercentage,
                  isRecentlyPlayed = isRecentlyPlayed,
                  isSelected = selectionManager.isSelected(videoWithInfo.video),
                  isOldAndUnplayed = videoWithInfo.isOldAndUnplayed,
                  isWatched = videoWithInfo.isWatched,
                  onClick = { onVideoClick(videoWithInfo.video) },
                  onLongClick = { onVideoLongClick(videoWithInfo.video) },
                  onThumbClick = if (tapThumbnailToSelect && !selectionDisabled) {
                    { onVideoLongClick(videoWithInfo.video) }
                  } else {
                    { onVideoClick(videoWithInfo.video) }
                  },
                  isGridMode = false,
                  showSubtitleIndicator = showSubtitleIndicator,
                  allowThumbnailGeneration = false,
                )
              }
            }
            if (hasEnoughItems) {
              VideoScrollbarTrack(
                visible = scrollbarVisible,
                settings = scrollbarSettings,
                modifier = Modifier.align(Alignment.CenterEnd),
              )
              InternalLazyColumnScrollbar(
                state = listState,
                modifier = Modifier.matchParentSize(),
                settings = scrollbarSettings,
                indicatorContent = { index, isThumbSelected ->
                  if (isThumbSelected) {
                    ScrollPositionIndicator(
                      index = index,
                      visibleCount = listState.layoutInfo.visibleItemsInfo.size,
                      total = videosWithInfo.size,
                    )
                  }
                },
              )
            }
          }
        }
        }
      }
  }
}

/**
 * Tracks whether the scrubber should be shown: while scrolling and for five
 * seconds after the last scroll or thumb drag. Any visible-item change restarts
 * the countdown so dragging the thumb keeps it on screen.
 */
@Composable
private fun rememberScrollbarVisible(
  enabled: Boolean,
  isScrolling: Boolean,
  firstVisibleIndex: Int,
  firstVisibleOffset: Int,
): Boolean {
  var visible by remember { mutableStateOf(false) }
  LaunchedEffect(enabled, isScrolling, firstVisibleIndex, firstVisibleOffset) {
    when {
      !enabled -> visible = false
      isScrolling -> visible = true
      visible -> {
        delay(SCROLLBAR_VISIBLE_AFTER_SCROLL_MS)
        visible = false
      }
    }
  }
  return visible
}

/**
 * Full-height rail behind the scrubber so the scroll path is visible while it
 * is active. Its width, end inset, and fade duration follow [settings] so the
 * rail stays aligned with the thumb.
 */
@Composable
private fun VideoScrollbarTrack(
  visible: Boolean,
  settings: ScrollbarSettings,
  modifier: Modifier = Modifier,
) {
  val trackAlpha by animateFloatAsState(
    targetValue = if (visible) 1f else 0f,
    animationSpec = tween(durationMillis = settings.durationAnimationMillis),
    label = "scrollbarTrackAlpha",
  )
  Box(
    modifier = modifier
      .fillMaxHeight()
      .padding(end = settings.scrollbarPadding)
      .width(settings.thumbThickness)
      .clip(RoundedCornerShape(50))
      .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f * trackAlpha)),
  )
}

@Composable
private fun ScrollPositionIndicator(
  index: Int,
  visibleCount: Int,
  total: Int,
) {
  val position = (index + visibleCount).coerceIn(1, total.coerceAtLeast(1))
  Surface(
    modifier = Modifier.padding(end = 8.dp),
    shape = RoundedCornerShape(50),
    color = MaterialTheme.colorScheme.inverseSurface,
    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
    shadowElevation = 4.dp,
  ) {
    Text(
      text = "$position / $total",
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
      style = MaterialTheme.typography.labelLarge,
    )
  }
}

/**
 * A looping loading spinner driven by frame time rather than [androidx.compose.animation.core.InfiniteTransition].
 * It keeps rotating even when the system animator duration scale is 0.
 */
@Composable
private fun FrameDrivenSpinner(modifier: Modifier = Modifier) {
  var angle by remember { mutableFloatStateOf(-90f) }
  val spinnerColor = MaterialTheme.colorScheme.primary
  LaunchedEffect(Unit) {
    var previousFrameNanos = 0L
    while (true) {
      withFrameNanos { frameNanos ->
        if (previousFrameNanos != 0L) {
          val elapsedMillis = (frameNanos - previousFrameNanos) / 1_000_000f
          angle = (angle + elapsedMillis * 360f / 1000f) % 360f
        }
        previousFrameNanos = frameNanos
      }
    }
  }
  Canvas(modifier = modifier.size(48.dp)) {
    drawArc(
      color = spinnerColor,
      startAngle = angle,
      sweepAngle = 270f,
      useCenter = false,
      style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
    )
  }
}

@Composable
private fun VideoSortDialog(
  isOpen: Boolean,
  onDismiss: () -> Unit,
  sortType: VideoSortType,
  sortOrder: SortOrder,
  onSortTypeChange: (VideoSortType) -> Unit,
  onSortOrderChange: (SortOrder) -> Unit,
  onRefresh: () -> Unit = {},
  showFolderOptions: Boolean = true,
) {
  val browserPreferences = koinInject<BrowserPreferences>()
  val videoGridColumnsPortrait by browserPreferences.videoGridColumnsPortrait.collectAsState()
  val videoGridColumnsLandscape by browserPreferences.videoGridColumnsLandscape.collectAsState()
  val folderGridColumnsPortrait by browserPreferences.folderGridColumnsPortrait.collectAsState()
  val folderGridColumnsLandscape by browserPreferences.folderGridColumnsLandscape.collectAsState()

  val configuration = androidx.compose.ui.platform.LocalConfiguration.current
  val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

  val videoGridColumns = if (isLandscape) videoGridColumnsLandscape else videoGridColumnsPortrait
  val folderGridColumns = if (isLandscape) folderGridColumnsLandscape else folderGridColumnsPortrait
  val appearancePreferences = koinInject<AppearancePreferences>()
  val showThumbnails by browserPreferences.showVideoThumbnails.collectAsState()
  val showSizeChip by browserPreferences.showSizeChip.collectAsState()
  val showResolutionChip by browserPreferences.showResolutionChip.collectAsState()
  val showFramerateInResolution by browserPreferences.showFramerateInResolution.collectAsState()
  val showProgressBar by browserPreferences.showProgressBar.collectAsState()
  val showDateChip by browserPreferences.showDateChip.collectAsState()
  val showSubtitleIndicator by browserPreferences.showSubtitleIndicator.collectAsState()
  val unlimitedNameLines by appearancePreferences.unlimitedNameLines.collectAsState()
  val mediaLayoutMode by browserPreferences.mediaLayoutMode.collectAsState()
  val folderViewMode by browserPreferences.folderViewMode.collectAsState()

  val folderGridColumnSelector = if (showFolderOptions && mediaLayoutMode == MediaLayoutMode.GRID) {
    GridColumnSelector(
      label = "Folder Grid Columns (${if (isLandscape) "Landscape" else "Portrait"})",
      currentValue = folderGridColumns,
      onValueChange = {
        if (isLandscape) browserPreferences.folderGridColumnsLandscape.set(it)
        else browserPreferences.folderGridColumnsPortrait.set(it)
      },
      valueRange = if (isLandscape) 3f..5f else 2f..4f,
      steps = if (isLandscape) 1 else 1,
    )
  } else null

  val videoGridColumnSelector = if (mediaLayoutMode == MediaLayoutMode.GRID) {
    GridColumnSelector(
      label = "Grid Columns (${if (isLandscape) "Landscape" else "Portrait"})",
      currentValue = videoGridColumns,
      onValueChange = {
        if (isLandscape) browserPreferences.videoGridColumnsLandscape.set(it)
        else browserPreferences.videoGridColumnsPortrait.set(it)
      },
      valueRange = if (isLandscape) 3f..5f else 1f..3f,
      steps = if (isLandscape) 1 else 1,
    )
  } else null

  SortDialog(
    isOpen = isOpen,
    onDismiss = onDismiss,
    title = "Sort & View Options",
    sortType = sortType.displayName,
    onSortTypeChange = { typeName ->
      VideoSortType.entries.find { it.displayName == typeName }?.let(onSortTypeChange)
    },
    sortOrderAsc = sortOrder.isAscending,
    onSortOrderChange = { isAsc ->
      onSortOrderChange(if (isAsc) SortOrder.Ascending else SortOrder.Descending)
    },
    types =
      listOf(
        VideoSortType.Title.displayName,
        VideoSortType.Duration.displayName,
        VideoSortType.Date.displayName,
        VideoSortType.Size.displayName,
      ),
    icons =
      listOf(
        Icons.Filled.Title,
        Icons.Filled.AccessTime,
        Icons.Filled.CalendarToday,
        Icons.Filled.SwapVert,
      ),
    getLabelForType = { type, _ ->
      when (type) {
        VideoSortType.Title.displayName -> Pair("A-Z", "Z-A")
        VideoSortType.Duration.displayName -> Pair("Shortest", "Longest")
        VideoSortType.Date.displayName -> Pair("Oldest", "Newest")
        VideoSortType.Size.displayName -> Pair("Smallest", "Biggest")
        else -> Pair("Asc", "Desc")
      }
    },
    viewModeSelector =
      if (showFolderOptions) {
        ViewModeSelector(
          label = "View Mode",
          firstOptionLabel = "Folder",
          secondOptionLabel = "Tree",
          firstOptionIcon = Icons.Filled.ViewModule,
          secondOptionIcon = Icons.Filled.AccountTree,
          isFirstOptionSelected = folderViewMode == FolderViewMode.AlbumView,
          onViewModeChange = { isFirstOption ->
            browserPreferences.folderViewMode.set(
              if (isFirstOption) FolderViewMode.AlbumView else FolderViewMode.FileManager,
            )
          },
        )
      } else {
        null
      },
    layoutModeSelector = ViewModeSelector(
      label = "Layout",
      firstOptionLabel = "List",
      secondOptionLabel = "Grid",
      firstOptionIcon = Icons.AutoMirrored.Filled.ViewList,
      secondOptionIcon = Icons.Filled.GridView,
      isFirstOptionSelected = mediaLayoutMode == MediaLayoutMode.LIST,
      onViewModeChange = { isFirstOption ->
        browserPreferences.mediaLayoutMode.set(
          if (isFirstOption) MediaLayoutMode.LIST else MediaLayoutMode.GRID
        )
      },
    ),
    visibilityToggles =
      listOf(
        VisibilityToggle(
          label = "Thumbnails",
          checked = showThumbnails,
          onCheckedChange = { browserPreferences.showVideoThumbnails.set(it) },
        ),
        VisibilityToggle(
          label = "Subtitle Indicator",
          checked = showSubtitleIndicator,
          onCheckedChange = {
            browserPreferences.showSubtitleIndicator.set(it)
            app.marlboroadvance.mpvex.utils.media.MediaLibraryEvents.notifyChanged()
            onRefresh()
          },
        ),
        VisibilityToggle(
          label = "Full Name",
          checked = unlimitedNameLines,
          onCheckedChange = { appearancePreferences.unlimitedNameLines.set(it) },
        ),
        VisibilityToggle(
          label = "Size",
          checked = showSizeChip,
          onCheckedChange = { browserPreferences.showSizeChip.set(it) },
        ),
        VisibilityToggle(
          label = "Resolution",
          checked = showResolutionChip,
          onCheckedChange = { browserPreferences.showResolutionChip.set(it) },
        ),
        VisibilityToggle(
          label = "Framerate",
          checked = showFramerateInResolution,
          onCheckedChange = {
            browserPreferences.showFramerateInResolution.set(it)
            app.marlboroadvance.mpvex.utils.media.MediaLibraryEvents.notifyChanged()
            onRefresh()
          },
        ),
        VisibilityToggle(
          label = "Date",
          checked = showDateChip,
          onCheckedChange = { browserPreferences.showDateChip.set(it) },
        ),
      ),
    folderGridColumnSelector = folderGridColumnSelector,
    videoGridColumnSelector = videoGridColumnSelector,
  )
}
