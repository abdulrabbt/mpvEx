package app.marlboroadvance.mpvex.utils.update

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.marlboroadvance.mpvex.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

// --- Data Models ---

@Serializable
data class Release(
    @SerialName("tag_name") val tagName: String,
    @SerialName("name") val name: String = "",
    @SerialName("body") val body: String = "",
    @SerialName("published_at") val publishedAt: String = "",
    @SerialName("assets") val assets: List<Asset> = emptyList(),
    @SerialName("html_url") val htmlUrl: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
)

@Serializable
data class Asset(
    @SerialName("browser_download_url") val downloadUrl: String,
    val name: String,
    val size: Long = 0,
    @SerialName("content_type") val contentType: String = "",
)

private const val PREFS_NAME = "mpvEx_prefs"
private const val KEY_IGNORED_VERSION = "ignored_version"
private const val KEY_LAST_CHECK = "last_update_check"
private const val AUTO_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L
private const val UPDATE_CACHE_DIR = "updates"

private val standardApkName = Regex("""^mpvEx-(arm64-v8a|armeabi-v7a|x86_64|x86|universal)-v.+\.apk$""")

/** True when the release version is newer than the installed version (numeric major.minor.patch comparison). */
internal fun isNewerVersion(remote: String, current: String): Boolean {
    val remoteParts = versionParts(remote) ?: return false
    val currentParts = versionParts(current) ?: return false
    for (i in 0 until maxOf(remoteParts.size, currentParts.size)) {
        val r = remoteParts.getOrElse(i) { 0 }
        val c = currentParts.getOrElse(i) { 0 }
        if (r != c) return r > c
    }
    return false
}

private fun versionParts(version: String): List<Int>? {
    val core = version.trim().removePrefix("v").substringBefore("-").substringBefore("+")
    if (core.isEmpty()) return null
    return core.split(".").map { it.toIntOrNull() ?: return null }
}

/**
 * Picks the standard-flavor APK for this phone: the first matching ABI from [supportedAbis],
 * then the universal APK. Play Store / F-Droid APKs are never selected.
 */
internal fun selectBestApkAsset(assets: List<Asset>, supportedAbis: List<String>): Asset? {
    val candidates = assets.filter { standardApkName.matches(it.name) }
    for (abi in supportedAbis) {
        candidates.firstOrNull { it.name.startsWith("mpvEx-" + abi + "-") }?.let { return it }
    }
    return candidates.firstOrNull { it.name.startsWith("mpvEx-universal-") }
}

/** First 64 hex chars of a sha256sum line ("hash  file.apk"). */
internal fun parseSha256(text: String): String? =
    Regex("""\b([0-9a-fA-F]{64})\b""").find(text)?.groupValues?.get(1)?.lowercase()

/** Keeps the user-facing "What's new" part of the release body; drops download notes and checksum tables. */
internal fun cleanReleaseNotes(body: String): String {
    val kept = ArrayList<String>()
    for (raw in body.lines()) {
        val line = raw.trim()
        if (line == "---") break
        if (line.startsWith("## ")) {
            if (line != "## What's new") break
            continue
        }
        kept += line
    }
    return kept
        .map { it.replace("**", "").replace(Regex("""\[([^\]]+)]\([^)]+\)"""), "\$1") }
        .map { if (it.startsWith("- ")) "• " + it.removePrefix("- ") else it }
        .filter { it.isNotBlank() }
        .joinToString("\n")
        .take(1200)
        .trim()
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
}

// --- Domain Manager ---

class UpdateManager(
    private val context: Context,
) {
    private val client = OkHttpClient()
    private val json = Json { ignoreUnknownKeys = true }
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    suspend fun checkForUpdate(forceShow: Boolean = false): Release? {
        if (!BuildConfig.ENABLE_UPDATE_FEATURE) return null

        val release = getLatestRelease(BuildConfig.UPDATE_API_URL)
        if (release.draft || release.prerelease) return null

        val remoteVersion = release.tagName.removePrefix("v")
        val currentVersion = BuildConfig.VERSION_NAME.substringBefore("-")
        if (!isNewerVersion(remoteVersion, currentVersion)) return null

        val ignoredVersion = prefs.getString(KEY_IGNORED_VERSION, null)
        if (!forceShow && ignoredVersion == remoteVersion) return null

        return release
    }

    fun ignoreVersion(version: String) {
        if (!BuildConfig.ENABLE_UPDATE_FEATURE) return
        prefs.edit().putString(KEY_IGNORED_VERSION, version).apply()
    }

    private suspend fun getLatestRelease(url: String): Release = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("GitHub returned HTTP " + response.code)
            val body = response.body.string()
            if (body.isEmpty()) throw IOException("Empty response from GitHub")
            json.decodeFromString<Release>(body)
        }
    }

    fun downloadUpdate(release: Release): Flow<Float> {
        if (!BuildConfig.ENABLE_UPDATE_FEATURE) return flowOf(100f)

        val asset = selectBestApkAsset(release.assets, Build.SUPPORTED_ABIS.toList())
            ?: throw IOException("No compatible APK asset found")
        val destination = File(updateDirectory(), asset.name)

        return flow {
            val request = Request.Builder().url(asset.downloadUrl).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Download failed (HTTP " + response.code + ")")

                val body = response.body
                val contentLength = body.contentLength()
                body.byteStream().use { input ->
                    FileOutputStream(destination).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var totalRead = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            totalRead += read
                            val progress = if (contentLength > 0) {
                                totalRead.toFloat() / contentLength.toFloat() * 100f
                            } else {
                                0f
                            }
                            emit(progress)
                        }
                    }
                }
            }

            if (asset.size > 0 && destination.length() != asset.size) {
                destination.delete()
                throw IOException("The download is incomplete. Please try again.")
            }

            verifyChecksum(release, asset, destination)
            verifyApk(destination)
            emit(100f)
        }.flowOn(Dispatchers.IO)
    }

    private fun verifyChecksum(release: Release, asset: Asset, apk: File) {
        val checksumAsset = release.assets.firstOrNull { it.name == asset.name + ".sha256" } ?: return
        val checksumText = client.newCall(Request.Builder().url(checksumAsset.downloadUrl).build()).execute().use { response ->
            if (response.isSuccessful) response.body.string() else null
        }
        val expected = checksumText?.let(::parseSha256)
            ?: run {
                apk.delete()
                throw IOException("Couldn't verify the download")
            }
        if (sha256(apk) != expected) {
            apk.delete()
            throw IOException("The download is damaged. Please try again.")
        }
    }

    private fun verifyApk(apk: File) {
        val installed = packageInfo(context.packageName)
        val archive = archiveInfo(apk)
        if (archive == null) {
            apk.delete()
            throw IOException("The downloaded file isn't a valid app")
        }
        if (archive.packageName != context.packageName) {
            apk.delete()
            throw IOException("This update is for a different app")
        }
        if (installed == null || versionCode(archive) <= versionCode(installed)) {
            apk.delete()
            throw IOException("This version is already installed")
        }
        val currentSignatures = signatures(installed)
        if (currentSignatures.isEmpty() || currentSignatures != signatures(archive)) {
            apk.delete()
            throw IOException("This update isn't signed with the same key. It was not installed.")
        }
    }

    fun getApkFile(release: Release): File? {
        if (!BuildConfig.ENABLE_UPDATE_FEATURE) return null
        val asset = selectBestApkAsset(release.assets, Build.SUPPORTED_ABIS.toList()) ?: return null
        val file = File(updateDirectory(), asset.name)
        return file.takeIf { it.isFile && (asset.size <= 0 || it.length() == asset.size) }
    }

    fun clearCache() {
        if (!BuildConfig.ENABLE_UPDATE_FEATURE) return
        File(context.cacheDir, UPDATE_CACHE_DIR).listFiles()?.forEach { it.delete() }
    }

    private fun updateDirectory(): File = File(context.cacheDir, UPDATE_CACHE_DIR).apply { mkdirs() }

    @Suppress("DEPRECATION")
    private fun packageInfo(pkg: String): PackageInfo? = runCatching {
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            context.packageManager.getPackageInfo(pkg, flags)
        }
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun archiveInfo(apk: File): PackageInfo? {
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageArchiveInfo(apk.path, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            context.packageManager.getPackageArchiveInfo(apk.path, flags)
        }
    }

    @Suppress("DEPRECATION")
    private fun signatures(packageInfo: PackageInfo?): Set<String> {
        packageInfo ?: return emptySet()
        val signers = if (Build.VERSION.SDK_INT >= 28) {
            packageInfo.signingInfo?.apkContentsSigners
        } else {
            packageInfo.signatures
        }
        return signers.orEmpty().map { signature ->
            MessageDigest.getInstance("SHA-256")
                .digest(signature.toByteArray())
                .joinToString("") { byte -> "%02x".format(byte) }
        }.toSet()
    }

    @Suppress("DEPRECATION")
    private fun versionCode(packageInfo: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) packageInfo.longVersionCode else packageInfo.versionCode.toLong()
}

// --- ViewModel ---

class UpdateViewModel(application: Application) : AndroidViewModel(application) {

    private val updateManager = UpdateManager(application)
    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val isDebuggable = (application.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private val _updateState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val updateState: StateFlow<UpdateState> = _updateState.asStateFlow()

    private val _downloadProgress = MutableStateFlow(0f)
    val downloadProgress: StateFlow<Float> = _downloadProgress.asStateFlow()

    private val _isDownloading = MutableStateFlow(false)
    val isDownloading: StateFlow<Boolean> = _isDownloading.asStateFlow()

    private val _isAutoUpdateEnabled = MutableStateFlow(
        if (BuildConfig.ENABLE_UPDATE_FEATURE) prefs.getBoolean("auto_update", true) else false
    )
    val isAutoUpdateEnabled: StateFlow<Boolean> = _isAutoUpdateEnabled.asStateFlow()

    fun toggleAutoUpdate(enabled: Boolean) {
        if (!BuildConfig.ENABLE_UPDATE_FEATURE) return
        prefs.edit().putBoolean("auto_update", enabled).apply()
        _isAutoUpdateEnabled.value = enabled
        if (enabled) {
            prefs.edit().remove(KEY_LAST_CHECK).apply()
            checkForUpdate(manual = false)
        }
    }

    init {
        val lastCheck = prefs.getLong(KEY_LAST_CHECK, 0L)
        val autoCheckAllowed = BuildConfig.UPDATE_URL_OVERRIDDEN || !isDebuggable
        if (BuildConfig.ENABLE_UPDATE_FEATURE &&
            isAutoUpdateEnabled.value &&
            autoCheckAllowed &&
            System.currentTimeMillis() - lastCheck >= AUTO_CHECK_INTERVAL_MS
        ) {
            checkForUpdate(manual = false)
        }
    }

    sealed class UpdateState {
        object Idle : UpdateState()
        object Loading : UpdateState()
        data class Available(val release: Release) : UpdateState()
        object NoUpdate : UpdateState()
        data class Error(val message: String) : UpdateState()
        data class ReadyToInstall(val release: Release) : UpdateState()
    }

    fun dismissNoUpdate() {
        _updateState.value = UpdateState.Idle
    }

    fun dismissError() {
        if (_updateState.value is UpdateState.Error) _updateState.value = UpdateState.Idle
    }

    fun checkForUpdate(manual: Boolean = false) {
        if (!BuildConfig.ENABLE_UPDATE_FEATURE) return
        if (_updateState.value is UpdateState.Loading || _isDownloading.value) return

        viewModelScope.launch {
            _updateState.value = UpdateState.Loading
            try {
                val release = updateManager.checkForUpdate(forceShow = manual)
                if (release != null) {
                    val existingFile = updateManager.getApkFile(release)
                    _updateState.value = if (existingFile != null) {
                        UpdateState.ReadyToInstall(release)
                    } else {
                        UpdateState.Available(release)
                    }
                } else {
                    _updateState.value = if (manual) UpdateState.NoUpdate else UpdateState.Idle
                }
            } catch (e: Exception) {
                _updateState.value = if (manual) {
                    UpdateState.Error(e.message ?: "Couldn't check for updates.")
                } else {
                    UpdateState.Idle
                }
            } finally {
                prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
            }
        }
    }

    fun downloadUpdate(release: Release) {
        if (!BuildConfig.ENABLE_UPDATE_FEATURE || _isDownloading.value) return

        viewModelScope.launch {
            _isDownloading.value = true
            _downloadProgress.value = 0f
            try {
                updateManager.downloadUpdate(release).collect { progress ->
                    _downloadProgress.value = progress
                }
                _updateState.value = UpdateState.ReadyToInstall(release)
            } catch (e: Exception) {
                _updateState.value = UpdateState.Error(e.message ?: "Couldn't download the update.")
            } finally {
                _isDownloading.value = false
            }
        }
    }

    fun installUpdate(release: Release) {
        if (!BuildConfig.ENABLE_UPDATE_FEATURE) return

        val file = updateManager.getApkFile(release) ?: return
        val context = getApplication<Application>()

        if (!context.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(context, "Allow installs for mpvEx, then tap Install again.", Toast.LENGTH_LONG).show()
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + context.packageName),
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            runCatching { context.startActivity(settingsIntent) }
            return
        }

        val uri = FileProvider.getUriForFile(
            context,
            context.packageName + ".provider",
            file,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun dismiss() {
        updateManager.clearCache()
        _updateState.value = UpdateState.Idle
    }

    fun ignoreVersion(version: String) {
        updateManager.ignoreVersion(version)
        _updateState.value = UpdateState.Idle
    }
}

// --- UI Components ---

@Composable
fun UpdateDialog(
    release: Release,
    isDownloading: Boolean,
    progress: Float,
    actionLabel: String,
    currentVersion: String,
    onDismiss: () -> Unit,
    onAction: () -> Unit,
    onIgnore: () -> Unit
) {
    val downloadSize = selectBestApkAsset(release.assets, Build.SUPPORTED_ABIS.toList())?.size
        ?: release.assets.firstOrNull { it.name.endsWith(".apk") }?.size
        ?: 0L
    val formattedDate = formatDate(release.publishedAt)
    val notes = remember(release.body) { cleanReleaseNotes(release.body) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (actionLabel == "Install") Icons.Filled.SystemUpdate else Icons.Filled.CloudDownload,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
            )
        },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (actionLabel == "Install") "Ready to Install" else "Update Available",
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = release.tagName.removePrefix("v"),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                if (actionLabel != "Install") {
                    // Show version info for update available state
                    InfoRow(label = "Current Version", value = currentVersion)
                    InfoRow(label = "Latest Version", value = release.tagName.removePrefix("v"))
                    InfoRow(label = "Release Date", value = formattedDate)
                    InfoRow(label = "Size", value = formatFileSize(downloadSize))

                    if (notes.isNotBlank()) {
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "What's new",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = notes,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (isDownloading) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "Downloading...", style = MaterialTheme.typography.bodySmall)
                        Text(text = "${progress.toInt()}%", style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { if (progress >= 0) progress / 100f else 0f },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            if (!isDownloading) {
                Button(onClick = onAction) {
                    Text(if (actionLabel == "Install") "Install" else "Download")
                }
            }
        },
        dismissButton = {
            if (!isDownloading) {
                Row {
                    if (actionLabel != "Install") {
                        TextButton(onClick = onIgnore) {
                            Text("Ignore")
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                }
            }
        }
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

private fun formatFileSize(size: Long): String {
    if (size <= 0) return "Unknown size"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    val digitGroups = (Math.log10(size.toDouble()) / Math.log10(1024.0)).toInt()
    return String.format("%.1f %s", size / Math.pow(1024.0, digitGroups.toDouble()), units[digitGroups])
}

private fun formatDate(dateString: String): String {
    return try {
        // GitHub API returns ISO 8601 format: "2024-01-15T10:30:00Z"
        val inputFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        inputFormat.timeZone = TimeZone.getTimeZone("UTC")
        val date = inputFormat.parse(dateString) ?: return dateString

        val outputFormat = SimpleDateFormat("MMM dd, yyyy", Locale.US)
        outputFormat.format(date)
    } catch (e: Exception) {
        dateString
    }
}
