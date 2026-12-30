package com.alo.downloader.host

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class AppLogTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `passwords and tokens in addresses are not written down`() {
        val file = File(folder.root, "alo.log")
        AppLog.open(file)
        AppLog.write(
            'W', "Test", "could not list 'https://cdn.example/a.jpg?oh=TOKEN&oe=2' via http://me:PASS@proxy.example:8080, https://example.com/p/1?",
            IOException("HTTP 403 from https://example.com/x?sig=TOKEN"),
        )
        val text = file.readText()
        assertEquals(emptyList<String>(), listOf("TOKEN", "PASS", "me:").filter { it in text })
        assertEquals(true, "'https://cdn.example/a.jpg?…' via http://…@proxy.example:8080, https://example.com/p/1?" in text)
    }
}
