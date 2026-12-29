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
}
