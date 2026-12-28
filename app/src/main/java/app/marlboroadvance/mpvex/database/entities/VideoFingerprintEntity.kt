package app.marlboroadvance.mpvex.database.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Cached SHA-256 digest for a local video, used by duplicate detection. */
@Entity(tableName = "video_fingerprints")
data class VideoFingerprintEntity(
  @PrimaryKey
  val path: String,
  val size: Long,
  val dateModified: Long,
  val sha256: String,
  val algorithmVersion: Int,
  val computedAt: Long,
)
