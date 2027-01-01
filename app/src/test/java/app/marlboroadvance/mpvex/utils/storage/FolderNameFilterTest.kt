package app.marlboroadvance.mpvex.utils.storage

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fast MediaStore folder filtering must keep excluding hidden/system folders without disk IO. */
class FolderNameFilterTest {
  @Test
  fun skipsHiddenSystemAndJunkFolders() {
    assertTrue(FileFilterUtils.shouldSkipFolderName(".hidden"))
    assertTrue(FileFilterUtils.shouldSkipFolderName("Android"))
    assertTrue(FileFilterUtils.shouldSkipFolderName("cache"))
    assertTrue(FileFilterUtils.shouldSkipFolderName("WhatsApp Stickers"))
    assertTrue(FileFilterUtils.shouldSkipFolderName(""))
  }

  @Test
  fun keepsRegularVideoFolders() {
    assertFalse(FileFilterUtils.shouldSkipFolderName("Movies"))
    assertFalse(FileFilterUtils.shouldSkipFolderName("DCIM"))
    assertFalse(FileFilterUtils.shouldSkipFolderName("Download"))
    assertFalse(FileFilterUtils.shouldSkipFolderName("Camera"))
  }
}
