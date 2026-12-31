package com.alo.downloader.browser

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.alo.downloader.R
import com.alo.downloader.RNames
import com.alo.downloader.core.login.LoginProblem
import com.alo.downloader.core.model.Platform
import com.alo.downloader.data.cookie.DesktopLoginBrowser
import com.alo.downloader.data.db.DownloadedFileEntity
import com.alo.downloader.host.browser.BrowserTestRule
import com.alo.downloader.host.browser.BrowserTestRule.Companion.until
import com.alo.downloader.platform.LocalUiPlatform
import com.alo.downloader.platform.UiPlatform
import com.alo.downloader.ui.accounts.LoginWindowPage
import com.alo.downloader.ui.accounts.LoginWindowState
import com.alo.downloader.ui.accounts.LoginWindowState.Phase
import com.alo.downloader.ui.accounts.LoginWindowViewModel
import com.alo.downloader.ui.theme.AloTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.Properties
import javax.imageio.ImageIO
import kotlin.test.assertEquals

class LoginWindowTest {
    @get:Rule(order = 0) val computer = BrowserTestRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private fun login(executable: File?) =
        LoginWindowViewModel(DesktopLoginBrowser(computer.loginProfile, computer.profile, BrowserTestRule.WINDOW_ARGS, { executable }, { null }))

    @Test
    fun followsTheWindowUntilTheUserClosesIt() = runBlocking {
        computer.page("/login", "<title>Log in</title>", 200, "Set-Cookie" to "sid=1; Max-Age=600")
        computer.page("/refused", "<title>no</title>", 403)
        val browser = DesktopLoginBrowser(computer.loginProfile, computer.profile, BrowserTestRule.WINDOW_ARGS, { computer.executable }, { null })
        val login = LoginWindowViewModel(browser)
        withContext(Dispatchers.Main) { login.open("${computer.site}/login", watch = true) }
        until("login page loaded: ${login.state.value}", 40_000) { login.state.value.run { phase == Phase.OPEN && url == "${computer.site}/login" && !loading } }
        until("host seen") { "127.0.0.1" in login.state.value.hosts }
        assertEquals("sid=1", browser.cookieHeader("${computer.site}/x"))
        withContext(Dispatchers.Main) {
            login.show()
            login.go("${computer.site}/refused")
        }
        until("refusal shown") { login.state.value.problem == LoginProblem.BLOCKED to "403" }
        val window = checkNotNull(browser.current)
        window.browser.pages.value.keys.forEach { window.browser.closePage(it) }
        until("closing noticed", 30_000) { login.state.value.phase == Phase.CLOSED }
        assertEquals("sid=1", browser.cookieHeader("${computer.site}/x"))
        browser.close()
    }

    @Test
    fun saysWhenThereIsNoBrowser() = runBlocking {
        val login = login(executable = null)
        withContext(Dispatchers.Main) { login.open("https://example.com/", watch = false) }
        until("reported") { login.state.value.phase in setOf(Phase.MISSING, Phase.FAILED) }
    }

    @Test
    fun theScreenOffersWhatFitsTheWindow() {
        val texts = Properties().apply { RNames::class.java.getResourceAsStream("/alo/strings/en.properties")!!.use(::load) }
        val platform = object : UiPlatform {
            override fun get(id: Int, vararg args: Any): String {
                val text = texts.getProperty("string.${RNames.strings.getValue(id)}")
                return if (args.isEmpty()) text else text.format(*args)
            }
            override fun plural(id: Int, count: Int, vararg args: Any) = "$count"
            override fun toast(text: String) = Unit
            override fun copy(text: String, said: Int) = Unit
            override fun clipboardText(ownToo: Boolean): String? = null
            override fun openLink(url: String) = Unit
            override fun openFile(file: DownloadedFileEntity) = Unit
            override fun shareFile(file: DownloadedFileEntity) = Unit
        }
        var state by mutableStateOf(LoginWindowState())
        val pressed = mutableListOf<String>()
        compose.setContent {
            CompositionLocalProvider(LocalUiPlatform provides platform) {
                AloTheme {
                    LoginWindowPage(
                        platform = Platform.INSTAGRAM, label = "Instagram", state = state, address = null,
                        detected = state.looks > 1, saving = false,
                        onClose = { pressed += "close" }, onSave = { pressed += "save" }, onAddressChange = {}, onGo = { pressed += it },
                        onReload = { pressed += "reload" }, onShow = { pressed += "show" }, onOpenAgain = { pressed += "again" }, otherWay = "home",
                    )
                }
            }
        }
        fun text(id: Int) = compose.onNodeWithText(platform.get(id))
        text(R.string.login_window_starting).assertExists()
        text(R.string.save).assertIsNotEnabled()

        state = LoginWindowState(Phase.OPEN, loading = false, looks = 2, problem = LoginProblem.BLOCKED to "403")
        text(R.string.login_window_show).performClick()
        text(R.string.login_detected_save).performClick()
        text(R.string.login_try_other_way).performClick()
        println("SHOT login " + Base64.getEncoder().encodeToString(ByteArrayOutputStream().also { ImageIO.write(compose.onRoot().captureToImage().toAwtImage(), "png", it) }.toByteArray()))

        state = LoginWindowState(Phase.CLOSED, loading = false)
        text(R.string.login_window_again).performClick()
        text(R.string.save).performClick()
        assertEquals(listOf("show", "save", "home", "again", "save"), pressed)
    }
}
