package com.alo.downloader.net

import com.alo.downloader.core.model.Platform
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class NetworkSecurityConfigTest {
    @Test
    fun `http is open for websites and closed for every known platform`() {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/xml/network_security_config.xml")).documentElement
        fun only(tag: String) = root.getElementsByTagName(tag).item(0) as Element

        assertEquals("true", only("base-config").getAttribute("cleartextTrafficPermitted"))
        assertEquals("false", only("domain-config").getAttribute("cleartextTrafficPermitted"))
        val domains = root.getElementsByTagName("domain").let { list -> (0 until list.length).map { list.item(it) as Element } }
        assertEquals(
            Platform.entries.flatMap { it.domains }.toSet(),
            domains.filter { it.getAttribute("includeSubdomains") == "true" }.map { it.textContent.trim() }.toSet(),
        )
    }
}
