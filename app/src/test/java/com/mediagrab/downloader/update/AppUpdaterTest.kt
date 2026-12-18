package com.mediagrab.downloader.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun `normalizeVersion strips v prefix and pre-release suffix`() {
        assertEquals("1.0.0", AppUpdater.normalizeVersion("v1.0.0"))
        assertEquals("1.2.3", AppUpdater.normalizeVersion("V1.2.3-beta.1"))
        assertEquals("2.0.1", AppUpdater.normalizeVersion("  2.0.1+build100 "))
    }

    @Test
    fun `isNewerVersion compares semantic versions accurately`() {
        assertTrue(AppUpdater.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(AppUpdater.isNewerVersion("1.1.0", "1.0.9"))
        assertTrue(AppUpdater.isNewerVersion("2.0.0", "1.9.99"))
        assertTrue(AppUpdater.isNewerVersion("1.0.0.1", "1.0.0"))

        assertFalse(AppUpdater.isNewerVersion("1.0.0", "1.0.0"))
        assertFalse(AppUpdater.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(AppUpdater.isNewerVersion("0.9.9", "1.0.0"))
        assertFalse(AppUpdater.isNewerVersion("1.0.0", "1.0.1"))
    }

    @Test
    fun `parseLatestReleaseJson extracts apk asset and release metadata`() {
        val sampleJson = """
            {
              "tag_name": "v1.0.1",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/huan798/MediaGrab/releases/tag/v1.0.1",
              "body": "- 新增 App 内自动更新\n- 修复若干解析细节",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 128,
                  "browser_download_url": "https://github.com/huan798/MediaGrab/releases/download/v1.0.1/checksums.txt"
                },
                {
                  "name": "MediaGrab-v1.0.1.apk",
                  "size": 14680064,
                  "browser_download_url": "https://github.com/huan798/MediaGrab/releases/download/v1.0.1/MediaGrab-v1.0.1.apk"
                }
              ]
            }
        """.trimIndent()

        val info = AppUpdater.parseLatestReleaseJson(sampleJson)
        assertNotNull(info)
        info!!
        assertEquals("1.0.1", info.versionName)
        assertEquals("v1.0.1", info.tagName)
        assertEquals("MediaGrab-v1.0.1.apk", info.apkName)
        assertEquals(14680064L, info.apkSizeBytes)
        assertEquals(
            "https://github.com/huan798/MediaGrab/releases/download/v1.0.1/MediaGrab-v1.0.1.apk",
            info.apkUrl,
        )
        assertTrue(info.notes.contains("App 内自动更新"))
    }

    @Test
    fun `parseLatestReleaseJson skips draft or prerelease`() {
        val draftJson = """
            {
              "tag_name": "v1.1.0",
              "draft": true,
              "prerelease": false
            }
        """.trimIndent()
        assertNull(AppUpdater.parseLatestReleaseJson(draftJson))
    }
}
