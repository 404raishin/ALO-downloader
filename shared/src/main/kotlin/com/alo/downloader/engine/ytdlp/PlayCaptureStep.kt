package com.alo.downloader.engine.ytdlp

import android.util.Log
import com.alo.downloader.core.engine.EngineJob
import com.alo.downloader.core.engine.PlayCapture
import com.alo.downloader.data.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** A manifest to download instead of the page, with the arguments it needs. */
data class PlayCapturePlan(val url: String, val extraArgs: List<String>)

/** What [PlayCaptureStep] found: the line to show the user, and a plan when the browser won. */
data class PlayCaptureOutcome(val summary: String, val plan: PlayCapturePlan?)

/**
 * Before a general website is downloaded: asks yt-dlp which resolutions the page offers, plays the
 * page in a hidden browser to catch the quality list its player loads, and decides which to use.
 * See [PlayCapture].
 */
@Singleton
class PlayCaptureStep @Inject constructor(
    private val settings: SettingsRepository,
    private val fetcher: MediaInfoFetcher,
    private val sniffer: ManifestSniffer,
    private val notes: QualityNotes,
) {
    suspend fun applies(job: EngineJob): Boolean {
        val o = job.options
        return PlayCapture.eligible(job.platform, o.audioOnly, o.formatId, o.playlistItems != null || o.itemsEngine != null, job.url) &&
            runCatching { settings.current().playToFindQualities }.getOrDefault(false)
    }

    suspend fun run(job: EngineJob): PlayCaptureOutcome = coroutineScope {
        val pageInfo = async { fetcher.fetch(job.url, job.options).getOrNull() }
        val sniff = async {
            try {
                sniffer.sniff(job.url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "${job.taskId}: hidden browser failed", e)
                null
            }
        }
        val page = pageInfo.await()
        val pageHeights = PlayCapture.heights(page)
        if (!PlayCapture.worthPlaying(pageHeights)) {
            sniff.cancel()
            return@coroutineScope finish(PlayCapture.summary(pageHeights, null, used = false), null)
        }
        val sniffed = sniff.await()
        val headers = PlayCapture.headerArgs(job.url)
        var best: Pair<String, List<Int>>? = null
        val captured = mutableListOf<Int>()
        for (url in PlayCapture.candidates(sniffed?.manifests.orEmpty())) {
            val heights = PlayCapture.heights(fetcher.fetch(url, job.options, headers, cookieUrl = job.url).getOrNull())
            captured += heights
            if ((heights.maxOrNull() ?: 0) > (best?.second?.maxOrNull() ?: 0)) best = url to heights
        }
        val capturedHeights = captured.distinct().sorted()
        val use = best != null && PlayCapture.shouldUse(pageHeights, best.second)
        val plan = if (use) {
            PlayCapturePlan(best!!.first, headers + PlayCapture.titleArgs(page?.title ?: sniffed?.pageTitle))
        } else {
            null
        }
        finish(PlayCapture.summary(pageHeights, capturedHeights, use), plan)
    }

    private fun finish(summary: String, plan: PlayCapturePlan?): PlayCaptureOutcome {
        Log.i(TAG, summary)
        notes.add(summary)
        return PlayCaptureOutcome(summary, plan)
    }

    private companion object {
        const val TAG = "PlayCapture"
    }
}

/** The last few quality summaries, for Settings > Diagnostics (no URLs in them). */
@Singleton
class QualityNotes @Inject constructor() {
    private val notes = ArrayDeque<String>()

    @Synchronized fun add(summary: String) {
        val time = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date())
        notes.addFirst("$time  $summary")
        while (notes.size > MAX) notes.removeLast()
    }

    @Synchronized fun recent(): List<String> = notes.toList()

    private companion object {
        const val MAX = 10
    }
}
