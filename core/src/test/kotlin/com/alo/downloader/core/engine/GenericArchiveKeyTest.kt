package com.alo.downloader.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class GenericArchiveKeyTest {
    @Test
    fun `hash is short, stable and differs per page`() {
        val a = GenericArchiveKey.hash("https://example.com/watch.php?v=1")
        assertEquals(12, a.length)
        assertEquals(a, GenericArchiveKey.hash("https://example.com/watch.php?v=1"))
        assertNotEquals(a, GenericArchiveKey.hash("https://example.com/watch.php?v=2"))
    }

    @Test
    fun `arguments rename only the generic extractor`() {
        val h = GenericArchiveKey.hash("https://example.com/v/1")
        assertEquals(
            listOf("--parse-metadata", "pre_process:%(extractor_key)s-alo$h:^(?P<extractor_key>Generic-alo[0-9a-f]+)$"),
            GenericArchiveKey.args("https://example.com/v/1"),
        )
    }
}
