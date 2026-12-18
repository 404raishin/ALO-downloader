package com.alo.downloader.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubReleaseTest {
    private val sample = """
        {
          "tag_name": "2026.12.12",
          "name": "yt-dlp 2026.12.12",
          "assets": [
            {"name": "SHA2-256SUMS", "size": 1234, "browser_download_url": "https://github.com/yt-dlp/yt-dlp/releases/download/2026.12.12/SHA2-256SUMS"},
            {"name": "yt-dlp", "size": 3080686, "browser_download_url": "https://github.com/yt-dlp/yt-dlp/releases/download/2026.12.12/yt-dlp"},
            {"name": "broken"}
          ]
        }
    """.trimIndent()

    @Test
    fun `reads tag and assets`() {
        val release = GitHubRelease.parse(sample)!!
        assertEquals("2026.12.12", release.tag)
        assertEquals(2, release.assets.size)
        val zipapp = release.asset(YtDlpReleases.ZIPAPP)!!
        assertEquals(3080686L, zipapp.size)
        assertEquals("https://github.com/yt-dlp/yt-dlp/releases/download/2026.12.12/yt-dlp", zipapp.url)
        assertNull(release.asset("yt-dlp.exe"))
    }

    @Test
    fun `rejects other json`() {
        assertNull(GitHubRelease.parse("""{"message": "API rate limit exceeded"}"""))
        assertNull(GitHubRelease.parse("not json"))
    }

    @Test
    fun `finds the checksum of one file`() {
        val sums = """
            4ecf269cf8d492df9a1e5c8b52658a2b531bb18cb7739045229707fa3d8c76b6  yt-dlp.exe
            64DC23FCD1838B1C085D20B4E60C63ADD7D8847F93348F58F28DC91DDF9A07CF  yt-dlp
            57fb976d662123be366065e364f0f4a8924007c2988c7b1ca3b309201333cc7a  yt-dlp_linux
        """.trimIndent()
        assertEquals("64dc23fcd1838b1c085d20b4e60c63add7d8847f93348f58f28dc91ddf9a07cf", Sha256Sums.find(sums, "yt-dlp"))
        assertEquals("57fb976d662123be366065e364f0f4a8924007c2988c7b1ca3b309201333cc7a", Sha256Sums.find(sums, "yt-dlp_linux"))
        assertNull(Sha256Sums.find(sums, "yt-dlp_macos"))
    }

    @Test
    fun `recognises the zipapp`() {
        val zipapp = "#!/usr/bin/env python3\n".toByteArray() + byteArrayOf(0x50, 0x4b, 3, 4, 20, 0)
        assertTrue(YtDlpReleases.looksLikeZipapp(zipapp))
        assertTrue(YtDlpReleases.looksLikeZipapp(byteArrayOf(0x50, 0x4b, 3, 4)))
        assertFalse(YtDlpReleases.looksLikeZipapp("<html>Not Found</html>".toByteArray()))
        assertFalse(YtDlpReleases.looksLikeZipapp("#!/bin/sh\necho hi".toByteArray()))
    }
}
