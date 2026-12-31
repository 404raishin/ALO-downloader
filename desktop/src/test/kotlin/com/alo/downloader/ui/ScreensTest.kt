package com.alo.downloader.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import com.alo.downloader.R
import com.alo.downloader.core.cookie.CookieEntry
import com.alo.downloader.core.model.AudioFormat
import com.alo.downloader.core.model.DownloadOptionsCodec
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.model.SponsorBlockMode
import com.alo.downloader.core.model.VideoContainer
import com.alo.downloader.core.queue.PaceSpeed
import com.alo.downloader.core.update.AppRelease
import com.alo.downloader.core.util.toFileUri
import com.alo.downloader.data.cookie.CookieSource
import com.alo.downloader.data.cookie.CookieVault
import com.alo.downloader.data.db.TemplateDao
import com.alo.downloader.data.settings.AppSettings
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.data.settings.ThemeMode
import com.alo.downloader.data.settings.UpdateChannel
import com.alo.downloader.telegram.TelegramAuth
import com.alo.downloader.telegram.TelegramRepository
import com.alo.downloader.ui.home.HomeViewModel
import com.alo.downloader.ui.navigation.Routes
import com.alo.downloader.ui.settings.AppLanguage
import com.alo.downloader.update.AppUpdateState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File

/** Presses everything on every screen of the real app; each press must change what it says it changes. */
@OptIn(ExperimentalTestApi::class)
class ScreensTest {
    private val test = AppUnderTest(createTempDir("alo screens"))

    @After
    fun systemLanguageAgain() {
        AppLanguage.tag = ""
    }

    // Settings

    @Test
    fun switches() {
        val appearance = listOf(Switch(R.string.pref_pure_black) { it.pureBlack })
        val download = listOf(
            Switch(R.string.pref_configure_before) { it.configureBeforeDownload },
            Switch(R.string.pref_pick_media) { it.pickMediaItems },
            Switch(R.string.pref_clipboard) { it.clipboardDetection },
            Switch(R.string.pref_playlist) { it.downloadPlaylist },
            Switch(R.string.audio_only) { it.audioOnly },
            Switch(R.string.pref_prefer_av1) { it.preferAv1 },
            Switch(R.string.pref_play_to_find_qualities) { it.playToFindQualities },
            Switch(R.string.pref_subtitles) { it.subtitles },
            Switch(R.string.pref_auto_subtitles) { it.autoSubtitles },
            Switch(R.string.pref_embed_subtitles) { it.embedSubtitles },
            Switch(R.string.pref_crop_thumbnail) { it.cropAudioThumbnail },
            Switch(R.string.pref_embed_thumbnail) { it.embedThumbnail },
            Switch(R.string.pref_write_thumbnail) { it.writeThumbnailFile },
            Switch(R.string.pref_embed_metadata) { it.embedMetadata },
            Switch(R.string.pref_embed_chapters) { it.embedChapters },
            Switch(R.string.pref_page_scan_folders) { it.pageScanFolders },
            Switch(R.string.pref_platform_folders) { it.perPlatformFolders },
            Switch(R.string.pref_restrict_filenames) { it.restrictFilenames },
            Switch(R.string.pref_archive) { it.useArchive },
            Switch(R.string.pref_custom_command) { it.customCommandEnabled },
        )
        val network = listOf(
            Switch(R.string.pref_wifi_only) { it.wifiOnly },
            Switch(R.string.pref_engine_fallback) { it.engineFallback },
            Switch(R.string.pref_proxy) { it.proxyEnabled },
            Switch(R.string.pref_force_ipv4) { it.forceIpv4 },
            Switch(R.string.pref_aria2c) { it.useAria2c },
        )
        val engines = listOf(
            Switch(R.string.pref_use_ytdlp) { it.useYtDlp },
            Switch(R.string.pref_use_gallerydl) { it.useGalleryDl },
            Switch(R.string.pref_use_page_scan) { it.usePageScan },
            Switch(R.string.pref_instagram_browser) { it.instagramBrowser },
            Switch(R.string.pref_auto_update) { it.autoUpdateEngines },
        )
        // Embedding subtitles can only be chosen with subtitles on.
        store { set(SettingKeys.autoSubtitles, true) }
        val pages = mapOf(
            Routes.APPEARANCE to appearance, Routes.DOWNLOAD to download, Routes.NETWORK to network, Routes.ENGINES to engines,
            Routes.ABOUT to listOf(Switch(R.string.app_update_auto) { it.checkAppUpdates }),
        )
        for ((route, switches) in pages) test.run(start = route) {
            for (switch in switches) {
                val before = switch.value(test.settings)
                repeat(2) { time ->
                    item(switch.title).performScrollTo().performClick()
                    until("${text(switch.title)} press ${time + 1}") { switch.value(test.settings) == if (time == 0) !before else before }
                    // The next press turns round what the screen shows, not what is stored.
                    settle(3)
                }
                pressed("$route: ${text(switch.title)}")
            }
        }
    }

    private class Switch(val title: Int, val value: (AppSettings) -> Boolean)

    @Test
    fun choices() {
        store { set(SettingKeys.dynamicColor, false) }
        test.run(start = Routes.APPEARANCE) {
            choose(R.string.pref_theme, text(R.string.theme_dark)) { it.themeMode == ThemeMode.DARK }
            choose(R.string.pref_theme, text(R.string.theme_light)) { it.themeMode == ThemeMode.LIGHT }
        }
        test.run(start = Routes.DOWNLOAD) {
            choose(R.string.pref_audio_format, "MP3") { it.audioFormat == AudioFormat.MP3 }
            choose(R.string.pref_video_quality, "720p") { it.videoQuality.maxHeight == 720 }
            choose(R.string.pref_container, "MKV") { it.container == VideoContainer.MKV }
            item(R.string.pref_sponsorblock_categories, clickable = false).assertExists()
            choose(R.string.pref_sponsorblock, text(R.string.sponsorblock_remove)) { it.sponsorBlock == SponsorBlockMode.REMOVE }
        }
        test.run(start = Routes.ENGINES) {
            choose(R.string.pref_instagram_speed, text(R.string.pref_instagram_speed_steady)) { it.instagramSpeed == PaceSpeed.STEADY }
            choose(R.string.pref_update_channel, text(R.string.channel_nightly)) { it.updateChannel == UpdateChannel.NIGHTLY }
        }
    }

    private fun SkikoComposeUiTest.choose(title: Int, option: String, done: (AppSettings) -> Boolean) {
        item(title).performScrollTo().performClick()
        settle(1)
        onNode(hasText(option) and hasClickAction() and hasAnyAncestor(isDialog())).performScrollTo().performClick()
        until("$option chosen") { done(test.settings) }
        settle(1)
        onAllNodes(isDialog()).assertCountEquals(0)
        pressed("${text(title)} = $option")
    }

    @Test
    fun colours() {
        test.run(start = Routes.APPEARANCE) {
            val swatches = onAllNodes(hasClickAction() and hasNoText())
            val count = swatches.fetchSemanticsNodes().size
            // The back button is the first.
            for (index in 1 until count) if (index <= 5) {
                swatches[index].performClick()
                until("colour $index") { test.settings.run { !dynamicColor && seedColor == index - 1 } }
                pressed("palette $index")
            }
            if (test.text(R.string.pref_dynamic_color_unavailable) !in shown()) {
                item(R.string.pref_dynamic_color).performClick()
                until("Windows' colour") { test.settings.dynamicColor }
                pressed(text(R.string.pref_dynamic_color))
            }
        }
    }

    @Test
    fun sliders() {
        fun SkikoComposeUiTest.slide(number: Int, to: Float, name: Int, done: (AppSettings) -> Boolean) {
            val slider = onAllNodes(hasSlider())[number]
            slider.performScrollTo()
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(to) }
            until("${text(name)} moved") { done(test.settings) }
            pressed(text(name))
        }
        test.run(start = Routes.DOWNLOAD) {
            slide(0, 7f, R.string.pref_channel_limit) { it.channelItemLimit == 70 }
            slide(1, 0f, R.string.pref_profile_limit) { it.profileItemLimit == 0 }
        }
        test.run(start = Routes.NETWORK) {
            slide(0, 4f, R.string.pref_max_concurrent) { it.maxConcurrent == 4 }
            slide(1, 9f, R.string.pref_fragments) { it.concurrentFragments == 9 }
            slide(2, 3f, R.string.pref_request_sleep) { it.requestSleepSeconds == 3.0 }
        }
    }

    @Test
    fun textSettings() {
        store { set(SettingKeys.subtitles, true); setEnum(SettingKeys.sponsorBlock, SponsorBlockMode.MARK); set(SettingKeys.proxyEnabled, true) }
        test.run(start = Routes.DOWNLOAD) {
            type(R.string.pref_subtitle_languages, "ms.*,zh.*", enter = true) { it.subtitleLanguages == "ms.*,zh.*" }
            type(R.string.pref_sponsorblock_categories, "intro", enter = false) { it.sponsorBlockCategories == "intro" }
            refuse(R.string.pref_filename_template, "no ending", R.string.pref_filename_template_error)
            type(R.string.pref_filename_template, "%(id)s.%(ext)s", enter = true) { it.filenameTemplate == "%(id)s.%(ext)s" }
        }
        test.run(start = Routes.NETWORK) {
            refuse(R.string.pref_rate_limit, "fast", R.string.pref_rate_limit_error)
            type(R.string.pref_rate_limit, "2M", enter = true) { it.rateLimit == "2M" }
            refuse(R.string.pref_proxy_url, "proxy", R.string.pref_proxy_error)
            type(R.string.pref_proxy_url, "http://127.0.0.1", enter = false) { it.proxyUrl == "http://127.0.0.1:8080" }
        }
    }

    private fun SkikoComposeUiTest.type(title: Int, value: String, enter: Boolean, done: (AppSettings) -> Boolean) {
        item(title).performScrollTo().performClick()
        settle(1)
        field().performTextReplacement(value)
        if (enter) field().performKeyInput { pressKey(Key.Enter) } else inDialog(R.string.save).performClick()
        until("${text(title)} saved") { done(test.settings) }
        settle(1)
        onAllNodes(isDialog()).assertCountEquals(0)
        pressed("${text(title)} by ${if (enter) "Enter" else "Save"}")
    }

    private fun SkikoComposeUiTest.refuse(title: Int, value: String, why: Int) {
        val before = test.settings
        item(title).performScrollTo().performClick()
        settle(1)
        field().performTextReplacement(value)
        settle(1)
        assertTrue(text(why) in shown())
        inDialog(R.string.save).assertIsNotEnabled()
        field().performKeyInput { pressKey(Key.Enter) }
        inDialog(R.string.cancel).performClick()
        settle(1)
        assertEquals(before, test.settings)
        pressed("${text(title)} refuses $value")
    }

    @Test
    fun languageChangesAtOnceAndStays() {
        AppLanguage.tag = "zh-CN"
        test.run(start = Routes.APPEARANCE) {
            assertTrue("主题" in shown())
            onAllNodes(hasText("简体中文") and hasClickAction()).onFirst().performScrollTo().performClick()
            settle(1)
            onNode(hasText("English") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
            settle(2)
            assertTrue("Theme" in shown())
            assertFalse("主题" in shown())
        }
        AppLanguage.open(File(test.folder, "data"))
        assertEquals("en", AppLanguage.tag)
        test.run { assertTrue(shown().toString(), "Queue" in shown()) }
        pressed("Language")
    }

    // Save folder

    @Test
    fun saveFolder() {
        test.run { assertTrue("the usual folder: ${shown()}", shown().any { it.endsWith("ALO") && File(it).isAbsolute }) }
        val mine = File(test.folder, "我的 下载").apply { mkdirs() }
        store { set(SettingKeys.customTreeUri, mine.toFileUri()) }
        test.run {
            assertTrue(mine.path in shown())
            button(R.string.open_folder).assertIsEnabled()
            button(R.string.change).assertIsEnabled()
        }
        test.run(start = Routes.DOWNLOAD) {
            assertTrue(mine.path in shown())
            item(R.string.pref_location_reset).performScrollTo().performClick()
            until("usual folder again") { test.settings.customTreeUri == null }
            settle(1)
            assertFalse(mine.path in shown())
        }
        store { set(SettingKeys.customTreeUri, File(test.folder, "unplugged").toFileUri()) }
        test.run { until("said that it is gone") { test.text(R.string.save_folder_gone, File(test.folder, "unplugged").path) in shown() } }
        pressed(text(R.string.pref_location))
    }

    // Finding the way

    @Test
    fun everyPageOpensAndGoesBack() {
        test.run(start = Routes.SETTINGS) {
            val pages = listOf(
                R.string.settings_appearance, R.string.settings_download, R.string.settings_network, R.string.settings_accounts,
                R.string.settings_templates, R.string.settings_engines, R.string.settings_about,
            )
            for (page in pages) {
                item(page, last = true).performClick()
                until("${text(page)} opened") { test.text(R.string.settings_download_summary) !in shown() }
                rail(R.string.nav_settings).assertIsSelected()
                icon(R.string.back).performClick()
                until("back from ${text(page)}") { test.text(R.string.settings_download_summary) in shown() }
                settle(3)
                pressed("Settings > ${text(page)} and back")
            }
            item(R.string.settings_download, last = true).performClick()
            until("Download") { test.text(R.string.pref_configure_before) in shown() }
            settle(4)
            item(R.string.settings_templates).performScrollTo().performClick()
            until("Templates") { test.text(R.string.template_none) in shown() }
            settle(4)
            // The lit entry leads back to the first page from anywhere below it.
            rail(R.string.nav_settings).performClick()
            until("Settings again") { test.text(R.string.settings_download_summary) in shown() }
            rail(R.string.nav_library).performClick()
            until("Library") { test.text(R.string.library_empty_title) in shown() }
            rail(R.string.nav_home).performClick()
            until("Home") { test.text(R.string.queue_empty_title) in shown() }
            pressed("side bar")
        }
        test.run(width = 412, start = Routes.ABOUT) {
            item(R.string.diagnostics).performScrollTo().performClick()
            settle(4)
            until("report", 60_000) { shown().any { it.startsWith("ALO ") && "for Windows" in it } }
            onAllNodes(hasText(text(R.string.nav_home))).assertCountEquals(0)
            button(R.string.diagnostics_copy).performClick()
            settle(1)
            assertTrue(clipboard().startsWith("ALO "))
            button(R.string.reload).performClick()
            icon(R.string.back).performClick()
            settle(4)
            assertTrue(test.text(R.string.about_license) in shown())
            pressed("Diagnostics: copy, reload, back")
        }
    }

    // Home

    @Test
    fun linkBox() {
        test.run {
            button(R.string.download, last = true).assertIsNotEnabled()
            copy("https://www.youtube.com/watch?v=pasted")
            icon(R.string.paste).performClick()
            settle(1)
            assertEquals("https://www.youtube.com/watch?v=pasted", input())
            icon(R.string.clear).performClick()
            settle(1)
            assertEquals("", input())
            pressed("paste, clear")

            box().performTextInput("https://www.youtube.com/watch?v=one")
            box().performTextInput("\nhttps://www.youtube.com/watch?v=two")
            item(R.string.audio_only).performClick()
            box().performClick()
            box().performKeyInput { pressKey(Key.Enter) }
            until("both queued") { tasks().map { it.url.takeLast(3) }.toSet() == setOf("one", "two") }
            assertTrue(tasks().all { DownloadOptionsCodec.decode(it.optionsJson).audioOnly })
            until("box empty") { input().isEmpty() }
            pressed("Enter, audio only")

            box().performTextInput("no link here")
            button(R.string.download, last = true).performClick()
            until("told that there is no link") { test.text(R.string.no_link_found) in shown() }
            assertEquals("no link here", input())
            pressed("text without a link")
        }
    }

    @Test
    fun formatSheet() {
        test.run {
            box().performTextInput("https://www.instagram.com/p/abc/")
            icon(R.string.configure_download).performClick()
            settle(3)
            item(R.string.audio_only, last = true).performClick()
            onAllNodesWithText("MP3").onLast().performClick()
            item(R.string.pref_subtitles, last = true).also { it.performScrollTo(); it.performClick() }
            onAllNodesWithText("gallery-dl").onLast().performScrollTo().performClick()
            item(R.string.schedule).performScrollTo().performClick()
            settle(2)
            inDialog(R.string.ok).performClick()
            settle(1)
            button(R.string.download, last = true).performScrollTo().performClick()
            until("scheduled") { tasks().singleOrNull()?.status == DownloadStatus.SCHEDULED }
            val task = tasks().single()
            assertEquals("gallery-dl", task.forcedEngine)
            DownloadOptionsCodec.decode(task.optionsJson).run { assertTrue(audioOnly && subtitles && audioFormat == AudioFormat.MP3) }
            settle(3)
            onAllNodes(isDialog()).assertCountEquals(0)
            pressed("format sheet: audio, MP3, subtitles, engine, schedule, download")

            box().performTextReplacement("https://www.instagram.com/p/def/")
            icon(R.string.configure_download).performClick()
            settle(3)
            onAllNodesWithText("1080p").onLast().performClick()
            icon(R.string.close).performClick()
            settle(3)
            onAllNodes(isDialog()).assertCountEquals(0)
            assertEquals(1, tasks().size)
            assertEquals("https://www.instagram.com/p/def/", input())
            pressed("format sheet: close")
        }
        store { set(SettingKeys.configureBeforeDownload, true) }
        test.run {
            box().performTextInput("https://www.instagram.com/p/ghi/")
            box().performKeyInput { pressKey(Key.Enter) }
            settle(3)
            onAllNodesWithText("1080p").onLast().performClick()
            button(R.string.download, last = true).performScrollTo().performClick()
            until("queued") { tasks().size == 2 }
            assertEquals(1080, tasks().maxBy { it.createdAt }.let { DownloadOptionsCodec.decode(it.optionsJson).videoQuality.maxHeight })
            pressed("choose format before downloading")
        }
    }

    @Test
    fun clipboardCard() {
        test.run {
            val home = test.viewModel<HomeViewModel>()
            fun offer(link: String) {
                AppUnderTest.put(home, "_clipboardLink", link)
                settle(1)
                assertTrue(link in shown())
            }
            offer("https://www.youtube.com/watch?v=a")
            icon(R.string.dismiss).performClick()
            settle(1)
            assertFalse(test.text(R.string.clipboard_link_found) in shown())
            offer("https://www.instagram.com/p/b/")
            button(R.string.configure_download).performClick()
            settle(3)
            icon(R.string.close).performClick()
            settle(3)
            offer("https://www.youtube.com/watch?v=c")
            onAllNodes(hasText(text(R.string.download)) and hasClickAction()).onLast().performClick()
            until("queued") { tasks().singleOrNull()?.url?.endsWith("c") == true }
            pressed("clipboard card: dismiss, choose format, download")
        }
    }

    @Test
    fun updateCard() {
        val release = AppRelease("9.9.9", "ALO.msi", "http://127.0.0.1:9/a", "http://127.0.0.1:9/b", 98_000_000)
        test.run {
            AppUnderTest.put(test.updater, "_state", AppUpdateState.Available(release))
            settle()
            assertTrue(shown().any { "9.9.9" in it })
            icon(R.string.dismiss).performClick()
            settle(2)
            assertFalse(shown().any { "9.9.9" in it })
            pressed("update card: close")
        }
    }

    @Test
    fun taskButtons() {
        test.fillLibrary()
        test.run(height = 6000) {
            fun card(title: String) = hasText(title, substring = true)
            fun status(id: String) = tasks().find { it.id == id }?.status

            until("the queue") { text(R.string.action_cancel) in shown() }
            val canceled = tasks().count { it.status == DownloadStatus.CANCELED }
            onAllNodes(hasText(text(R.string.action_cancel)) and hasClickAction()).onLast().performClick()
            until("canceled") { tasks().count { it.status == DownloadStatus.CANCELED } == canceled + 1 }
            pressed("Cancel")
            val paused = tasks().count { it.status == DownloadStatus.PAUSED }
            onAllNodes(hasText(text(R.string.action_pause)) and hasClickAction()).onLast().performClick()
            until("paused") { tasks().count { it.status == DownloadStatus.PAUSED } == paused + 1 }
            pressed("Pause")
            onAllNodes(hasText(text(R.string.action_resume)) and hasClickAction()).onFirst().performClick()
            until("one resumed") { tasks().count { it.status == DownloadStatus.PAUSED } == paused }
            pressed("Resume")

            onAllNodes(hasText(text(R.string.error_show_details)) and hasClickAction()).onFirst().performClick()
            settle(2)
            onAllNodes(hasText(text(R.string.error_hide_details)) and hasClickAction()).onFirst().performClick()
            onAllNodes(hasText(text(R.string.error_copy)) and hasClickAction()).onFirst().performClick()
            settle(1)
            assertTrue(clipboard(), clipboard().startsWith("ALO Downloader") && "https://" in clipboard())
            pressed("error: show, hide, copy")

            // The right mouse button opens the same menu as the three dots.
            onNode(card("Canceled one")).performMouseInput { rightClick() }
            settle(1)
            val byMouse = menu()
            onNode(hasText(text(R.string.action_copy_link)) and hasAnyAncestor(isPopup())).performClick()
            settle(1)
            assertEquals("https://www.tiktok.com/@a/video/1", clipboard())
            onAllNodes(hasContentDescription(text(R.string.more))).onLast().performClick()
            settle(1)
            assertEquals(menu(), byMouse)
            onNode(hasText(text(R.string.action_delete)) and hasAnyAncestor(isPopup())).performClick()
            until("deleted") { status("canceled") == null }
            pressed("menu by dots and right click: copy link, delete")

            onAllNodes(hasText(test.text(R.string.action_login_platform, "Instagram")) and hasClickAction()).onFirst().performClick()
            until("login page") { test.text(R.string.login_window_again) in shown() }
            icon(R.string.close).performClick()
            settle(4)
            pressed("Log in from a failed download")
        }
    }

    // Library

    @Test
    fun library() {
        test.fillLibrary()
        test.run(start = Routes.LIBRARY, height = 1600) {
            assertTrue("森林的骨姑 MV" in shown())
            item(R.string.filter_audio).performClick()
            until("only audio") { "五月天 演唱会现场录音" in shown() && "森林的骨姑 MV" !in shown() }
            item(R.string.filter_all).performClick()
            onAllNodes(hasText("X") and hasClickAction()).onFirst().performClick()
            until("only X") { "A photo from X" in shown() && "森林的骨姑 MV" !in shown() }
            onAllNodes(hasText("X") and hasClickAction()).onFirst().performClick()
            pressed("filters")

            icon(R.string.search).performClick()
            settle(1)
            box().performTextInput("penang")
            until("found") { "Weekend in Penang" in shown() && "A photo from X" !in shown() }
            icon(R.string.clear).performClick()
            icon(R.string.search).performClick()
            until("everything again") { "A photo from X" in shown() }
            pressed("search")

            icon(R.string.view_grid).performClick()
            settle(3)
            onAllNodes(hasContentDescription("penang-1.jpg")).assertCountEquals(1)
            icon(R.string.view_list).performClick()
            settle(3)
            pressed("gallery and list")

            onNode(hasText("Weekend in Penang") and hasClickAction()).performClick()
            settle(4)
            assertTrue(shown().toString(), shown().any { "penang-1.jpg" in it })
            icon(R.string.back).performClick()
            settle(4)
            pressed("open a download")

            val photo = File(test.folder, "Downloads/ALO/photo.png")
            onNode(hasText("A photo from X") and hasClickAction()).performMouseInput { rightClick() }
            settle(1)
            onNode(hasText(text(R.string.action_delete)) and hasAnyAncestor(isPopup())).performClick()
            settle(1)
            inDialog(R.string.cancel).performClick()
            assertTrue(photo.exists())
            onNode(hasText("A photo from X") and hasClickAction()).performMouseInput { rightClick() }
            settle(1)
            onNode(hasText(text(R.string.action_delete)) and hasAnyAncestor(isPopup())).performClick()
            settle(1)
            onNode(hasAnyAncestor(isDialog()) and hasClickAction() and hasNoText()).performClick()
            inDialog(R.string.action_delete).performClick()
            until("file deleted") { !photo.exists() && tasks().none { it.title == "A photo from X" } }
            pressed("delete with its files")

            icon(R.string.clear_history).performClick()
            settle(1)
            inDialog(R.string.clear).performClick()
            until("history empty") { test.text(R.string.library_empty_title) in shown() }
            assertTrue("files stay", File(test.folder, "Downloads/ALO/penang-1.jpg").exists())
            pressed("clear history")
        }
    }

    // Templates

    @Test
    fun templates() {
        val dao = test.single<TemplateDao>()
        fun all() = runBlocking { dao.observeAll().first() }
        test.run(start = Routes.TEMPLATES) {
            icon(R.string.template_add).performClick()
            settle(1)
            inDialog(R.string.save).assertIsNotEnabled()
            val fields = onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog()))
            fields[0].performTextInput("小文件")
            fields[1].performTextInput("-f \"worst")
            settle(1)
            assertTrue(test.text(R.string.template_quote_error) in shown())
            inDialog(R.string.save).assertIsNotEnabled()
            fields[1].performTextReplacement("-f worst")
            onNode(hasText("gallery-dl") and hasAnyAncestor(isDialog())).performClick()
            inDialog(R.string.save).performClick()
            until("made") { all().singleOrNull()?.run { name == "小文件" && arguments == "-f worst" && engine == "gallery-dl" } == true }
            settle(2)
            pressed("template: new")

            onNode(hasText("小文件") and hasClickAction()).performClick()
            settle(1)
            onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog()))[0].performTextReplacement("Small files")
            inDialog(R.string.save).performClick()
            until("renamed") { all().single().name == "Small files" }
            settle(2)
            onAllNodes(hasClickAction() and hasRadio()).onLast().performClick()
            until("selected") { test.settings.run { customCommandEnabled && selectedTemplateId == all().single().id } }
            onAllNodes(hasClickAction() and hasRadio()).onFirst().performClick()
            until("none") { !test.settings.customCommandEnabled }
            icon(R.string.action_delete).performClick()
            until("deleted") { all().isEmpty() }
            pressed("template: edit, select, none, delete")
        }
    }

    // Accounts

    @Test
    fun accounts() {
        val vault = test.single<CookieVault>()
        fun cookie(domain: String, name: String) = CookieEntry(domain, true, "/", true, 4_000_000_000, name, "123456")
        vault.put(Platform.X, listOf(cookie(".x.com", "auth_token")), CookieSource.IMPORT)
        vault.put(Platform.GENERIC, listOf(cookie(".example.com", "sid")), CookieSource.IMPORT)
        test.run(start = Routes.ACCOUNTS, height = 2200) {
            until("the saved login: ${shown()}") { "example.com" in shown() }
            onAllNodes(hasContentDescription(text(R.string.more))).onLast().performClick()
            settle(1)
            onNode(hasText(text(R.string.cookies_clear)) and hasAnyAncestor(isPopup())).performClick()
            until("site forgotten") { "example.com" !in shown() && vault.get(Platform.GENERIC) == null }
            pressed("website login: clear")

            val x = Platform.cookiePlatforms.filter { it != Platform.GENERIC }.indexOf(Platform.X)
            onAllNodes(hasContentDescription(text(R.string.more)))[x].performClick()
            settle(1)
            onNode(hasText(text(R.string.cookies_clear)) and hasAnyAncestor(isPopup())).performClick()
            until("X forgotten") { vault.get(Platform.X) == null }
            pressed("platform login: clear")

            onAllNodes(hasContentDescription(text(R.string.action_login))).onFirst().performClick()
            until("login page") { test.text(R.string.login_window_again) in shown() }
            icon(R.string.close).performClick()
            settle(4)
            pressed("platform login: log in")

            item(R.string.site_login).performClick()
            settle(1)
            field().performTextInput("not an address")
            inDialog(R.string.site_open).performClick()
            settle(1)
            assertTrue(test.text(R.string.site_address_invalid) in shown())
            field().performTextReplacement("example.com")
            field().performKeyInput { pressKey(Key.Enter) }
            until("login page of the site") { test.text(R.string.login_window_again) in shown() }
            icon(R.string.close).performClick()
            settle(4)
            pressed("website login: address, Enter")

            item(R.string.telegram_account).performClick()
            settle(4)
            assertTrue(test.text(R.string.telegram_get_api) in shown())
            pressed("Telegram account")
        }
    }

    @Test
    fun telegramSteps() {
        val telegram = test.single<TelegramRepository>()
        fun step(auth: TelegramAuth) = AppUnderTest.put(telegram, "_auth", auth)
        test.run(start = Routes.TELEGRAM) {
            button(R.string.telegram_continue).assertIsNotEnabled()
            onAllNodes(hasSetTextAction())[0].performTextInput("12a34")
            onAllNodes(hasSetTextAction())[1].performTextInput("0123456789abcdef0123456789abcdef")
            settle(1)
            assertTrue("1234" in shown())
            button(R.string.telegram_continue).assertIsEnabled()
            pressed("Telegram: API ID and hash")

            step(TelegramAuth.WaitCode("+60123456789", 0))
            settle(2)
            button(R.string.telegram_continue).assertIsNotEnabled()
            field(dialog = false).performTextInput("12345")
            settle(1)
            button(R.string.telegram_continue).assertIsEnabled()
            button(R.string.telegram_resend).assertIsEnabled()
            button(R.string.telegram_change_number).performClick()
            settle(1)
            assertTrue(test.text(R.string.telegram_phone) in shown())
            onAllNodes(hasText(text(R.string.back)) and hasClickAction()).onLast().performClick()
            settle(1)
            assertFalse(test.text(R.string.telegram_phone) in shown())
            pressed("Telegram: code, resend, change number")

            step(TelegramAuth.Ready)
            settle(2)
            button(R.string.telegram_logout).assertIsEnabled()
            button(R.string.telegram_reset).performClick()
            until("back to the start") { telegram.auth.value == TelegramAuth.NotConfigured }
            pressed("Telegram: remove")
        }
    }

    // Mouse and keyboard

    @Test
    fun wheelMovesTheChips() {
        test.fillLibrary()
        test.run(width = 412, start = Routes.LIBRARY) {
            val chip = onNode(hasText(text(R.string.filter_image)) and hasClickAction())
            val before = chip.fetchSemanticsNode().boundsInRoot.left
            chip.performMouseInput { moveTo(center); scroll(3f) }
            settle(2)
            val after = chip.fetchSemanticsNode().boundsInRoot.left
            assertTrue("$before to $after", after < before - 50)
            pressed("wheel over chips")
        }
    }

    @Test
    fun hoveringNamesAButton() {
        test.run(start = Routes.LIBRARY) {
            icon(R.string.clear_history).performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(1000)
            settle(2)
            onAllNodesWithText(text(R.string.clear_history)).assertCountEquals(1)
            pressed("tooltip")
        }
    }

    @Test
    fun tabGoesThroughTheHomeScreenInOrder() {
        test.run {
            box().performTextInput("https://x.com/a")
            box().performMouseInput { click() }
            val order = mutableListOf<String>()
            repeat(12) {
                onAllNodes(isFocusedNode()).onLast().performKeyInput { pressKey(Key.Tab) }
                settle(1)
                order += onAllNodes(isFocusedNode()).fetchSemanticsNodes().lastOrNull()?.let { node ->
                    (node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()).orEmpty()
                }.orEmpty()
            }
            println("TAB ${order.joinToString(" > ")}")
            val expected = listOf(R.string.clear, R.string.audio_only, R.string.configure_download, R.string.download, R.string.open_folder, R.string.change).map { text(it) }
            assertEquals(expected, order.filter { it in expected }.distinct())
        }
    }

    // Helpers

    private fun text(id: Int) = test.text(id)

    private fun store(change: suspend SettingsRepository.() -> Unit) = runBlocking { test.app.settings().change() }

    private fun tasks() = runBlocking { DownloadStatus.entries.let { test.app.taskDao().withStatus(it) } }

    private fun copy(text: String) = Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)

    private fun clipboard() = Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String

    private fun pressed(what: String) = println("PRESSED $what")

    private fun hasNoText() = SemanticsMatcher("has no text") {
        it.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty()
    }

    private fun hasRadio() = SemanticsMatcher("is a radio button") {
        it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton
    }

    private fun hasSlider() = SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)

    private fun isFocusedNode() = SemanticsMatcher.expectValue(SemanticsProperties.Focused, true)

    private fun SkikoComposeUiTest.item(title: Int, clickable: Boolean = true, last: Boolean = false): SemanticsNodeInteraction {
        val nodes = onAllNodes(if (clickable) hasText(text(title)) and hasClickAction() else hasText(text(title)))
        return if (last) nodes.onLast() else nodes.onFirst()
    }

    private fun SkikoComposeUiTest.button(title: Int, last: Boolean = false) = item(title, last = last)

    private fun SkikoComposeUiTest.rail(title: Int) =
        onAllNodes(hasText(text(title)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).onFirst()

    private fun SkikoComposeUiTest.icon(description: Int) = onAllNodes(hasContentDescription(text(description)) and hasClickAction()).onLast()

    private fun SkikoComposeUiTest.inDialog(title: Int) = onNode(hasText(text(title)) and hasClickAction() and hasAnyAncestor(isDialog()))

    private fun SkikoComposeUiTest.field(dialog: Boolean = true) =
        onNode(if (dialog) hasSetTextAction() and hasAnyAncestor(isDialog()) else hasSetTextAction())

    private fun SkikoComposeUiTest.box() = onAllNodes(hasSetTextAction()).onFirst()

    private fun SkikoComposeUiTest.input() = box().fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun SkikoComposeUiTest.menu() =
        onAllNodes(hasClickAction() and hasAnyAncestor(isPopup())).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].joinToString { t -> t.text } }

    private fun SkikoComposeUiTest.shown(): List<String> = onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text)
        }

    private fun SkikoComposeUiTest.until(what: String, within: Long = 10_000, done: () -> Boolean) {
        val end = System.currentTimeMillis() + within
        while (!done()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Not within $within ms: $what. On the screen: ${shown()}")
            settle(1)
        }
    }
}
