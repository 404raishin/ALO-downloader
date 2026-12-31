package com.alo.downloader.host.browser

import com.alo.downloader.core.net.ProxyAddress
import com.alo.downloader.host.browser.BrowserTestRule.Companion.answer
import com.alo.downloader.host.browser.BrowserTestRule.Companion.cookie
import com.alo.downloader.host.browser.BrowserTestRule.Companion.testCookies
import com.alo.downloader.host.browser.BrowserTestRule.Companion.until
import com.sun.jna.Platform
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.util.Base64
import java.util.Collections
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class HiddenBrowserTest {
    @get:Rule val computer = BrowserTestRule()

    private val small = PageOptions(800, 600)

    private fun withBrowser(work: suspend (HiddenBrowser) -> Unit) = runBlocking {
        val browser = computer.hidden()
        try { work(browser) } finally { browser.stop() }
    }

    private suspend fun BrowserPage.loaded(url: String, html: String? = null) = apply {
        open(url, html)
        until("$url loaded") { loaded }
    }

    @Test
    fun htmlIsShownAsTheAddressAndTheStartScriptRunsFirst() = withBrowser { hidden ->
        hidden.use(emptyList()) { use ->
            val page = use.browser.newPage(PageOptions(800, 600, startScript = "window.first = document.readyState + typeof own"))
            page.loaded("https://www.example.com/a/b?c=1#d", "<!DOCTYPE html><title>Tür 门</title><script>var own = 1; var saw = window.first</script><p>é")
            assertEquals("\"https://www.example.com/a/b?c=1#d\"", page.evaluate("location.href"))
            assertEquals("\"https://www.example.com\"", page.evaluate("origin"))
            assertEquals("\"loadingundefined\"", page.evaluate("saw"))
            assertEquals("\"é\"", page.evaluate("document.querySelector('p').textContent"))
            assertEquals("Tür 门", page.title())
            assertEquals("https://www.example.com/a/b?c=1", page.url?.substringBefore('#'))
            assertEquals(200, page.status)
        }
    }

    @Test
    fun valuesComeBackAsJsonText() = withBrowser { hidden ->
        hidden.use(emptyList()) { use ->
            val page = use.browser.newPage(small)
            assertEquals("null", page.evaluate("undefined"))
            assertEquals("null", page.evaluate("throw new Error('x')"))
            assertEquals("7", page.evaluate("3+4"))
            assertEquals("""{"a":[1,"b"]}""", page.evaluate("({a:[1,'b']})"))
            assertEquals(null, page.evaluate("while(true){}", timeoutMs = 500))
        }
    }

    @Test
    fun statusUrlAndTitleFollowThePage() = withBrowser { hidden ->
        computer.page("/refused", "<title>no</title><script>setTimeout(function(){history.pushState(0,'','/moved')},50)</script>", status = 429)
        computer.page("/fine", "<title>yes</title>")
        hidden.use(emptyList()) { use ->
            val page = use.browser.newPage(small).loaded("${computer.site}/refused")
            assertEquals(429, page.status)
            until("pushState seen") { page.url == "${computer.site}/moved" }
            page.run("location.href = '/fine'")
            until("went on") { page.title() == "yes" }
            assertEquals(200, page.status)
            assertEquals(429, page.errorStatus)
            page.loaded("${computer.site}/fine")
            assertEquals(0, page.errorStatus)
            page.loaded("http://127.0.0.1:1/")
            assertTrue(page.error.orEmpty().startsWith("net::ERR"), "${page.error}")
        }
    }

    @Test
    fun pageStaysWhereItIsAllowedToBe() = withBrowser { hidden ->
        computer.page("/start", "<title>start</title>")
        computer.page("/inside", "<title>inside</title>")
        computer.page("/away", "<title>away</title>")
        computer.answers["/bounce"] = { it.answer(302, "", "text/html", "Location" to "${computer.otherSite}/away") }
        hidden.use(emptyList()) { use ->
            val page = use.browser.newPage(PageOptions(800, 600, allowNavigation = { it.startsWith(computer.site) })).loaded("${computer.site}/start")
            for (target in listOf("${computer.otherSite}/away", "/bounce")) {
                page.run("location.href = '$target'")
                delay(700)
                assertEquals("start", page.title())
            }
            page.evaluate("window.open('/inside')")
            delay(700)
            assertEquals(setOf("about:blank", "${computer.site}/start"), use.browser.pages.value.values.map { it.url }.toSet())
            page.run("location.href = '/inside'")
            until("moved inside the site") { page.title() == "inside" }
        }
        assertFalse(computer.asked.any { it.first == "/away" })
    }

    @Test
    fun requestsOfFramesFromOtherSitesAreSeen() = withBrowser { hidden ->
        computer.page("/outer", "<iframe src='${computer.otherSite}/inner'></iframe>")
        computer.page("/inner", "<script>fetch('/list/master.m3u8?x=1'); new Worker('/worker.js')</script>")
        computer.answers["/worker.js"] = { it.answer(200, "fetch('/list/worker.mpd')", "text/javascript") }
        val seen = Collections.synchronizedList(mutableListOf<String>())
        hidden.use(emptyList()) { use ->
            use.browser.newPage(PageOptions(800, 600, onRequest = { seen += it })).open("${computer.site}/outer")
            until("both lists seen in $seen") { "${computer.otherSite}/list/master.m3u8?x=1" in seen && "${computer.otherSite}/list/worker.mpd" in seen }
        }
    }

    @Test
    fun picturesCanBeLeftOut() = withBrowser { hidden ->
        computer.page("/pictures", "<img src='/a.png'><script src='/b.js'></script>")
        hidden.use(emptyList()) { use ->
            use.browser.newPage(PageOptions(800, 600, images = false)).loaded("${computer.site}/pictures")
        }
        assertEquals(listOf("/pictures", "/b.js"), computer.asked.map { it.first }.filter { it != "/favicon.ico" })
    }

    @Test
    fun cookiesNotForHttpsAloneReachHttpPages(): Unit = runBlocking {
        val rules = "--host-resolver-rules=MAP plain.example 127.0.0.1"
        val hidden = HiddenBrowser(computer.profile, extraArgs = BrowserTestRule.ARGS + rules) { computer.executable }
        try {
            computer.page("/plain", "<p>")
            hidden.use(listOf(cookie("plain.example", "id", "1").copy(secure = false))) { use ->
                use.browser.newPage(small).loaded("http://plain.example:${computer.port}/plain")
            }
            assertEquals(listOf("id=1"), computer.asked.last { it.first == "/plain" }.second["Cookie"])
        } finally {
            hidden.stop()
        }
    }

    @Test
    fun loginsArriveCompleteAndReplaceTheOldOnes() = withBrowser { hidden ->
        val login = listOf(
            cookie(".example.com", "sessionid", "a%3Ab\"c", httpOnly = true),
            cookie("www.example.com", "here", "only"),
            cookie(".example.com", "short", "1", expiresIn = 0),
            cookie(".example.com", "deep", "2", path = "/deep"),
            cookie("www.example.com", "__Host-x", "3"),
        )
        hidden.use(login + cookie(".example.com", "old", "x", expiresIn = -5) + cookie(".example.com", "bad;name", "x")) { use ->
            assertEquals(login.toSet(), use.browser.testCookies().toSet())
            val page = use.browser.newPage(small).loaded("https://www.example.com/", "<p>")
            assertEquals(setOf("here=only", "short=1", "__Host-x=3"), page.evaluate("document.cookie")!!.trim('"').split("; ").toSet())
        }
        hidden.use(listOf(cookie(".other.example", "b", "2"))) { use ->
            assertEquals(listOf("b"), use.browser.testCookies().map { it.name })
            use.browser.addCookies(login)
            assertEquals(4, use.browser.removeCookies { it.domain.trimStart('.') == "example.com" || it.name == "here" })
            assertEquals(setOf("b", "__Host-x"), use.browser.testCookies().map { it.name }.toSet())
        }
    }

    @Test
    fun twoAtOnceKeepTheirPagesAndLogins() = withBrowser { hidden ->
        coroutineScope {
            val both = (1..2).map { CompletableDeferred<Unit>() }
            (1..2).map { n ->
                async {
                    hidden.use(listOf(cookie(".site$n.example", "id", "$n"))) { use ->
                        val page = use.browser.newPage(small).loaded("https://www.site$n.example/", "<title>$n</title>")
                        both[n - 1].complete(Unit)
                        both.awaitAll()
                        assertEquals("$n", page.title())
                        assertEquals("\"id=$n\"", page.evaluate("document.cookie"))
                        assertEquals("\"visible\"", page.evaluate("document.visibilityState"))
                    }
                }
            }.awaitAll()
        }
    }

    @Test
    fun twoThatStartTogetherDoNotGetAnEarlierLogin() = withBrowser { hidden ->
        repeat(8) {
            hidden.use(listOf(cookie(".old.example", "sessionid", "old"))) { }
            withContext(Dispatchers.Default) {
                (1..2).map { n ->
                    async {
                        hidden.use(listOf(cookie(".new$n.example", "id", "$n"))) { use ->
                            assertFalse("sessionid" in use.browser.testCookies().map { it.name })
                            delay(50)
                        }
                    }
                }.awaitAll()
            }
        }
    }

    @Test
    fun noLoginStaysInTheProfile() = runBlocking {
        val hidden = computer.hidden()
        hidden.use(listOf(cookie(".example.com", "sessionid", "1"))) { }
        hidden.stop()
        val args = listOf("--headless=new") + BrowserTestRule.ARGS + "about:blank"
        val later = BrowserInstance.start(computer.executable, computer.profile, hidden = true, args)
        assertEquals(emptyList(), later.testCookies())
        later.stop()
    }

    @Test
    fun aBigCacheIsEmptied() = withBrowser { hidden ->
        val big = File(computer.profile, "Default/Cache/Cache_Data/f_000001").apply { parentFile.mkdirs() }
        RandomAccessFile(big, "rw").use { it.setLength(300L * 1024 * 1024) }
        hidden.use(emptyList()) { assertFalse(big.exists()) }
    }

    @Test
    fun aStartCancelledInItsLastMomentLeavesNoBrowser() = runBlocking {
        val hidden = computer.hidden()
        // Windows adds a console host to the test's own process.
        val before = ProcessHandle.current().descendants().toList().toSet()
        var dispatches = 0
        // The second dispatch brings the started browser back.
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                if (++dispatches == 2) context.job.cancel()
                Dispatchers.Default.dispatch(context, block)
            }
        }
        launch(dispatcher) { hidden.use(emptyList()) { } }.join()
        assertEquals(2, dispatches)
        until("ended") { (ProcessHandle.current().descendants().toList() - before).isEmpty() }
    }

    @Test
    fun aKeptPageStaysOpenWithItsOwnCookies() = withBrowser { hidden ->
        lateinit var page: BrowserPage
        val keep = hidden.use(listOf(cookie(".example.com", "id", "saved"))) { use ->
            page = use.browser.newPage(small).loaded("https://www.example.com/", "<p>")
            page.evaluate("document.cookie = 'id=newer; domain=.example.com; path=/; secure'")
            use.keepPage()
        }
        hidden.use(listOf(cookie(".example.com", "id", "saved"))) {
            assertEquals("\"id=newer\"", page.evaluate("document.cookie"))
        }
        keep.close()
    }

    @Test
    fun stopsWhenUnused() = runBlocking {
        val hidden = computer.hidden(idleMs = 300)
        val browser = hidden.use(emptyList()) { it.browser }
        assertTrue(browser.alive)
        until("stopped") { !browser.alive }
        assertNotEquals(browser.pid, hidden.use(emptyList()) { it.browser.pid })
        hidden.stop()
    }

    @Test
    fun aDyingBrowserEndsTheUseAndTheNextOneStartsAgain() = withBrowser { hidden ->
        val first = hidden.use(emptyList()) { it.browser.pid }
        assertFailsWith<BrowserException> {
            hidden.use(emptyList()) { use ->
                val page = use.browser.newPage(small)
                ProcessHandle.of(use.browser.pid).get().destroyForcibly()
                until("page knows") { page.gone }
                assertEquals(null, page.evaluate("1"))
            }
        }
        assertNotEquals(first, hidden.use(emptyList()) { use -> use.browser.newPage(small).loaded("https://a.example/", "x"); use.browser.pid })
    }

    @Test
    fun noOtherProgramCanReachTheBrowser() = withBrowser { hidden ->
        hidden.use(emptyList()) { use ->
            val command = ProcessHandle.of(use.browser.pid).get().info().arguments().orElse(emptyArray())
            assertFalse(command.any { "debugging-port" in it }, "${command.toList()}")
            assertFalse(File(computer.profile, "DevToolsActivePort").exists())
        }
    }

    @Test
    fun aCrashedPageLeavesTheOthersAlone() = withBrowser { hidden ->
        hidden.use(emptyList()) { use ->
            val other = use.browser.newPage(small).loaded("https://b.example/", "<title>b</title>")
            val page = use.browser.newPage(small).loaded("https://a.example/", "a")
            page.open("chrome://crash")
            until("crash seen") { page.gone }
            assertEquals("b", other.title())
        }
    }

    @Test
    fun aBrowserLeftByACrashedAloIsClosed() = runBlocking {
        val args = listOf("--headless=new") + BrowserTestRule.ARGS + "about:blank"
        val left = BrowserInstance.start(computer.executable, computer.profile, hidden = true, args)
        val other = BrowserInstance.start(computer.executable, computer.loginProfile, hidden = true, args)
        val hidden = computer.hidden()
        hidden.use(emptyList()) { assertFalse(left.alive) }
        assertTrue(other.alive)
        hidden.stop()

        // Windows closes a crashed ALO's pipes.
        other.cdp.close()
        until("ended by itself") { !ProcessHandle.of(other.pid).map { it.isAlive }.orElse(false) }
    }

    @Test
    fun pagesGoThroughTheProxyAndSignInToIt() = withBrowser { hidden ->
        // As a proxy the test's own website sees the whole address.
        val direct = ProxyAddress.parse("http://127.0.0.1:${computer.port}")
        computer.page("/page", "<title>through</title><script src='/b.js'></script>")
        hidden.use(emptyList(), direct) { use ->
            assertEquals("through", use.browser.newPage(small).loaded("http://far.example/page").title())
        }
        assertTrue(computer.asked.any { it.first == "http://far.example/page" }, "${computer.asked}")

        val login = Base64.getEncoder().encodeToString("me:p@ss".toByteArray())
        for (path in listOf("/page", "/b.js")) {
            computer.answers[path] = {
                if (it.requestHeaders.getFirst("Proxy-Authorization") == "Basic $login") it.answer(200, if (path == "/page") "<title>let in</title><script src='/b.js'></script>" else "document.title += '!'", if (path == "/page") "text/html" else "text/javascript")
                else it.answer(407, "", "text/html", "Proxy-Authenticate" to "Basic realm=\"p\"")
            }
        }
        hidden.use(emptyList(), ProxyAddress.parse("http://me:p%40ss@127.0.0.1:${computer.port}")) { use ->
            assertEquals("let in!", use.browser.newPage(PageOptions(800, 600, proxyLogin = use.proxyLogin)).loaded("http://far.example/page").title())
        }
    }

    @Test
    fun hiddenPagesAreTheSameBrowserAsTheLoginWindow() = withBrowser { hidden ->
        val hints = "Sec-CH-UA-Full-Version-List, Sec-CH-UA-Platform-Version, Sec-CH-UA-Arch, Sec-CH-UA-Model"
        computer.page("/who", "who", 200, "Accept-CH" to hints)
        suspend fun ask(browser: BrowserInstance, page: BrowserPage): Map<String, String> {
            page.loaded("${computer.site}/who")
            page.loaded("${computer.site}/who")
            val sent = computer.asked.last { it.first == "/who" }.second
            return sent.filterKeys { it.startsWith("Sec-ch", ignoreCase = true) || it.equals("User-Agent", ignoreCase = true) || it.startsWith("Accept") }.mapValues { it.value.single() } +
                ("js" to page.evaluate("navigator.userAgent + JSON.stringify(navigator.userAgentData)").orEmpty()) + ("webdriver" to page.evaluate("navigator.webdriver").orEmpty())
        }
        val inHidden = hidden.use(emptyList()) { use -> ask(use.browser, use.browser.newPage(small)) }
        assertFalse(inHidden.getValue("js").substringBefore('{').contains("Headless"), "$inHidden")
        val window = LoginWindow.open(computer.executable, computer.loginProfile, extraArgs = BrowserTestRule.WINDOW_ARGS)
        try {
            val inWindow = ask(window.browser, window.page)
            println("browser: $inWindow")
            // Edge and Chrome only say it in the user agent, the bare Chromium of a Linux test in its hints too.
            fun plain(answers: Map<String, String>) = if (Platform.isWindows()) answers else answers.mapValues { it.value.replace("Headless", "") }
            assertEquals(plain(inWindow), plain(inHidden))
        } finally {
            window.close()
        }
    }

    @Test
    fun theLoginWindowKeepsItsCookiesAndNoticesBeingClosed() = runBlocking {
        computer.page("/login", "<title>Log in</title>", 200, "Set-Cookie" to "sid=1; Max-Age=600; HttpOnly")
        val window = LoginWindow.open(computer.executable, computer.loginProfile, extraArgs = BrowserTestRule.WINDOW_ARGS)
        window.page.loaded("${computer.site}/login")
        window.bringToFront()
        assertEquals(listOf("sid" to true), window.browser.testCookies().map { it.name to it.httpOnly })
        // A site's own pop-up, as "Sign in with ..." opens one.
        computer.page("/popup", "<title>popup</title>")
        window.page.evaluate("window.open('/popup', 'p', 'width=300,height=300')")
        delay(500)
        assertTrue(window.open)
        window.browser.pages.value.keys.forEach { window.browser.closePage(it) }
        until("window closed") { !window.open }
        window.close()
        val again = LoginWindow.open(computer.executable, computer.loginProfile, extraArgs = BrowserTestRule.WINDOW_ARGS)
        assertEquals(listOf("sid"), again.browser.testCookies().map { it.name })
        again.close()
    }
}
