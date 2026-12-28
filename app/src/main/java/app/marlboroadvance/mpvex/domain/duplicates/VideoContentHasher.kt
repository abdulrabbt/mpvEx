package app.marlboroadvance.mpvex.domain.duplicates

import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class ContentDigest(
  val sha256: String,
  val byteCount: Long,
)

/** Streams content through SHA-256 without loading the file into memory. */
object VideoContentHasher {
  private const val BUFFER_SIZE = 1 shl 20 // 1 MiB
  private const val HEX = "0123456789abcdef"

  suspend fun sha256(input: InputStream): ContentDigest {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(BUFFER_SIZE)
    var byteCount = 0L

    while (true) {
      currentCoroutineContext().ensureActive()
      val read = input.read(buffer)
      if (read < 0) break
      digest.update(buffer, 0, read)
      byteCount += read
    }

    return ContentDigest(digest.digest().toHex(), byteCount)
  }

  private fun ByteArray.toHex(): String =
    buildString(size * 2) {
      for (byte in this@toHex) {
        val value = byte.toInt() and 0xFF
        append(HEX[value ushr 4])
        append(HEX[value and 0x0F])
      }
    }
}
