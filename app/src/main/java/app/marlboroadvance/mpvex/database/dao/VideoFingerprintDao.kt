package app.marlboroadvance.mpvex.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import app.marlboroadvance.mpvex.database.entities.VideoFingerprintEntity

@Dao
interface VideoFingerprintDao {
  @Query("SELECT * FROM video_fingerprints")
  suspend fun getAll(): List<VideoFingerprintEntity>

  @Upsert
  suspend fun upsert(fingerprint: VideoFingerprintEntity)

  @Query("DELETE FROM video_fingerprints WHERE path IN (:paths)")
  suspend fun deleteByPaths(paths: List<String>)
}
