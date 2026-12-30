package com.alo.downloader.host.media

import com.alo.downloader.host.AppLog
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/** Where the sound goes, as 16-bit stereo. All numbers are bytes. */
interface SoundOutput : AutoCloseable {
    /** How much [write] takes without waiting. */
    val room: Int
    /** How much was heard so far. */
    val heard: Long
    fun write(sound: ByteArray, length: Int)
    fun run(on: Boolean)

    companion object {
        const val RATE = 48_000
        const val BYTES_PER_SECOND = RATE * 4

        /** Short, so that a new volume is heard at once. */
        const val BUFFER = BYTES_PER_SECOND / 5

        /** Windows' sound device; null when the computer has none that works. */
        fun system(): SoundOutput? = runCatching {
            val format = AudioFormat(RATE.toFloat(), 16, 2, true, false)
            Speakers(AudioSystem.getSourceDataLine(format).apply { open(format, BUFFER) })
        }.onFailure { AppLog.write('W', "Media", "No sound device: $it") }.getOrNull()
    }
}

private class Speakers(private val line: SourceDataLine) : SoundOutput {
    override val room get() = line.available()
    override val heard get() = line.longFramePosition * 4

    override fun write(sound: ByteArray, length: Int) {
        line.write(sound, 0, length)
    }

    override fun run(on: Boolean) = if (on) line.start() else line.stop()
    override fun close() = line.close()
}

/** Takes the sound at the speed of real speakers, for a computer without any. */
class Silence : SoundOutput {
    private var written = 0L
    private var before = 0L
    private var since: Long? = null

    override val room @Synchronized get() = (SoundOutput.BUFFER - (written - heard)).toInt()
    override val heard: Long
        @Synchronized get() {
            val now = since?.let { (System.nanoTime() - it) * SoundOutput.BYTES_PER_SECOND / 1_000_000_000 } ?: 0
            return minOf(before + now, written) / 4 * 4
        }

    @Synchronized
    override fun write(sound: ByteArray, length: Int) {
        // Nothing was heard while the buffer was empty.
        before = heard
        if (since != null) since = System.nanoTime()
        written += length
    }

    @Synchronized
    override fun run(on: Boolean) {
        before = heard
        since = if (on) System.nanoTime() else null
    }

    override fun close() = Unit
}
