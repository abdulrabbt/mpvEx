package app.marlboroadvance.mpvex

import android.app.Application
import app.marlboroadvance.mpvex.database.repository.VideoMetadataCacheRepository
import app.marlboroadvance.mpvex.di.DatabaseModule
import app.marlboroadvance.mpvex.di.FileManagerModule
import app.marlboroadvance.mpvex.di.PreferencesModule
import app.marlboroadvance.mpvex.presentation.crash.CrashActivity
import app.marlboroadvance.mpvex.presentation.crash.GlobalExceptionHandler
import app.marlboroadvance.mpvex.repository.VideoStatCache
import `is`.xyz.mpv.FastThumbnails
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.annotation.KoinExperimentalAPI

@OptIn(KoinExperimentalAPI::class)
class App : Application() {
  private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val metadataCache: VideoMetadataCacheRepository by inject()

  override fun onCreate() {
    super.onCreate()

    // Initialize Koin
    startKoin {
      androidContext(this@App)
      modules(
        PreferencesModule,
        DatabaseModule,
        FileManagerModule,
        app.marlboroadvance.mpvex.di.domainModule,
      )
    }

    Thread.setDefaultUncaughtExceptionHandler(GlobalExceptionHandler(applicationContext, CrashActivity::class.java))

    FastThumbnails.initialize(this)

    // Warm the flat all-videos snapshot while Koin/Activity/Compose start up. By the time
    // the first VideoListViewModel asks for it, the parsed list is usually already in memory,
    // so only the background title sort remains before the list is shown. VideoStatCache.load
    // is single-flight per key, so an early ViewModel request shares this parse instead of
    // duplicating it.
    applicationScope.launch(Dispatchers.IO) {
      runCatching {
        VideoStatCache.loadAllVideos(this@App)
      }
    }

    // Perform cache maintenance after the first screen has had time to settle. It is
    // deliberately deferred: on a large library this walks cache rows and can compete
    // with the MediaStore read that paints the video list.
    applicationScope.launch {
      delay(4_000)
      runCatching {
        metadataCache.performMaintenance()
      }
    }

    // No full-storage MediaScanner run here. Android keeps MediaStore up to date system-wide,
    // and a root scan on every cold start both duplicates that work and delays the gallery-like
    // MediaStore read. Explicit pull-to-refresh still requests a targeted scan.
  }
}
