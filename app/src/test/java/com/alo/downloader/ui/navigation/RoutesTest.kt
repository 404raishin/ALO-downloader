package com.alo.downloader.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class RoutesTest {
    @Test
    fun `an address keeps its spaces, plus signs and own parameters inside the route`() {
        assertEquals("site-login?url=https%3A%2F%2Fa.b%2F%3Fq%3Dx%20y%2Bz%26n%3D%C3%A9", Routes.siteLogin("https://a.b/?q=x y+z&n=é"))
    }
}
