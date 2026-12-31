package com.alo.downloader.ui

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import com.alo.downloader.R
import com.alo.downloader.core.login.LoginProblem
import com.alo.downloader.core.media.MediaFormat
import com.alo.downloader.core.media.MediaInfo
import com.alo.downloader.core.media.PlaylistEntry
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.picker.MediaItem
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.core.picker.MediaListing
import com.alo.downloader.core.update.AppRelease
import com.alo.downloader.core.util.toFileUri
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.data.settings.ThemeMode
import com.alo.downloader.picker.MediaPickerFlow
import com.alo.downloader.telegram.TelegramAuth
import com.alo.downloader.telegram.TelegramRepository
import com.alo.downloader.ui.accounts.LoginWindowState
import com.alo.downloader.ui.accounts.LoginWindowViewModel
import com.alo.downloader.ui.configure.ConfigureState
import com.alo.downloader.ui.configure.ConfigureViewModel
import com.alo.downloader.ui.home.HomeViewModel
import com.alo.downloader.ui.navigation.Routes
import com.alo.downloader.ui.settings.AppLanguage
import com.alo.downloader.update.AppUpdateState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/**
 * Prints every screen into the log as "SHOT name base64", for people to look at; CI's artifacts
 * are not needed for that. ALO_SHOTS chooses by a regular expression, tools/shots.py reads the log.
 */
@OptIn(ExperimentalTestApi::class)
class ScreenShotsTest {
    private data class Look(val name: String, val language: String, val theme: ThemeMode, val width: Int, val height: Int, val scale: Float = 1f)

    private val wanted = System.getenv("ALO_SHOTS")?.toRegex()
    private lateinit var test: AppUnderTest
    private lateinit var look: Look
    private var taken = 0
    private val failed = mutableListOf<String>()

    @Test
    fun everyScreen() {
        assumeTrue("only where the pictures are wanted", wanted != null)
        val looks = listOf("zh" to "zh-CN", "en" to "en").flatMap { (short, language) ->
            listOf("light" to ThemeMode.LIGHT, "dark" to ThemeMode.DARK).flatMap { (name, theme) ->
                listOf(Look("$short-$name-wide", language, theme, 1080, 800), Look("$short-$name-phone", language, theme, 412, 900))
            }
        } + listOf(
            Look("zh-light-small", "zh-CN", ThemeMode.LIGHT, 400, 560),
            Look("en-dark-small", "en", ThemeMode.DARK, 400, 560),
            Look("zh-dark-full", "zh-CN", ThemeMode.DARK, 1920, 1040),
            Look("zh-light-x125", "zh-CN", ThemeMode.LIGHT, 1080, 800, 1.25f),
            Look("zh-dark-x150", "zh-CN", ThemeMode.DARK, 1080, 700, 1.5f),
            Look("en-light-x200", "en", ThemeMode.LIGHT, 900, 600, 2f),
        )
        for (empty in listOf(true, false)) {
            test = AppUnderTest(createTempDir("alo shots"))
            if (!empty) test.fillLibrary()
            for (one in looks) {
                look = one
                AppLanguage.tag = look.language
                runBlocking {
                    test.app.settings().setEnum(SettingKeys.themeMode, look.theme)
                    test.app.settings().set(SettingKeys.instagramWarningShown, true)
                }
                if (empty) emptyScreens() else screens()
            }
        }
        assertTrue("no picture was taken", taken > 0)
        assertTrue("$failed", failed.isEmpty())
    }

    private fun shot(name: String, start: String? = null, height: Int = look.height, prepare: SkikoComposeUiTest.() -> Unit = {}) {
        val full = "$name.${look.name}"
        if (!wanted!!.containsMatchIn(full)) return
        try {
            test.run(look.width, height, look.scale, start) {
                prepare()
                settle(3)
                println("SHOT $full ${Base64.getEncoder().encodeToString(jpeg(captureToImage().toAwtImage()))}")
                taken++
            }
        } catch (e: Throwable) {
            println("FAILED SCREEN $full ${e.stackTraceToString().take(1500)}")
            failed += full
        }
    }

    private fun emptyScreens() {
        shot("home-empty")
        shot("library-empty", Routes.LIBRARY)
        shot("templates-empty", Routes.TEMPLATES)
        shot("telegram-setup", Routes.TELEGRAM)
        shot("accounts-empty", Routes.ACCOUNTS)
    }

    private fun screens() {
        shot("home")
        shot("home-all", height = 2600)
        shot("home-clipboard") { AppUnderTest.put(test.viewModel<HomeViewModel>(), "_clipboardLink", "https://www.youtube.com/watch?v=dQw4w9WgXcQ") }
        shot("home-typed") { test.viewModel<HomeViewModel>().setInput("https://www.youtube.com/watch?v=dQw4w9WgXcQ\nhttps://x.com/a/status/2") }
        val release = AppRelease("0.2.0", "ALO.msi", "https://example.com/a", "https://example.com/b", 98_000_000)
        listOf(
            "available" to AppUpdateState.Available(release), "loading" to AppUpdateState.Downloading(release, 42), "ready" to AppUpdateState.Ready(release, File("ALO.msi")),
        ).forEach { (name, state) ->
            shot("home-update-$name") { AppUnderTest.put(test.updater, "_state", state); settle() }
            AppUnderTest.put(test.updater, "_state", AppUpdateState.Idle)
        }
        shot("home-menu", height = maxOf(look.height, 800)) { onAllNodesWithContentDescription(test.text(R.string.more)).onFirst().performClick() }
        shot("home-error") {
            onNode(hasScrollToIndexAction()).performScrollToIndex(10)
            settle(2)
            onAllNodesWithText(test.text(R.string.error_show_details)).onFirst().performClick()
        }

        shot("sheet") { openSheet() }
        shot("sheet-streams") { openSheet(); onNodeWithText(test.text(R.string.video_streams)).performScrollTo().performClick() }
        shot("sheet-audio") { openSheet { copy(audioOnly = true) } }
        shot("sheet-playlist") { openSheet { copy(info = playlist, playlistSelection = setOf(1, 2, 5)) } }
        shot("sheet-time") { openSheet(); onNodeWithText(test.text(R.string.schedule)).performScrollTo().performClick() }

        shot("picker") { pick(MediaPickerFlow.State.Picking("https://example.com/gallery", listing(40), setOf(1, 2, 4, 7), canScan = true)) }
        shot("picker-page") {
            pick(MediaPickerFlow.State.Picking("https://example.com/gallery", listing(7).copy(engine = EngineType.BROWSER), setOf(1), scanFoundNothing = true, folderName = "example.com/一个相册 2026-12-30"))
        }
        shot("picker-profile") {
            pick(MediaPickerFlow.State.Picking("https://www.instagram.com/someone/", listing(12), setOf(1, 3), feed = MediaPickerFlow.Feed(posts = 50, loading = false, limit = 50)))
        }
        shot("picker-looking") { pick(MediaPickerFlow.State.Analysing("https://www.instagram.com/someone/", openingProfile = true)) }
        shot("picker-refused") { pick(MediaPickerFlow.State.Refused("https://www.instagram.com/someone/", FailureReason.RATE_LIMITED)) }

        shot("library", Routes.LIBRARY)
        shot("library-grid", Routes.LIBRARY) { press(R.string.view_grid) }
        shot("library-search", Routes.LIBRARY) { press(R.string.search) }
        shot("library-delete", Routes.LIBRARY, maxOf(look.height, 800)) {
            onAllNodesWithContentDescription(test.text(R.string.more)).onFirst().performClick()
            onNodeWithText(test.text(R.string.action_delete)).performClick()
        }
        shot("library-clear", Routes.LIBRARY) { press(R.string.clear_history) }

        shot("settings", Routes.SETTINGS)
        shot("appearance", Routes.APPEARANCE)
        shot("appearance-theme", Routes.APPEARANCE) { onNodeWithText(test.text(R.string.pref_theme)).performClick() }
        shot("download", Routes.DOWNLOAD)
        shot("download-all", Routes.DOWNLOAD, height = 3600)
        shot("download-sponsor", Routes.DOWNLOAD) { onNodeWithText(test.text(R.string.pref_sponsorblock)).performScrollTo().performClick() }
        shot("download-name", Routes.DOWNLOAD) { onNodeWithText(test.text(R.string.pref_filename_template)).performScrollTo().performClick() }
        shot("network", Routes.NETWORK)
        shot("network-all", Routes.NETWORK, height = 1700)
        shot("accounts-all", Routes.ACCOUNTS, height = 1900)
        shot("accounts-site", Routes.ACCOUNTS) { onNodeWithText(test.text(R.string.site_login)).performScrollTo().performClick() }
        shot("login", "login/instagram") { login(LoginWindowState(LoginWindowState.Phase.OPEN, "https://www.instagram.com/", loading = false)) }
        shot("login-problem", "login/x") {
            login(LoginWindowState(LoginWindowState.Phase.OPEN, "https://x.com/", loading = false, problem = LoginProblem.RATE_LIMITED to "429"))
        }
        shot("login-missing", Routes.siteLogin("https://example.com/"))
        shot("templates", Routes.TEMPLATES)
        shot("templates-edit", Routes.TEMPLATES) { onNodeWithText("720p + 章节").performClick() }
        shot("engines", Routes.ENGINES)
        shot("engines-all", Routes.ENGINES, height = 1500)
        shot("about", Routes.ABOUT)
        shot("about-all", Routes.ABOUT, height = 1500)
        shot("diagnostics", Routes.DIAGNOSTICS) { settle() }
        shot("toast") { test.app.ui().toast(test.app.ui().plural(R.plurals.queued_count, 3, 3)) }
        shot("toast-long", Routes.LIBRARY) { test.app.ui().longToast(test.text(R.string.cookies_imported, 120, "YouTube, Instagram, X, TikTok, Facebook, Threads, Reddit, Pinterest")) }

        val steps = mapOf(
            "phone" to TelegramAuth.WaitPhone, "code" to TelegramAuth.WaitCode("+60123456789", System.currentTimeMillis() + 45_000), "password" to TelegramAuth.WaitPassword("cat"),
            "device" to TelegramAuth.WaitOtherDevice("tg://login?token=abc"), "ready" to TelegramAuth.Ready, "failed" to TelegramAuth.Failed("PHONE_CODE_INVALID"),
        )
        steps.forEach { (name, step) ->
            shot("telegram-$name", Routes.TELEGRAM) { AppUnderTest.put(test.single<TelegramRepository>(), "_auth", step); settle(2) }
        }
        AppUnderTest.put(test.single<TelegramRepository>(), "_auth", TelegramAuth.NotConfigured)
    }

    private fun SkikoComposeUiTest.press(description: Int) = onAllNodesWithContentDescription(test.text(description)).onLast().performClick()

    private fun SkikoComposeUiTest.pick(state: MediaPickerFlow.State) {
        AppUnderTest.put(test.viewModel<HomeViewModel>().picker, "_state", state)
        settle(4)
    }

    private fun login(state: LoginWindowState) = AppUnderTest.put(test.viewModel<LoginWindowViewModel>(), "_state", state)

    private fun SkikoComposeUiTest.openSheet(change: ConfigureState.() -> ConfigureState = { this }) {
        test.viewModel<HomeViewModel>().setInput("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        settle(1)
        press(R.string.configure_download)
        settle(3)
        val model = test.viewModel<ConfigureViewModel>()
        AppUnderTest.put(model, "_state", model.state.value.copy(loading = false, infoError = null, info = video).change())
        settle(2)
    }

    private val video by lazy {
        fun video(id: Int, height: Int, codec: String) = MediaFormat("$id", "mp4", null, height * 16 / 9, height, 60.0, codec, "none", height * 200_000L, height * 4.0)
        MediaInfo(
            "1", "【4K】吉隆坡夜景航拍：双子塔、茨厂街与独立广场", "Ryan 的频道", File(test.folder, "Downloads/ALO/penang-1.jpg").toFileUri(), 754, null, "Youtube",
            listOf(video(1, 2160, "vp09"), video(2, 1440, "vp09"), video(3, 1080, "avc1"), video(4, 720, "avc1"), video(5, 480, "avc1")) +
                MediaFormat("6", "m4a", null, null, null, null, "none", "mp4a", 12_000_000, 128.0) + MediaFormat("7", "webm", null, null, null, null, "none", "opus", 14_000_000, 160.0),
            emptyList(), emptyList(), false, emptyList(),
        )
    }
    private val playlist by lazy { video.copy(title = "深夜食堂 全集", formats = emptyList(), isPlaylist = true, entries = List(24) { PlaylistEntry(it + 1, "$it", "第 ${it + 1} 集：一碗很暖的面", null, 1440L + it) }) }

    private fun listing(count: Int) = MediaListing(
        EngineType.GALLERY_DL,
        List(count) {
            val kind = listOf(MediaKind.IMAGE, MediaKind.IMAGE, MediaKind.VIDEO, MediaKind.GIF, MediaKind.IMAGE, MediaKind.AUDIO)[it % 6]
            MediaItem(it + 1, kind, "Item ${it + 1}", thumbnailUrl = if (kind == MediaKind.AUDIO) null else File(test.folder, "Downloads/ALO/penang-${it % 8 + 1}.jpg").toFileUri(), width = 1080, height = 1350, sizeBytes = 340_000L * (it + 1))
        },
        "槟城周末相册",
    )

    private fun jpeg(image: BufferedImage): ByteArray {
        val flat = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB).apply { createGraphics().drawImage(image, 0, 0, null) }
        val out = ByteArrayOutputStream()
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        writer.output = ImageIO.createImageOutputStream(out)
        writer.write(null, IIOImage(flat, null, null), writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = 0.6f })
        writer.dispose()
        return out.toByteArray()
    }
}
