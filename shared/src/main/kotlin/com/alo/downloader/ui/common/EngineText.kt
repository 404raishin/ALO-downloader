package com.alo.downloader.ui.common

import com.alo.downloader.R
import com.alo.downloader.platform.AppStrings

/**
 * The engines report in English, which is what logs and copied errors need. This is the wording the
 * screens and notifications show instead; lines it does not know (yt-dlp's own output) stay as they are.
 */
object EngineText {
    fun localize(strings: AppStrings, text: String): String {
        val (prefix, rest) = FILE_ERROR.matchEntire(text)?.destructured ?: return whole(strings, text)
        return whole(strings, prefix) + ": " + whole(strings, rest)
    }

    /** The string for [text] and what to fill in, or null when there is none. */
    fun find(text: String): Pair<Int, List<String>>? {
        val line = text.removePrefix("[ALO] ").trim()
        return LINES.firstNotNullOfOrNull { (pattern, id) -> pattern.matchEntire(line)?.let { id to it.groupValues.drop(1) } }
    }

    private fun whole(strings: AppStrings, text: String): String =
        find(text)?.let { (id, values) -> strings.get(id, *values.toTypedArray()) } ?: text

    private val FILE_ERROR = Regex("""(File \d+ of \d+): (.*)""", RegexOption.DOT_MATCHES_ALL)

    private val LINES = listOf(
        """Opening the post in ALO's browser""" to R.string.engine_text_opening_post,
        """File (\d+) of (\d+)""" to R.string.engine_text_file_of,
        """Page file (\d+) of (\d+): (.*)""" to R.string.engine_text_page_file_of,
        """ALO's browser stopped: .*""" to R.string.engine_text_browser_stopped,
        """ALO's browser could not list this page""" to R.string.engine_text_browser_no_list,
        """ALO's browser needs Android 9 or newer""" to R.string.engine_text_browser_android,
        """Instagram wants to check the account.*""" to R.string.engine_text_ig_check,
        """Instagram refuses more requests for now.*""" to R.string.engine_text_ig_rate,
        """Instagram did not accept the saved login.*""" to R.string.engine_text_ig_login,
        """The site shows this only after a login.*""" to R.string.engine_text_needs_login,
        """Instagram says this page does not exist.*""" to R.string.engine_text_ig_missing,
        """This link leads to a profile\..*: (\S+)""" to R.string.engine_text_share_profile,
        """No media found on the page.*""" to R.string.engine_text_no_media,
        """This post has no photo or video|No photo or video in this post""" to R.string.engine_text_post_empty,
        """The picked files are no longer in this post|None of the picked items are in this post any more""" to R.string.engine_text_picked_gone,
        """The files are no longer there\..*""" to R.string.engine_text_files_gone,
        """Nothing was picked from the page""" to R.string.engine_text_nothing_picked,
        """Nothing could be downloaded""" to R.string.engine_text_nothing_downloaded,
        """The server sent no file|Empty response|The file was empty""" to R.string.engine_text_empty_file,
        """The address gave a web page .*""" to R.string.engine_text_got_web_page,
        """Fast YouTube clients failed, retrying with yt-dlp's defaults""" to R.string.engine_text_retry_clients,
        """aria2c failed, retrying with yt-dlp's own downloader""" to R.string.engine_text_retry_aria2c,
        """Subtitles could not be downloaded, retrying without them""" to R.string.engine_text_retry_subtitles,
        """gallery-dl has no extractor for this site, reading the page with its generic extractor""" to R.string.engine_text_generic_page,
        """The site blocked the download, retrying as a browser""" to R.string.engine_text_retry_as_browser,
        """Playing the video in a hidden browser to find all qualities""" to R.string.engine_text_playing_hidden,
        """Downloading the higher quality failed, downloading the page's own video instead""" to R.string.engine_text_quality_fallback,
        """Qualities found\..* Downloading the best from the (?:browser|page): (\d+)p\.""" to R.string.engine_text_quality_best,
        """Qualities found\..*""" to R.string.engine_text_quality_unknown,
        """Not a Telegram post link""" to R.string.engine_text_tg_not_post,
        """Log in to Telegram in ALO to download from private chats""" to R.string.engine_text_tg_private,
        """This media is only available through a Telegram account\..*""" to R.string.engine_text_tg_account,
        """The public preview of this channel shows no media\..*""" to R.string.engine_text_tg_no_preview,
        """None of the picked items are in this channel's preview any more""" to R.string.engine_text_tg_picked_gone,
        """Log in to Telegram in ALO to use invite links""" to R.string.engine_text_tg_invite,
        """Join this chat in Telegram first;.*""" to R.string.engine_text_tg_join,
        """No downloadable media in this message""" to R.string.engine_text_tg_no_media,
        """Some files of this post need a Telegram login, downloading the others""" to R.string.engine_text_tg_partial,
        """Message not found or not accessible""" to R.string.engine_text_tg_not_found,
        """Download incomplete|Range ended early""" to R.string.engine_text_incomplete,
        """PHONE_NUMBER_INVALID""" to R.string.engine_text_tg_phone,
        """PHONE_CODE_INVALID""" to R.string.engine_text_tg_code,
        """PHONE_CODE_EXPIRED""" to R.string.engine_text_tg_code_expired,
        """PASSWORD_HASH_INVALID""" to R.string.engine_text_tg_password,
        """API_ID_INVALID.*""" to R.string.engine_text_tg_api,
        """(?:Too Many Requests: retry after |FLOOD_WAIT_)(\d+)""" to R.string.engine_text_tg_wait,
    ).map { (pattern, id) -> Regex(pattern, RegexOption.DOT_MATCHES_ALL) to id }
}
