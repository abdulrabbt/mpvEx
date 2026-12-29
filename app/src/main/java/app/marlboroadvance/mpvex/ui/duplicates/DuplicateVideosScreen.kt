package app.marlboroadvance.mpvex.ui.duplicates

import android.app.Application
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import app.marlboroadvance.mpvex.domain.media.model.Video
import app.marlboroadvance.mpvex.domain.thumbnail.ThumbnailRepository
import app.marlboroadvance.mpvex.preferences.BrowserPreferences
import app.marlboroadvance.mpvex.preferences.preference.collectAsState
import app.marlboroadvance.mpvex.presentation.Screen
import app.marlboroadvance.mpvex.ui.browser.components.BrowserTopBar
import app.marlboroadvance.mpvex.ui.browser.dialogs.DeleteConfirmationDialog
import app.marlboroadvance.mpvex.ui.browser.states.PermissionDeniedState
import app.marlboroadvance.mpvex.ui.utils.LocalBackStack
import app.marlboroadvance.mpvex.utils.media.MediaFormatUtils
import app.marlboroadvance.mpvex.utils.permission.PermissionUtils
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.PermissionStatus
import kotlinx.coroutines.flow.collect
import org.koin.compose.koinInject
import kotlinx.serialization.Serializable

private val THUMBNAIL_WIDTH = 96.dp
private val THUMBNAIL_ASPECT = 16f / 9f

private data class RemovableCopies(val bytes: Long, val count: Int)

/** Bytes/copies that can actually be removed from this group in the current mode. */
private fun DuplicateGroupUi.removableCopies(moveToTrash: Boolean): RemovableCopies {
  if (!moveToTrash) {
    return RemovableCopies(
      bytes = videos.sumOf { it.size } - videos.maxOf { it.size },
      count = videos.size - 1,
    )
  }
  val trashable = videos.filter { it.uri.scheme == "content" }
  if (trashable.isEmpty()) return RemovableCopies(0L, 0)
  val bytes =
    if (trashable.size == videos.size) {
      trashable.sumOf { it.size } - trashable.maxOf { it.size }
    } else {
      // An untrashable copy always remains, so every trashable copy can be removed.
      trashable.sumOf { it.size }
    }
  return RemovableCopies(bytes, trashable.size)
}

@Serializable
object DuplicateVideosScreen : Screen {
  @OptIn(ExperimentalPermissionsApi::class)
  @Composable
  override fun Content() {
    val permissionState = PermissionUtils.handleStoragePermission(onPermissionGranted = {})
    when (permissionState.status) {
      PermissionStatus.Granted -> DuplicateVideosContent()
      is PermissionStatus.Denied ->
        DuplicatePermissionContent(onRequestPermission = { permissionState.launchPermissionRequest() })
    }
  }
}

@Composable
private fun DuplicatePermissionContent(onRequestPermission: () -> Unit) {
  val backstack = LocalBackStack.current
  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    topBar = { DuplicateTopBar(onBack = { backstack.removeLastOrNull() }) },
  ) { padding ->
    PermissionDeniedState(onRequestPermission = onRequestPermission, modifier = Modifier.padding(padding))
  }
}

@Composable
private fun DuplicateTopBar(
  onBack: () -> Unit,
  onRefresh: (() -> Unit)? = null,
  refreshEnabled: Boolean = true,
) {
  BrowserTopBar(
    title = "Duplicates",
    isInSelectionMode = false,
    selectedCount = 0,
    totalCount = 0,
    onCancelSelection = {},
    onBackClick = onBack,
    additionalActions = {
      if (onRefresh != null) {
        IconButton(onClick = onRefresh, enabled = refreshEnabled) {
          Icon(
            imageVector = Icons.Filled.Refresh,
            contentDescription = "Scan again",
            modifier = Modifier.size(24.dp),
            tint =
              if (refreshEnabled) {
                MaterialTheme.colorScheme.secondary
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
              },
          )
        }
      }
    },
  )
}

@Composable
private fun DuplicateVideosContent() {
  val context = LocalContext.current
  val application = context.applicationContext as Application
  val viewModel: DuplicateVideosViewModel =
    viewModel(factory = DuplicateVideosViewModel.factory(application))
  val state by viewModel.uiState.collectAsState()
  val isDeleting by viewModel.isDeleting.collectAsState()
  val backstack = LocalBackStack.current
  val browserPreferences = koinInject<BrowserPreferences>()
  val showThumbnails by browserPreferences.showVideoThumbnails.collectAsState()
  var showDeleteDialog by rememberSaveable { mutableStateOf(false) }
  val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

  LaunchedEffect(viewModel) {
    viewModel.onScreenEntered()
  }

  DisposableEffect(lifecycleOwner) {
    // The ViewModel is activity-scoped, so validate cached results again when returning
    // from the background without cancelling a scan on configuration changes.
    var isFirstResume = !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    val observer =
      LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) {
          if (isFirstResume) {
            isFirstResume = false
          } else {
            viewModel.onScreenResumed()
          }
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(viewModel) {
    viewModel.messages.collect { message ->
      Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
  }

  val scanPossible =
    state is DuplicateVideosUiState.Intro ||
      state is DuplicateVideosUiState.Results ||
      state is DuplicateVideosUiState.Error
  val trashSupported = PermissionUtils.StorageOps.supportsSystemTrash
  val wasScanning = state is DuplicateVideosUiState.Scanning
  val hasSelection = ((state as? DuplicateVideosUiState.Results)?.selectedCount ?: 0) > 0
  val handleBack: () -> Unit = {
    // Never leave while a removal is in progress: the system prompt must stay on this screen.
    if (!isDeleting) {
      viewModel.onScreenLeft()
      backstack.removeLastOrNull()
    }
  }
  val dialogEligible =
    (state as? DuplicateVideosUiState.Results)?.canDelete == true && !isDeleting

  BackHandler(enabled = wasScanning || hasSelection || isDeleting) { handleBack() }

  LaunchedEffect(dialogEligible) {
    if (!dialogEligible) showDeleteDialog = false
  }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    topBar = {
      DuplicateTopBar(
        onBack = handleBack,
        onRefresh = { viewModel.startScan() },
        refreshEnabled = scanPossible && !isDeleting,
      )
    },
  ) { padding ->
    Box(modifier = Modifier.fillMaxSize().padding(padding)) {
      when (val current = state) {
        DuplicateVideosUiState.Loading -> LoadingContent()

        DuplicateVideosUiState.Intro ->
          IntroContent(onScan = viewModel::startScan, moveToTrash = trashSupported)

        is DuplicateVideosUiState.Scanning ->
          ScanningContent(state = current, onCancel = viewModel::cancelScan)

        is DuplicateVideosUiState.Results ->
          if (current.groups.isEmpty()) {
            EmptyResultsContent(
              skippedCount = current.skippedCount,
              onScan = viewModel::startScan,
            )
          } else {
            ResultsContent(
              state = current,
              isDeleting = isDeleting,
              showThumbnails = showThumbnails,
              moveToTrash = trashSupported,
              onToggleSelection = viewModel::toggleSelection,
              onDeleteClick = { showDeleteDialog = true },
            )
          }

        is DuplicateVideosUiState.Error ->
          ErrorContent(message = current.message, onRetry = viewModel::startScan)
      }
    }
  }

  if (showDeleteDialog && dialogEligible) {
    val current = state as DuplicateVideosUiState.Results
    val selectedVideos =
      current.groups.flatMap { it.videos }.filter { it.path in current.selectedPaths }
    if (selectedVideos.isNotEmpty()) {
      val dismiss = { showDeleteDialog = false }
      val confirm = {
        showDeleteDialog = false
        viewModel.deleteSelected()
      }
      if (trashSupported) {
        MoveToTrashConfirmationDialog(
          itemCount = selectedVideos.size,
          onDismiss = dismiss,
          onConfirm = confirm,
        )
      } else {
        DeleteConfirmationDialog(
          isOpen = true,
          onDismiss = dismiss,
          onConfirm = confirm,
          itemType = "video",
          itemCount = selectedVideos.size,
          itemNames = selectedVideos.map { it.displayName },
        )
      }
    }
  }
}

@Composable
private fun MoveToTrashConfirmationDialog(
  itemCount: Int,
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
) {
  val itemText = if (itemCount == 1) "video" else "videos"
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = "Move $itemCount $itemText to Trash?",
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.Bold,
      )
    },
    confirmButton = {
      Button(
        onClick = {
          onConfirm()
          onDismiss()
        },
        colors =
          ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
          ),
        shape = MaterialTheme.shapes.extraLarge,
      ) {
        Text("Move to Trash", fontWeight = FontWeight.Bold)
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
      ) {
        Text("Cancel", fontWeight = FontWeight.Medium)
      }
    },
    containerColor = MaterialTheme.colorScheme.surface,
    tonalElevation = 6.dp,
    shape = MaterialTheme.shapes.extraLarge,
  )
}

@Composable
private fun LoadingContent() {
  Column(
    modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Surface(
      modifier = Modifier.size(72.dp),
      shape = RoundedCornerShape(24.dp),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
      Icon(
        imageVector = Icons.Filled.ContentCopy,
        contentDescription = null,
        modifier = Modifier.padding(20.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Spacer(modifier = Modifier.height(16.dp))
    Text(
      text = "Checking saved results…",
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
      color = MaterialTheme.colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
private fun IntroContent(
  onScan: () -> Unit,
  moveToTrash: Boolean,
) {
  Column(
    modifier =
      Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 32.dp, vertical = 24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Surface(
      modifier = Modifier.size(88.dp),
      shape = RoundedCornerShape(28.dp),
      color = MaterialTheme.colorScheme.primaryContainer,
    ) {
      Icon(
        imageVector = Icons.Filled.ContentCopy,
        contentDescription = null,
        modifier = Modifier.padding(24.dp),
        tint = MaterialTheme.colorScheme.onPrimaryContainer,
      )
    }
    Spacer(modifier = Modifier.height(24.dp))
    Text(
      text = "Find duplicate videos",
      style = MaterialTheme.typography.headlineSmall,
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )
    Spacer(modifier = Modifier.height(8.dp))
    Text(
      text = "Scan your library for exact copies. Files are matched by their content, so renamed copies are still found.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    Spacer(modifier = Modifier.height(10.dp))
    Text(
      text =
        if (moveToTrash) {
          "Copies are moved to Trash only after you choose and confirm."
        } else {
          "Nothing is deleted until you choose copies and confirm."
        },
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    Spacer(modifier = Modifier.height(24.dp))
    Button(
      onClick = onScan,
      shape = RoundedCornerShape(20.dp),
      contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
    ) {
      Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(modifier = Modifier.width(8.dp))
      Text("Scan videos", fontWeight = FontWeight.SemiBold)
    }
  }
}

@Composable
private fun ScanningContent(
  state: DuplicateVideosUiState.Scanning,
  onCancel: () -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Text(
      text = "Scanning for duplicates",
      style = MaterialTheme.typography.headlineSmall,
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )
    Spacer(modifier = Modifier.height(20.dp))
    if (state.total > 0) {
      LinearProgressIndicator(
        progress = { (state.processed.toFloat() / state.total).coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth(),
      )
    } else {
      LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
    Spacer(modifier = Modifier.height(12.dp))
    Text(
      text =
        if (state.total > 0) {
          "Hashing ${state.processed} of ${state.total} videos…"
        } else {
          "Looking for matching file sizes…"
        },
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    state.currentName?.let { name ->
      Spacer(modifier = Modifier.height(4.dp))
      Text(
        text = name,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Spacer(modifier = Modifier.height(24.dp))
    OutlinedButton(onClick = onCancel) { Text("Cancel") }
  }
}

@Composable
private fun ResultsContent(
  state: DuplicateVideosUiState.Results,
  isDeleting: Boolean,
  showThumbnails: Boolean,
  moveToTrash: Boolean,
  onToggleSelection: (String) -> Unit,
  onDeleteClick: () -> Unit,
) {
  val potentialSavings = state.groups.sumOf { group -> group.removableCopies(moveToTrash).bytes }
  val extraCopies = state.groups.sumOf { group -> group.removableCopies(moveToTrash).count }
  val hasUntrashableCopies =
    moveToTrash && state.groups.any { group -> group.videos.any { it.uri.scheme != "content" } }

  Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding =
        PaddingValues(
          start = 16.dp,
          end = 16.dp,
          top = 12.dp,
          bottom = 128.dp,
        ),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      item(key = "summary") {
        SummaryCard(
          potentialSavingsBytes = potentialSavings,
          groupCount = state.groups.size,
          extraCopies = extraCopies,
          moveToTrash = moveToTrash,
        )
      }
      item(key = "helper") { SelectionHelper(moveToTrash = moveToTrash) }
      if (hasUntrashableCopies) {
        item(key = "untrashable") { UntrashableNotice() }
      }
      if (state.skippedCount > 0) {
        item(key = "skipped") { SkippedNotice(state.skippedCount) }
      }
      items(items = state.groups, key = { it.sha256 }) { group ->
        DuplicateGroupCard(
          group = group,
          selectedPaths = state.selectedPaths,
          showThumbnails = showThumbnails,
          moveToTrash = moveToTrash,
          onToggleSelection = onToggleSelection,
        )
      }
    }

    BottomActionBar(
      state = state,
      isDeleting = isDeleting,
      moveToTrash = moveToTrash,
      onClick = onDeleteClick,
      modifier =
        Modifier
          .align(Alignment.BottomCenter)
          .padding(horizontal = 16.dp, vertical = 10.dp),
    )
  }
}

@Composable
private fun SummaryCard(
  potentialSavingsBytes: Long,
  groupCount: Int,
  extraCopies: Int,
  moveToTrash: Boolean,
) {
  val colors = MaterialTheme.colorScheme
  val gradient = Brush.linearGradient(listOf(colors.primaryContainer, colors.surfaceContainerHigh))
  val groupLabel = if (groupCount == 1) "group" else "groups"
  val copyLabel = if (extraCopies == 1) "copy" else "copies"

  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(26.dp),
    colors = CardDefaults.cardColors(containerColor = Color.Transparent),
  ) {
    Box(
      modifier =
        Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(26.dp))
          .background(gradient)
          .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
          modifier =
            Modifier
              .size(52.dp)
              .clip(RoundedCornerShape(18.dp))
              .background(colors.surfaceContainerLowest.copy(alpha = 0.35f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Filled.ContentCopy,
            contentDescription = null,
            tint = colors.onPrimaryContainer,
            modifier = Modifier.size(26.dp),
          )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Filled.CheckCircle,
              contentDescription = null,
              tint = colors.onPrimaryContainer,
              modifier = Modifier.size(14.dp),
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
              text = "SCAN COMPLETE",
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.SemiBold,
              letterSpacing = 1.sp,
              color = colors.onPrimaryContainer,
            )
          }
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text =
              when {
                moveToTrash && potentialSavingsBytes <= 0L -> "No trashable copies"
                moveToTrash -> "Trash up to ${MediaFormatUtils.formatFileSize(potentialSavingsBytes)}"
                else -> "Free up to ${MediaFormatUtils.formatFileSize(potentialSavingsBytes)}"
              },
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = colors.onPrimaryContainer,
          )
          Spacer(modifier = Modifier.height(2.dp))
          Text(
            text = "$groupCount $groupLabel · $extraCopies extra $copyLabel",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onPrimaryContainer.copy(alpha = 0.82f),
          )
        }
      }
    }
  }
}

@Composable
private fun SelectionHelper(moveToTrash: Boolean) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    verticalAlignment = Alignment.Top,
  ) {
    Icon(
      imageVector = Icons.Filled.VerifiedUser,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.padding(top = 2.dp).size(16.dp),
    )
    Spacer(modifier = Modifier.width(6.dp))
    Text(
      text =
        if (moveToTrash) {
          "Select the copies to move to Trash · at least one copy per group stays"
        } else {
          "Select the copies to remove · at least one copy per group stays"
        },
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
private fun UntrashableNotice() {
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(Icons.Filled.Warning, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(modifier = Modifier.width(8.dp))
      Text(
        text = "Some copies aren't in the media library and can't be moved to Trash.",
        style = MaterialTheme.typography.bodySmall,
      )
    }
  }
}

@Composable
private fun SkippedNotice(skippedCount: Int) {
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
    contentColor = MaterialTheme.colorScheme.onErrorContainer,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(Icons.Filled.Warning, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(modifier = Modifier.width(8.dp))
      Text(
        text =
          if (skippedCount == 1) {
            "1 video couldn't be read and was skipped."
          } else {
            "$skippedCount videos couldn't be read and were skipped."
          },
        style = MaterialTheme.typography.bodySmall,
      )
    }
  }
}

@Composable
private fun DuplicateGroupCard(
  group: DuplicateGroupUi,
  selectedPaths: Set<String>,
  showThumbnails: Boolean,
  moveToTrash: Boolean,
  onToggleSelection: (String) -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val accentColor = if (moveToTrash) colors.primary else colors.error
  val selectedCount = group.videos.count { it.path in selectedPaths }
  val potentialBytes = group.removableCopies(moveToTrash).bytes
  val thumbnail by rememberDuplicateThumbnail(group.videos.first(), showThumbnails)
  val resolution = group.videos.first().resolution.takeIf { it.isNotBlank() && it != "--" }
  val subtitle =
    buildString {
      append(MediaFormatUtils.formatFileSize(group.sizeBytes))
      append(" each")
      if (resolution != null) {
        append(" · ")
        append(resolution)
      }
    }

  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(24.dp),
    colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Top,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "${group.videos.size} identical copies",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurface,
          )
          Spacer(modifier = Modifier.height(2.dp))
          Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
          )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Surface(
          shape = RoundedCornerShape(50),
          color =
            if (selectedCount > 0) {
              accentColor.copy(alpha = 0.14f)
            } else {
              colors.primaryContainer.copy(alpha = 0.55f)
            },
          contentColor = if (selectedCount > 0) accentColor else colors.onPrimaryContainer,
        ) {
          Text(
            text =
              if (selectedCount > 0) {
                "$selectedCount selected"
              } else if (moveToTrash && potentialBytes <= 0L) {
                "Can't Trash"
              } else {
                "Up to ${MediaFormatUtils.formatFileSize(potentialBytes)}"
              },
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
          )
        }
      }
      HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
      group.videos.forEachIndexed { index, video ->
        if (index > 0) {
          HorizontalDivider(
            color = colors.outlineVariant.copy(alpha = 0.35f),
            modifier = Modifier.padding(horizontal = 12.dp),
          )
        }
        DuplicateVideoRow(
          video = video,
          thumbnail = thumbnail,
          isSelected = video.path in selectedPaths,
          moveToTrash = moveToTrash,
          onToggleSelection = { onToggleSelection(video.path) },
        )
      }
    }
  }
}

@Composable
private fun DuplicateVideoRow(
  video: Video,
  thumbnail: Bitmap?,
  isSelected: Boolean,
  moveToTrash: Boolean,
  onToggleSelection: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val folderName = video.bucketDisplayName.ifBlank { "Unknown folder" }
  val accentColor = if (moveToTrash) colors.primary else colors.error
  val canMoveToTrash = video.uri.scheme == "content"
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .background(if (isSelected) accentColor.copy(alpha = 0.08f) else Color.Transparent)
        .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    verticalAlignment = Alignment.Top,
  ) {
    DuplicateThumbnail(video = video, bitmap = thumbnail, modifier = Modifier.padding(top = 2.dp))
    Spacer(modifier = Modifier.width(10.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = video.displayName,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        color = colors.onSurface,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = Icons.Filled.Folder,
          contentDescription = null,
          tint = colors.onSurfaceVariant,
          modifier = Modifier.size(14.dp),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
          text = folderName,
          style = MaterialTheme.typography.bodySmall,
          color = colors.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        RemoveToggle(
          videoName = video.displayName,
          folderName = folderName,
          checked = isSelected,
          moveToTrash = moveToTrash,
          enabled = !moveToTrash || canMoveToTrash,
          onCheckedChange = onToggleSelection,
        )
      }
    }
  }
}

@Composable
private fun RemoveToggle(
  videoName: String,
  folderName: String,
  checked: Boolean,
  moveToTrash: Boolean,
  enabled: Boolean,
  onCheckedChange: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val accentColor = if (moveToTrash) colors.primary else colors.error
  val onAccentColor = if (moveToTrash) colors.onPrimary else colors.onError
  val description =
    when {
      !enabled -> "$videoName from $folderName isn't in the media library and can't be moved to Trash"
      moveToTrash -> "Move $videoName from $folderName to Trash"
      else -> "Remove $videoName from $folderName"
    }
  val label =
    when {
      !enabled -> "Can't Trash"
      moveToTrash -> "Trash"
      else -> "Remove"
    }
  Row(
    modifier =
      Modifier
        .clip(RoundedCornerShape(8.dp))
        .semantics { contentDescription = description }
        .toggleable(
          value = checked,
          enabled = enabled,
          role = Role.Checkbox,
          onValueChange = { onCheckedChange() },
        ),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Checkbox(
      checked = checked,
      onCheckedChange = null,
      enabled = enabled,
      modifier = Modifier.clearAndSetSemantics {},
      colors =
        CheckboxDefaults.colors(
          checkedColor = accentColor,
          uncheckedColor = colors.onSurfaceVariant,
          checkmarkColor = onAccentColor,
        ),
    )
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
      color =
        when {
          checked -> accentColor
          !enabled -> colors.onSurfaceVariant.copy(alpha = 0.5f)
          else -> colors.onSurfaceVariant
        },
      modifier = Modifier.clearAndSetSemantics {},
    )
  }
}

@Composable
private fun rememberDuplicateThumbnail(
  video: Video,
  showThumbnails: Boolean,
): State<Bitmap?> {
  val repository = koinInject<ThumbnailRepository>()
  val density = LocalDensity.current
  val widthPx = with(density) { THUMBNAIL_WIDTH.roundToPx() }
  val heightPx = with(density) { (THUMBNAIL_WIDTH / THUMBNAIL_ASPECT).roundToPx() }
  return produceState<Bitmap?>(
    initialValue = if (showThumbnails) repository.getThumbnailFromMemory(video, widthPx, heightPx) else null,
    video.path,
    video.size,
    video.dateModified,
    showThumbnails,
    widthPx,
    heightPx,
  ) {
    value = if (showThumbnails) repository.getThumbnail(video, widthPx, heightPx) else null
  }
}

@Composable
private fun DuplicateThumbnail(
  video: Video,
  bitmap: Bitmap?,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier =
      modifier
        .width(THUMBNAIL_WIDTH)
        .aspectRatio(THUMBNAIL_ASPECT)
        .clip(RoundedCornerShape(10.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    contentAlignment = Alignment.Center,
  ) {
    if (bitmap != null) {
      Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.matchParentSize(),
      )
    } else {
      Icon(
        imageVector = Icons.Filled.PlayArrow,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.size(28.dp),
      )
    }
    Text(
      text = video.durationFormatted,
      style = MaterialTheme.typography.labelSmall,
      color = Color.White,
      modifier =
        Modifier
          .align(Alignment.BottomEnd)
          .padding(4.dp)
          .clip(RoundedCornerShape(4.dp))
          .background(Color.Black.copy(alpha = 0.65f))
          .padding(horizontal = 4.dp, vertical = 1.dp),
    )
  }
}

@Composable
private fun BottomActionBar(
  state: DuplicateVideosUiState.Results,
  isDeleting: Boolean,
  moveToTrash: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val hasSelection = state.selectedCount > 0
  val mainText = if (hasSelection) MediaFormatUtils.formatFileSize(state.selectedBytes) else "Select copies"
  val subText =
    when {
      isDeleting -> if (moveToTrash) "Moving to Trash…" else "Deleting copies…"
      state.keepRuleViolated -> "Keep 1 per group"
      !hasSelection -> "Nothing selected"
      state.selectedCount == 1 -> "1 copy selected"
      else -> "${state.selectedCount} copies selected"
    }
  val deleteLabel =
    when {
      moveToTrash && !hasSelection -> "Move to Trash"
      moveToTrash && state.selectedCount == 1 -> "Trash 1 copy"
      moveToTrash -> "Trash ${state.selectedCount} copies"
      !hasSelection -> "Delete copies"
      state.selectedCount == 1 -> "Delete 1 copy"
      else -> "Delete ${state.selectedCount} copies"
    }
  val warningColor = state.keepRuleViolated && !isDeleting
  val accentColor = if (moveToTrash) colors.primary else colors.error
  val onAccentColor = if (moveToTrash) colors.onPrimary else colors.onError

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(28.dp),
    color = colors.surfaceContainerHigh,
    tonalElevation = 3.dp,
    shadowElevation = 8.dp,
  ) {
    Row(
      modifier = Modifier.padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier =
          Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(accentColor.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Filled.Delete,
          contentDescription = null,
          tint = accentColor,
          modifier = Modifier.size(20.dp),
        )
      }
      Spacer(modifier = Modifier.width(10.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = mainText,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          color = if (warningColor) colors.error else colors.onSurface,
          maxLines = 1,
        )
        Text(
          text = subText,
          style = MaterialTheme.typography.bodySmall,
          color = if (warningColor) colors.error else colors.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(modifier = Modifier.width(8.dp))
      Button(
        onClick = onClick,
        enabled = state.canDelete && !isDeleting,
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = Modifier.height(48.dp),
        colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
      ) {
        if (isDeleting) {
          Text(
            text = if (moveToTrash) "Moving…" else "Deleting…",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
        } else {
          Text(
            text = deleteLabel,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
        }
      }
    }
  }
}

@Composable
private fun EmptyResultsContent(
  skippedCount: Int,
  onScan: () -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Surface(
      modifier = Modifier.size(88.dp),
      shape = RoundedCornerShape(28.dp),
      color = MaterialTheme.colorScheme.primaryContainer,
    ) {
      Icon(
        imageVector = Icons.Filled.CheckCircle,
        contentDescription = null,
        modifier = Modifier.padding(24.dp),
        tint = MaterialTheme.colorScheme.onPrimaryContainer,
      )
    }
    Spacer(modifier = Modifier.height(24.dp))
    Text(
      text = "No duplicate videos found",
      style = MaterialTheme.typography.headlineSmall,
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )
    Spacer(modifier = Modifier.height(8.dp))
    Text(
      text = "No two videos have identical content.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    if (skippedCount > 0) {
      Spacer(modifier = Modifier.height(12.dp))
      SkippedNotice(skippedCount)
    }
    Spacer(modifier = Modifier.height(24.dp))
    OutlinedButton(onClick = onScan) { Text("Scan again") }
  }
}

@Composable
private fun ErrorContent(
  message: String,
  onRetry: () -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Surface(
      modifier = Modifier.size(88.dp),
      shape = RoundedCornerShape(28.dp),
      color = MaterialTheme.colorScheme.errorContainer,
    ) {
      Icon(
        imageVector = Icons.Filled.Warning,
        contentDescription = null,
        modifier = Modifier.padding(24.dp),
        tint = MaterialTheme.colorScheme.onErrorContainer,
      )
    }
    Spacer(modifier = Modifier.height(24.dp))
    Text(
      text = message,
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
      color = MaterialTheme.colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )
    Spacer(modifier = Modifier.height(20.dp))
    Button(onClick = onRetry, shape = RoundedCornerShape(20.dp)) { Text("Try again") }
  }
}
