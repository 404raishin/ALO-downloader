package com.alo.downloader.host.media

import com.alo.downloader.host.AppLog
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread
import kotlin.math.abs

/** A decoded picture: BGRA pixels, shown from [seconds] on. */
class Frame internal constructor(val pixels: ByteArray, val size: PixelSize, val seconds: Double, private val pool: ConcurrentLinkedQueue<ByteArray>) {
    /** Gives the memory back: a second of video is hundreds of megabytes. */
    fun recycle() {
        pool.offer(pixels)
    }
}

private fun startAt(seconds: Double) = if (seconds <= 0) emptyList() else listOf("-ss", "%.3f".format(Locale.ROOT, seconds))

/** Decodes the pictures of [file] from [from] on. It waits while nobody takes them, so pausing needs nothing. */
internal class VideoFeed(tools: MediaTools, file: File, private val facts: MediaFacts, private val from: Double, val size: PixelSize) : AutoCloseable {
    val frames = ArrayBlockingQueue<Frame>(4)

    @Volatile var ended = false
        private set
    @Volatile var delivered = false
        private set
    @Volatile private var closed = false

    private val pool = ConcurrentLinkedQueue<ByteArray>()

    // Not the process's output: Windows' pipes for that hold 4 KB, too slow for 250 MB a second.
    private val server = ServerSocket().apply {
        receiveBufferSize = 4 shl 20
        soTimeout = 200
        bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 1)
    }
    private val program = try {
        MediaProgram(
            listOf(tools.ffmpeg.path, "-nostdin", "-v", "error") + startAt(from) + MediaProgram.input(file) + listOf(
                "-map", "0:V:0", "-an", "-sn", "-dn", "-vf", MediaTools.videoFilter(facts, size) + ",format=bgra",
                // Evenly spaced, so the number of a frame says when to show it.
                "-fps_mode", "cfr", "-r", facts.frameRate, "-f", "rawvideo", "tcp://127.0.0.1:${server.localPort}?send_buffer_size=${4 shl 20}",
            ),
        )
    } catch (e: Exception) {
        server.close()
        throw e
    }
    private val reader = thread(isDaemon = true, name = "media-video") {
        try {
            server.use { accept(it) }?.use { read(it.getInputStream()) }
        } catch (_: InterruptedException) {
        } catch (e: IOException) {
            if (!closed) AppLog.write('W', "Media", "Video stopped", e)
        } finally {
            ended = true
        }
    }

    private fun accept(server: ServerSocket): Socket? {
        while (!closed) {
            val alive = program.isAlive
            try {
                return server.accept()
            } catch (_: SocketTimeoutException) {
                if (!alive) return null
            }
        }
        return null
    }

    private fun read(input: InputStream) {
        val bytes = size.width * size.height * 4
        var number = 0L
        while (!closed) {
            val pixels = pool.poll() ?: ByteArray(bytes)
            if (input.readNBytes(pixels, 0, bytes) < bytes) return
            delivered = true
            frames.put(Frame(pixels, size, from + number++ / facts.framesPerSecond, pool))
        }
    }

    override fun close() {
        closed = true
        program.close()
        reader.interrupt()
    }
}

/** Decodes the sound of [file] from [from] on and plays it. */
internal class AudioFeed(tools: MediaTools, file: File, from: Double, private val openSound: () -> SoundOutput?) : AutoCloseable {
    @Volatile var volume = 1f
    @Volatile var soundless = false
        private set
    /** Seconds of sound given to the speakers. */
    @Volatile var written = 0.0
        private set
    @Volatile var ended = false
        private set
    @Volatile private var closed = false
    @Volatile private var running = false

    // Only touched under the lock of this feed.
    private var sound: SoundOutput = open()
    private var given = 0L
    private var heardBefore = 0L
    private var restarts = 0

    val primed get() = ended || written >= 0.1

    /** Seconds heard since the start of this feed. */
    val heard: Double @Synchronized get() = (heardBefore + sound.heard).toDouble() / SoundOutput.BYTES_PER_SECOND

    private val program = try {
        MediaProgram(
            listOf(tools.ffmpeg.path, "-nostdin", "-v", "error") + startAt(from) + MediaProgram.input(file) + listOf(
                "-vn", "-sn", "-dn", "-ac", "2", "-ar", "${SoundOutput.RATE}",
                // Silence where the sound starts late or has holes, or it would run ahead of the picture.
                "-af", "aresample=async=1:first_pts=0", "-f", "s16le", "pipe:1",
            ),
        )
    } catch (e: Exception) {
        sound.close()
        throw e
    }

    init {
        thread(isDaemon = true, name = "media-audio") {
            try {
                play(program.output)
            } catch (e: IOException) {
                if (!closed) AppLog.write('W', "Media", "Sound stopped", e)
            } finally {
                ended = true
                synchronized(this) { if (closed) sound.close() }
            }
        }
    }

    private fun open(): SoundOutput = openSound() ?: Silence().also { soundless = true }

    private fun play(input: InputStream) {
        val chunk = ByteArray(SoundOutput.BYTES_PER_SECOND / 50)
        while (!closed) {
            var length = if (ended) 0 else input.readNBytes(chunk, 0, chunk.size) / 4 * 4
            if (length == 0) {
                // Silence from here on: DirectSound repeats what is in its buffer when nothing new comes.
                ended = true
                length = chunk.size
                chunk.fill(0)
            }
            turnDown(chunk, length)
            last = -1
            while (!closed && !offer(chunk, length)) Thread.sleep(5)
        }
    }

    private var last = -1L
    private var moved = 0L

    @Synchronized
    private fun offer(chunk: ByteArray, length: Int): Boolean {
        if (sound.room >= length) {
            sound.write(chunk, length)
            given += length
            if (!ended) written = given.toDouble() / SoundOutput.BYTES_PER_SECOND
            return true
        }
        val now = sound.heard
        if (now != last || !running) moved = System.nanoTime()
        last = now
        if (System.nanoTime() - moved > STUCK_NANOS) replaceSound()
        return false
    }

    /** The headphones were pulled out: go on with what is the sound device now. */
    private fun replaceSound() {
        AppLog.write('W', "Media", "The sound device stopped")
        heardBefore = given
        runCatching { sound.close() }
        sound = if (restarts++ < 3) open() else Silence().also { soundless = true }
        sound.run(running)
    }

    private fun turnDown(sound: ByteArray, length: Int) {
        // Squared, because ears hear half the power as nearly as loud.
        val factor = volume * volume
        if (factor == 1f) return
        for (i in 0 until length step 2) {
            val sample = ((sound[i].toInt() and 0xff) or (sound[i + 1].toInt() shl 8)) * factor
            sound[i] = sample.toInt().toByte()
            sound[i + 1] = (sample.toInt() shr 8).toByte()
        }
    }

    @Synchronized
    fun run(on: Boolean) {
        if (closed) return
        running = on
        sound.run(on)
    }

    override fun close() {
        closed = true
        program.close()
        synchronized(this) { runCatching { sound.close() } }
    }

    private companion object { const val STUCK_NANOS = 1_500_000_000L }
}

/** The time in the film. It runs by itself and is led by what the speakers have played. */
internal class PlayClock(from: Double) {
    private var base = from
    private var since = System.nanoTime()
    private var running = false

    val seconds: Double @Synchronized get() = at(System.nanoTime())

    private fun at(nanos: Long) = if (running) base + (nanos - since) / 1e9 else base

    @Synchronized
    fun run(on: Boolean) {
        base = seconds
        since = System.nanoTime()
        running = on
    }

    @Synchronized
    fun follow(heard: Double, nanos: Long) {
        val off = heard - at(nanos)
        // The sound card counts in steps of some milliseconds, which must not make the picture stutter.
        base += if (abs(off) > 0.15) off else off * 0.05
    }
}
