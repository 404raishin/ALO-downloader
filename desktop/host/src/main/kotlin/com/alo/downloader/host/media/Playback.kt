package com.alo.downloader.host.media

import com.alo.downloader.host.AppLog
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Plays one downloaded video or song with ffmpeg. The window asks for the [frame] to show each
 * time it draws; every method returns at once.
 */
class Playback(
    private val tools: MediaTools,
    private val file: File,
    val facts: MediaFacts,
    view: PixelSize,
    private val openSound: () -> SoundOutput? = SoundOutput::system,
) : AutoCloseable {
    private class Run(val from: Double, @Volatile var video: VideoFeed?, val audio: AudioFeed?) {
        val clock = PlayClock(from)
        @Volatile var started = false
        @Volatile var showed = false
        var videoSince = System.nanoTime()
        var lastHeard = 0.0
    }

    private val thread = Executors.newSingleThreadScheduledExecutor { Thread(it, "media-player").apply { isDaemon = true } }
    @Volatile private var run: Run? = null
    @Volatile private var goal: Double? = 0.0
    @Volatile private var view = view
    @Volatile private var closed = false

    @Volatile var playing = false
        private set
    @Volatile var ended = false
        private set
    /** ffmpeg gets nothing out of the file. */
    @Volatile var failed = false
        private set

    /** 0 to 1. */
    @Volatile var volume = 1f
        set(value) {
            field = value
            run?.audio?.volume = value
        }

    val loaded: Boolean get() = goal == null && run?.started == true
    val soundless: Boolean get() = run?.audio?.soundless == true
    val position: Double get() = (goal ?: run?.clock?.seconds ?: 0.0).coerceIn(0.0, facts.seconds ?: Double.MAX_VALUE)

    init {
        onThread { restart(0.0) }
        thread.scheduleWithFixedDelay({ guarded(::tick) }, 10, 10, TimeUnit.MILLISECONDS)
    }

    fun play() {
        if (ended) seek(0.0)
        playing = true
    }

    fun pause() {
        playing = false
    }

    fun seek(seconds: Double) {
        val target = seconds.coerceIn(0.0, facts.seconds?.let { (it - 0.1).coerceAtLeast(0.0) } ?: Double.MAX_VALUE)
        synchronized(this) { goal = target }
        ended = false
        // Holding an arrow key asks faster than ffmpeg starts; only the last wish counts.
        onThread { if (goal == target) restart(target) }
    }

    /** The space for the picture in pixels. Decoding more than that would be wasted work. */
    fun fit(space: PixelSize) {
        view = space
        onThread {
            val now = run ?: return@onThread
            val shown = now.video?.size ?: return@onThread
            if (pictureSize().width > shown.width * 1.1) replaceVideo(now)
        }
    }

    /** The picture that is due now, or null when the one on the screen still is. */
    fun frame(): Frame? {
        if (goal != null) return null
        val now = run ?: return null
        val video = now.video ?: return null
        val time = now.clock.seconds
        var due: Frame? = null
        while (true) {
            val next = video.frames.peek() ?: break
            if (now.showed && next.seconds > time) break
            video.frames.poll()
            due?.recycle()
            due = next
            now.showed = true
        }
        return due
    }

    /** Lets go of the file, a moment later. */
    override fun close() {
        if (closed) return
        closed = true
        thread.execute { run?.let(::end) }
        thread.shutdown()
    }

    private fun pictureSize(): PixelSize {
        val size = facts.size!!
        return size.within(PixelSize(minOf(view.width, MOST.width), minOf(view.height, MOST.height)))
    }

    private fun restart(from: Double) {
        run?.let(::end)
        val video = facts.size?.let { VideoFeed(tools, file, facts, from, pictureSize()) }
        val audio = try {
            if (facts.hasAudio) AudioFeed(tools, file, from, openSound).also { it.volume = volume } else null
        } catch (e: Exception) {
            video?.close()
            throw e
        }
        run = Run(from, video, audio)
        synchronized(this) { if (goal == from) goal = null }
    }

    private fun replaceVideo(run: Run) {
        run.video?.close()
        // The time ffmpeg needs to get there.
        run.video = VideoFeed(tools, file, facts, run.clock.seconds + if (playing) 0.3 else 0.0, pictureSize())
        run.videoSince = System.nanoTime()
        if (!playing) run.showed = false
    }

    private fun end(run: Run) {
        run.video?.close()
        run.audio?.close()
    }

    private fun tick() {
        val now = run ?: return
        if (goal != null) return
        val video = now.video
        val audio = now.audio
        if (!now.started) {
            if (video != null && !video.delivered && !video.ended || audio != null && !audio.primed) return
            now.started = true
            val nothing = if (video != null) !video.delivered else audio!!.written == 0.0
            if (nothing) {
                playing = false
                if (now.from == 0.0) failed = true else ended = true
            }
        }
        val on = playing && !ended && !failed
        now.move(on)
        if (!on) return
        if (audio != null) {
            val before = System.nanoTime()
            val heard = audio.heard
            // A thread that was held up here has an old number, which would make the film jump.
            if (heard != now.lastHeard && System.nanoTime() - before < 5_000_000) now.clock.follow(now.from + heard, before)
            now.lastHeard = heard
        }
        val time = now.clock.seconds
        val soundOver = audio == null || audio.ended && time >= now.from + audio.written
        if ((video == null || video.ended && video.frames.isEmpty()) && soundOver) {
            ended = true
            playing = false
            now.move(false)
        } else if (video?.frames?.peek()?.let { time - it.seconds > 2 } == true && System.nanoTime() - now.videoSince > 5_000_000_000) {
            // Too slow for this video: better to leave some out than to stay behind the sound.
            replaceVideo(now)
        }
    }

    private var running: Run? = null

    private fun Run.move(on: Boolean) {
        if ((running === this) == on) return
        running = if (on) this else null
        clock.run(on)
        audio?.run(on)
    }

    private fun onThread(work: () -> Unit) {
        if (!closed) runCatching { thread.execute { guarded(work) } }
    }

    private fun guarded(work: () -> Unit) {
        if (closed || failed) return
        try {
            work()
        } catch (e: Exception) {
            AppLog.write('E', "Media", "Cannot play ${file.name}", e)
            goal = null
            failed = true
        }
    }

    private companion object {
        /** What ffmpeg, the way into ALO and the window manage 60 times a second. */
        val MOST = PixelSize(2560, 1440)
    }
}
