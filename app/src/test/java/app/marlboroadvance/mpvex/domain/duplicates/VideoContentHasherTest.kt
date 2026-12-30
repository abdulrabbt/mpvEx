package app.marlboroadvance.mpvex.domain.duplicates

import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoContentHasherTest {
  @Test
  fun hashesKnownVector() =
    runBlocking {
      val result = VideoContentHasher.sha256(ByteArrayInputStream("abc".toByteArray()))

      assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", result.sha256)
      assertEquals(3L, result.byteCount)
    }

  @Test
  fun identicalContentHasSameDigest() =
    runBlocking {
      val bytes = "same bytes".toByteArray()

      assertEquals(
        VideoContentHasher.sha256(ByteArrayInputStream(bytes)),
        VideoContentHasher.sha256(ByteArrayInputStream(bytes.copyOf())),
      )
    }

  @Test
  fun oneByteDifferenceChangesDigest() =
    runBlocking {
      val original = "same bytes".toByteArray()
      val changed = original.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() }

      assertNotEquals(
        VideoContentHasher.sha256(ByteArrayInputStream(original)).sha256,
        VideoContentHasher.sha256(ByteArrayInputStream(changed)).sha256,
      )
    }

  @Test
  fun hashesContentLargerThanBuffer() =
    runBlocking {
      val size = (1 shl 20) + 17
      val content = ByteArray(size) { index -> (index % 251).toByte() }
      val copy = content.copyOf()

      val first = VideoContentHasher.sha256(ByteArrayInputStream(content))
      val second = VideoContentHasher.sha256(ByteArrayInputStream(copy))
      assertEquals(first, second)
      assertEquals(size.toLong(), first.byteCount)

      content[content.lastIndex] = (content.last() + 1).toByte()
      assertNotEquals(first.sha256, VideoContentHasher.sha256(ByteArrayInputStream(content)).sha256)
    }

  @Test
  fun cooperativeCancellationStopsHashing() =
    runBlocking {
      val slowStream =
        object : InputStream() {
          private var remaining = 64L * 1024 * 1024

          override fun read(): Int = error("Buffered read expected")

          override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (remaining <= 0) return -1
            Thread.sleep(1)
            val count = minOf(length.toLong(), remaining, 64L * 1024).toInt()
            remaining -= count
            return count
          }
        }

      val job = launch(Dispatchers.Default) { VideoContentHasher.sha256(slowStream) }
      delay(20)
      // The stream would take about a second uncancelled; cooperative cancellation must
      // stop it promptly, not merely mark the job as cancelled after it runs to completion.
      withTimeout(500) { job.cancelAndJoin() }
      assertTrue(job.isCancelled)
    }
}
