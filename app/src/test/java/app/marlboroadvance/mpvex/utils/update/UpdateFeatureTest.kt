package app.marlboroadvance.mpvex.utils.update

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateFeatureTest {
    private fun apk(name: String) = Asset(downloadUrl = "https://example.invalid/" + name, name = name)

    private val releaseAssets = listOf(
        apk("mpvEx-arm64-v8a-v1.3.2.apk"),
        apk("mpvEx-armeabi-v7a-v1.3.2.apk"),
        apk("mpvEx-universal-v1.3.2.apk"),
        apk("mpvEx-x86-v1.3.2.apk"),
        apk("mpvEx-x86_64-v1.3.2.apk"),
        apk("mpvEx-playstore-v1.3.2.apk"),
        apk("mpvEx-fdroid-v1.3.2.apk"),
    )

    @Test
    fun selectsApkForFirstSupportedAbi() {
        val chosen = selectBestApkAsset(releaseAssets, listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals("mpvEx-arm64-v8a-v1.3.2.apk", chosen?.name)
    }

    @Test
    fun selects32BitX86RatherThanX8664() {
        val chosen = selectBestApkAsset(releaseAssets, listOf("x86"))
        assertEquals("mpvEx-x86-v1.3.2.apk", chosen?.name)
    }

    @Test
    fun fallsBackToUniversalForUnknownAbi() {
        val chosen = selectBestApkAsset(releaseAssets, listOf("mips"))
        assertEquals("mpvEx-universal-v1.3.2.apk", chosen?.name)
    }

    @Test
    fun neverSelectsPlayStoreOrFdroidApks() {
        val storeOnly = listOf(apk("mpvEx-playstore-v1.3.2.apk"), apk("mpvEx-fdroid-v1.3.2.apk"))
        assertNull(selectBestApkAsset(storeOnly, listOf("arm64-v8a")))
    }

    @Test
    fun comparesVersionsNumerically() {
        assertTrue(isNewerVersion("1.3.3", "1.3.2"))
        assertTrue(isNewerVersion("v1.4.0", "1.3.9"))
        assertTrue(isNewerVersion("1.3.10", "1.3.9"))
        assertTrue(isNewerVersion("1.3.3", "1.3.2-263"))
        assertFalse(isNewerVersion("1.3.2", "1.3.2"))
        assertFalse(isNewerVersion("1.3.2", "1.3.2-263"))
        assertFalse(isNewerVersion("1.3.1", "1.3.2"))
        assertFalse(isNewerVersion("not-a-version", "1.3.2"))
    }

    @Test
    fun parsesSha256FromChecksumFile() {
        val hash = "a".repeat(64)
        assertEquals(hash, parseSha256(hash + "  mpvEx-arm64-v8a-v1.3.3.apk\n"))
        assertEquals("0123456789abcdef".repeat(4), parseSha256("0123456789ABCDEF".repeat(4) + "  file.apk"))
        assertNull(parseSha256("no checksum here"))
    }

    @Test
    fun cleansReleaseNotesBeforeDownloadsSection() {
        val body = "## What's new\n\n- Added **updater**\n- Fixed a thing\n\n## Downloads\n\nUse x\n---\n### Checksums\n| ... |"
        assertEquals("• Added updater\n• Fixed a thing", cleanReleaseNotes(body))
    }

    @Test
    fun parsesReleaseJson() {
        val json = Json { ignoreUnknownKeys = true }
        val release = json.decodeFromString<Release>(
            """{"tag_name":"v1.3.3","name":"mpvEx v1.3.3","body":"notes","published_at":"2026-12-20T20:00:00Z","draft":false,"prerelease":false,"assets":[{"name":"mpvEx-arm64-v8a-v1.3.3.apk","size":123,"browser_download_url":"https://example.invalid/a.apk"}]}"""
        )
        assertEquals("v1.3.3", release.tagName)
        assertEquals(1, release.assets.size)
        assertEquals("https://example.invalid/a.apk", release.assets[0].downloadUrl)
    }
}
