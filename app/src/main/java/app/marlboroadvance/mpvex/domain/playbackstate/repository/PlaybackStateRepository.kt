package app.marlboroadvance.mpvex.domain.playbackstate.repository

import app.marlboroadvance.mpvex.database.entities.PlaybackStateEntity

interface PlaybackStateRepository {
  suspend fun upsert(playbackState: PlaybackStateEntity)

  suspend fun getVideoDataByTitle(mediaTitle: String): PlaybackStateEntity?

  /**
   * Loads every playback state in one query. List screens use this instead of issuing one
   * database round-trip per video when building watch-progress metadata for a large folder.
   */
  suspend fun getAllPlaybackStates(): List<PlaybackStateEntity>

  suspend fun clearAllPlaybackStates()

  suspend fun deleteByTitle(mediaTitle: String)

  suspend fun updateMediaTitle(
    oldTitle: String,
    newTitle: String,
  )
}
