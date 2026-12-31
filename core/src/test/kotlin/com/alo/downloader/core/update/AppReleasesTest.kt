package com.alo.downloader.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AppReleasesTest {
    private fun release(tag: String, abi: String = "arm64-v8a", draft: Boolean = false, sums: Boolean = true) = """
        {"tag_name":"$tag","draft":$draft,"prerelease":${'-' in tag},"assets":[
          {"name":"ALO-$tag-$abi-release.apk","size":104,"browser_download_url":"https://example.com/$tag.apk"}
          ${if (sums) """,{"name":"SHA256SUMS.txt","size":1,"browser_download_url":"https://example.com/$tag.txt"}""" else ""}
        ]}"""

    private fun newest(installed: String, vararg releases: String) =
        AppReleases.newest(releases.joinToString(",", "[", "]"), installed, "arm64-v8a")

    @Test
    fun `picks the highest version, not the first or the alphabetical one`() {
        val found = newest("0.1.0-beta.8", release("v0.1.0-beta.9"), release("v0.1.0-beta.23"), release("v0.1.0-beta.10"))!!
        assertEquals("0.1.0-beta.23", found.version)
        assertEquals("ALO-v0.1.0-beta.23-arm64-v8a-release.apk", found.fileName)
        assertEquals("https://example.com/v0.1.0-beta.23.txt", found.checksumsUrl)
        assertEquals(104L, found.size)
    }

    @Test
    fun `offers nothing at the newest version or above`() {
        assertNull(newest("0.1.0-beta.22", release("v0.1.0-beta.22"), release("v0.1.0-beta.21")))
        assertNull(newest("0.1.0", release("v0.1.0-beta.99")))
        assertNull(newest("0.1.0-beta.22"))
    }

    @Test
    fun `a final release follows its betas, and gets no later beta`() {
        assertEquals("0.1.0", newest("0.1.0-beta.22", release("v0.1.0"), release("v0.1.0-beta.30"))!!.version)
        assertNull(newest("0.1.0", release("v0.2.0-beta.1")))
        assertEquals("0.2.0", newest("0.1.0", release("v0.2.0-beta.1"), release("v0.2.0"))!!.version)
    }

    @Test
    fun `skips drafts, other tags and releases it cannot install or check`() {
        assertNull(
            newest(
                "0.1.0-beta.22",
                release("v0.1.0-beta.30", draft = true),
                release("nightly"),
                release("v0.1.0-beta.31", abi = "x86_64"),
                release("v0.1.0-beta.32", sums = false),
            ),
        )
    }

    @Test
    fun `an error page is not an empty list`() {
        assertThrows(IllegalArgumentException::class.java) { AppReleases.newest("""{"message":"rate limit"}""", "0.1.0", "arm64-v8a") }
        assertThrows(IllegalArgumentException::class.java) { AppReleases.newest("<html>", "0.1.0", "arm64-v8a") }
    }

    private fun windowsRelease(version: String) = """
        {"tag_name":"windows-v$version","draft":false,"prerelease":true,"assets":[
          {"name":"ALO-windows-v$version-x64.msi","size":7,"browser_download_url":"https://example.com/$version.msi"},
          {"name":"ALO-windows-v$version-x64-portable.zip","size":8,"browser_download_url":"https://example.com/$version.zip"},
          {"name":"ALO-windows-v$version-arm64-v8a-release.apk","size":9,"browser_download_url":"https://example.com/$version.apk"},
          {"name":"SHA256SUMS.txt","size":1,"browser_download_url":"https://example.com/$version.txt"}
        ]}"""

    @Test
    fun `the phone never takes a Windows release, and finds its own among them`() {
        assertNull(newest("0.1.0-beta.22", windowsRelease("0.2.0"), windowsRelease("0.2.0-beta.1")))
        val windows = List(10) { windowsRelease("0.3.0-beta.${20 - it}") }
        assertEquals("v0.1.0-beta.23", newest("0.1.0-beta.22", *windows.toTypedArray(), release("v0.1.0-beta.23"), release("v0.1.0-beta.22"))!!.tag)
    }

    @Test
    fun `Windows never takes a phone release`() {
        fun newest(installed: String, portable: Boolean, vararg releases: String) =
            AppReleases.newestWindows(releases.joinToString(",", "[", "]"), installed, portable)
        val list = arrayOf(release("v0.9.0-beta.1"), release("v0.9.0"), windowsRelease("0.1.0-beta.3"), windowsRelease("0.1.0-beta.12"))
        val found = newest("0.1.0-beta.2", false, *list)!!
        assertEquals("0.1.0-beta.12", found.version)
        assertEquals("windows-v0.1.0-beta.12", found.tag)
        assertEquals("ALO-windows-v0.1.0-beta.12-x64.msi", found.fileName)
        assertEquals("ALO-windows-v0.1.0-beta.12-x64-portable.zip", newest("0.1.0-beta.2", true, *list)!!.fileName)
        assertNull(newest("0.1.0-beta.12", false, *list))
        assertNull(newest("0.1.0", false, *list))
    }
}
