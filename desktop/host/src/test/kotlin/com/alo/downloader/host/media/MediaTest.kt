package com.alo.downloader.host.media

import com.sun.management.OperatingSystemMXBean
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.ClassRule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.File
import java.lang.management.ManagementFactory
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** ALO's ffmpeg with every format a site gives, in a folder with a Chinese name. */
class MediaTest {
    private val open = mutableListOf<Playback>()

    @After
    fun close() = open.forEach { it.close() }

    private fun player(file: File, view: PixelSize = PixelSize(1280, 720), sound: () -> SoundOutput? = SoundOutput::system) =
        Playback(tools, file, tools.probe(file)!!, view, sound).also { open += it }

    /** What the window does; gives the frames shown and how late the worst one was. */
    private fun watch(player: Playback, seconds: Double, onFrame: (Frame) -> Unit = {}): Pair<Int, Double> {
        val end = System.nanoTime() + (seconds * 1e9).toLong()
        var shown = 0
        var late = 0.0
        while (System.nanoTime() < end && !player.ended && !player.failed) {
            player.frame()?.let {
                if (shown++ > 0) late = maxOf(late, player.position - it.seconds)
                onFrame(it)
                it.recycle()
            }
            Thread.sleep(4)
        }
        return shown to late
    }

    private fun until(what: String, seconds: Int = 15, done: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (!done()) {
            if (System.nanoTime() > end) fail("Not within $seconds s: $what")
            Thread.sleep(5)
        }
    }

    @Test
    fun everyFormatHasAThumbnailAndPlays() {
        for (file in videos) {
            val facts = assertNotNull(tools.probe(file), file.name)
            assertEquals(PixelSize(640, 360), facts.size, file.name)
            assertEquals(4.0, facts.seconds!!, 0.2, file.name)
            val picture = ImageIO.read(assertNotNull(tools.thumbnail(file, PixelSize(320, 320)), file.name).inputStream())
            assertEquals(320 to 180, picture.width to picture.height, file.name)

            val player = player(file)
            until("${file.name} loads") { player.frame()?.recycle() != null }
            player.play()
            val pictures = mutableSetOf<Int>()
            val (shown, late) = watch(player, 1.5) { pictures += it.pixels.contentHashCode() }
            println("PLAY ${file.name}: at ${"%.2f".format(player.position)} s, $shown frames, ${pictures.size} different, latest ${(late * 1000).toInt()} ms")
            assertTrue(player.position in 1.0..2.0, "${file.name} is at ${player.position}")
            assertTrue(pictures.size > 25, "${file.name}: ${pictures.size} frames")
            player.close()
        }
    }

    @Test
    fun songsPlayAndShowTheirCover() {
        for (file in songs) {
            val facts = assertNotNull(tools.probe(file), file.name)
            assertNull(facts.size, file.name)
            val player = player(file)
            player.play()
            until("${file.name} plays") { player.position > 0.5 }
            player.close()
            assertEquals(facts.hasCover, tools.thumbnail(file, PixelSize(320, 320)) != null, file.name)
        }
        assertTrue(tools.probe(songs.first())!!.hasCover)
    }

    @Test
    fun aVideoGoesOnAfterItsSound() {
        val file = make("short sound.mkv", source(3) + listOf("-f", "lavfi", "-i", "sine=d=1"), "-c:v", "libx264", "-preset", "ultrafast", "-c:a", "aac")
        val player = player(file)
        player.play()
        val (shown, late) = watch(player, 5.0)
        assertTrue(player.ended && player.position in 2.8..3.2, "ended at ${player.position}")
        assertTrue(shown > 80 && late < 0.2, "$shown frames, $late s late")
    }

    @Test
    fun pausesSeeksAndEnds() {
        val player = player(videos.first())
        player.play()
        watch(player, 0.5)
        player.pause()
        Thread.sleep(50)
        val held = player.position
        Thread.sleep(300)
        assertEquals(held, player.position)

        repeat(12) { player.seek(it * 0.1) }
        player.seek(3.0)
        assertEquals(3.0, player.position)
        var frame: Frame? = null
        until("the picture there") { player.frame()?.also { frame = it } != null }
        assertEquals(3.0, frame!!.seconds, 0.05)
        assertEquals(3.0, player.position, 0.05)

        player.play()
        watch(player, 5.0)
        assertTrue(player.ended && !player.playing && !player.failed)
        assertEquals(4.0, player.position, 0.2)
        player.play()
        until("starts again") { watch(player, 0.1); player.position in 0.2..1.0 }
    }

    /** The clip beeps when its picture turns white, once a second. */
    @Test
    fun pictureAndSoundStayTogether() {
        val heard = mutableListOf<Double>()
        val speakers = object : SoundOutput {
            val real = Silence()
            var written = 0L
            override val room get() = real.room
            override val heard get() = real.heard
            override fun run(on: Boolean) = real.run(on)
            override fun close() = Unit
            override fun write(sound: ByteArray, length: Int) {
                val loud = (0 until length step 4).firstOrNull { abs(sound[it + 1].toInt()) > 20 }
                if (loud != null) heard += (written + loud).toDouble() / SoundOutput.BYTES_PER_SECOND
                written += length
                real.write(sound, length)
            }
        }
        val player = player(flashes) { speakers }
        player.play()
        val seen = mutableListOf<Double>()
        watch(player, 4.0) { if (it.pixels[it.pixels.size / 2].toInt() and 0xff > 200) seen += player.position }
        for (second in 1..3) {
            val light = seen.first { it > second - 0.2 }
            val beep = heard.first { it > second - 0.2 }
            println("SYNC $second: light ${"%.3f".format(light)}, beep ${"%.3f".format(beep)}")
            assertEquals(beep, light, 0.07)
        }
    }

    @Test
    fun goesOnWhenTheSoundDeviceIsMissingOrGoesAway() {
        val without = player(videos.first()) { null }
        without.play()
        until("plays without") { watch(without, 0.05); without.position > 0.5 }
        assertTrue(without.soundless)
        without.close()

        var devices = 0
        val pulled = player(videos.first(), sound = { if (devices++ == 0) Stops() else Silence() })
        pulled.play()
        until("plays on") { watch(pulled, 0.05); pulled.position > 3.0 }
        assertEquals(2, devices)
    }

    /** Works for half a second. */
    private class Stops(private val real: Silence = Silence()) : SoundOutput by real {
        override val heard get() = minOf(real.heard, SoundOutput.BYTES_PER_SECOND / 2L)
        override val room get() = if (real.heard > heard) 0 else real.room
    }

    @Test
    fun brokenFilesOnlyFail() {
        val folder = temp.newFolder()
        val noise = File(folder, "噪音.mp4").apply { writeBytes(ByteArray(300_000) { (it * 31 % 251).toByte() }) }
        assertNull(tools.probe(noise))
        assertNull(tools.thumbnail(noise, PixelSize(320, 320)))
        assertNull(tools.probe(File(folder, "empty.mp4").apply { createNewFile() }))
        assertNull(tools.probe(File(folder, "gone.mp4")))

        // The head is right, the pictures are not.
        val scrambled = File(folder, "scrambled.mkv")
        val bytes = videos.first { it.extension == "mkv" }.readBytes()
        for (i in 6_000 until bytes.size) bytes[i] = (i * 31 % 251).toByte()
        scrambled.writeBytes(bytes)
        val player = player(scrambled)
        player.play()
        until("gives up or ends") { watch(player, 0.05); player.failed || player.ended }

        val cut = File(folder, "cut.mkv").apply { writeBytes(videos.first { it.extension == "mkv" }.readBytes().let { it.copyOf(it.size / 2) }) }
        val half = player(cut)
        half.play()
        until("plays what is there") { watch(half, 0.05); half.ended }
        assertTrue(!half.failed)
    }

    @Test
    fun aClosedFileCanBeDeleted() {
        val copy = videos.first().copyTo(File(temp.newFolder(), "删除 %1 #.mp4"))
        val player = player(copy)
        player.play()
        watch(player, 0.7)
        val start = System.nanoTime()
        player.close()
        until("deleted", 5) { copy.delete() }
        println("DELETED after ${(System.nanoTime() - start) / 1_000_000} ms")
        until("no ffmpeg left", 5) { ProcessHandle.current().children().noneMatch { it.info().command().orElse("").contains("ffmpeg") } }
    }

    @Test
    fun turnedAndHdrVideosLookRight() {
        val turned = make("turned.mp4", listOf("-display_rotation", "90", "-i", videos.first().path), "-c", "copy")
        assertEquals(PixelSize(360, 640), tools.probe(turned)!!.size)
        val player = player(turned)
        var frame: Frame? = null
        until("turned frame") { player.frame()?.also { frame = it } != null }
        assertEquals(PixelSize(360, 640), frame!!.size)
        shot("turned", frame)

        val hdr = make(
            "hdr.mkv", source(1), "-vf", "format=yuv420p,zscale=tin=709:pin=709:min=709:t=smpte2084:m=2020_ncl:p=2020:npl=203,format=yuv420p10le", "-c:v", "libx265", "-preset", "ultrafast",
            "-x265-params", "log-level=none:colorprim=bt2020:transfer=smpte2084:colormatrix=bt2020nc", "-color_primaries", "bt2020", "-color_trc", "smpte2084", "-colorspace", "bt2020nc",
        )
        assertEquals("smpte2084", tools.probe(hdr)!!.hdr)
        println("SHOT hdr " + Base64.getEncoder().encodeToString(assertNotNull(tools.thumbnail(hdr, PixelSize(320, 320)))))
    }

    @Test
    fun aPictureOnlyFfmpegReads() {
        val avif = make("照片.avif", source(1), "-frames:v", "1", "-c:v", "libsvtav1")
        val picture = ImageIO.read(assertNotNull(tools.picture(avif)).inputStream())
        assertEquals(640 to 360, picture.width to picture.height)
    }

    /** 1080p with 30 and 60 frames a second and 4K, as fast as the window would ask. */
    @Test
    fun speed() {
        val system = ManagementFactory.getOperatingSystemMXBean() as OperatingSystemMXBean
        for ((name, size, rate) in listOf(Triple("1080p30", "1920x1080", 30), Triple("1080p60", "1920x1080", 60), Triple("2160p30", "3840x2160", 30))) {
            val file = make(
                "$name.mp4", listOf("-f", "lavfi", "-i", "testsrc2=s=$size:r=$rate:d=6", "-f", "lavfi", "-i", "sine=d=6"),
                "-c:v", "libx264", "-preset", "ultrafast", "-crf", "20", "-pix_fmt", "yuv420p", "-c:a", "aac",
            )
            val player = player(file, PixelSize(3840, 2160))
            val asked = System.nanoTime()
            until("$name loads") { player.frame()?.recycle() != null }
            val loaded = (System.nanoTime() - asked) / 1_000_000
            system.cpuLoad
            player.play()
            var total = 0.0
            var samples = 0
            val meter = thread {
                runCatching {
                    while (true) {
                        Thread.sleep(500)
                        total += system.cpuLoad
                        samples++
                    }
                }
            }
            val from = player.position
            val began = System.nanoTime()
            val (shown, late) = watch(player, 5.0)
            val lasted = (System.nanoTime() - began) / 1e9
            meter.interrupt()
            meter.join()
            println(
                "SPEED $name: first frame after $loaded ms; $shown of ${(lasted * rate).toInt()} frames in ${"%.1f".format(lasted)} s, film moved ${"%.1f".format(player.position - from)} s, " +
                    "latest frame ${(late * 1000).toInt()} ms late, CPU ${(100 * total / samples).toInt()} % of ${system.availableProcessors} cores",
            )
            if (name == "1080p30") assertTrue(shown > lasted * rate * 0.9, "only $shown frames")
            player.close()
        }
    }

    companion object {
        @ClassRule @JvmField val temp = TemporaryFolder()
        private lateinit var tools: MediaTools
        private lateinit var folder: File
        private lateinit var videos: List<File>
        private lateinit var songs: List<File>
        private lateinit var flashes: File

        private fun source(seconds: Int) = listOf("-f", "lavfi", "-i", "testsrc2=s=640x360:r=30:d=$seconds")

        private fun make(name: String, input: List<String>, vararg output: String): File {
            val file = File(folder, name)
            val process = ProcessBuilder(listOf(tools.ffmpeg.path, "-y", "-v", "error") + input + output + file.path).redirectErrorStream(true).start()
            val said = process.inputStream.bufferedReader().readText()
            check(process.waitFor(120, TimeUnit.SECONDS) && process.exitValue() == 0) { "$name: $said" }
            return file
        }

        private fun shot(name: String, frame: Frame) {
            val image = BufferedImage(frame.size.width, frame.size.height, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until image.height) for (x in 0 until image.width) {
                val i = (y * image.width + x) * 4
                image.setRGB(x, y, (frame.pixels[i + 2].toInt() and 255 shl 16) or (frame.pixels[i + 1].toInt() and 255 shl 8) or (frame.pixels[i].toInt() and 255))
            }
            val bytes = java.io.ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
            println("SHOT $name " + Base64.getEncoder().encodeToString(bytes))
        }

        @BeforeClass @JvmStatic
        fun makeFiles() {
            val found = MediaTools.find()
            if (System.getenv("ALO_MEDIA_REQUIRED") != null) checkNotNull(found) { "No ffmpeg" }
            assumeTrue("ffmpeg is here", found != null)
            tools = found!!
            folder = temp.newFolder("下载 😀")
            val both = source(4) + listOf("-f", "lavfi", "-i", "sine=d=4")
            videos = listOf(
                make("视频 h264.mp4", both, "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac"),
                make("hevc.mp4", both, "-c:v", "libx265", "-preset", "ultrafast", "-x265-params", "log-level=none", "-tag:v", "hvc1", "-c:a", "aac"),
                make("av1.mp4", both, "-c:v", "libsvtav1", "-preset", "12", "-c:a", "aac"),
                make("vp9.webm", both, "-c:v", "libvpx-vp9", "-deadline", "realtime", "-cpu-used", "8", "-c:a", "libopus"),
                make("av1.mkv", both, "-c:v", "libsvtav1", "-preset", "12", "-c:a", "libopus"),
                make("silent.webm", source(4), "-c:v", "libvpx-vp9", "-deadline", "realtime", "-cpu-used", "8"),
            )
            val tone = listOf("-f", "lavfi", "-i", "sine=d=3")
            val cover = make("cover.jpg", source(1), "-frames:v", "1")
            songs = listOf(
                make("歌.mp3", tone + listOf("-i", cover.path), "-map", "0:a", "-map", "1:v", "-c:v", "copy", "-disposition:v", "attached_pic"),
                make("song.m4a", tone + listOf("-i", cover.path), "-map", "0:a", "-map", "1:v", "-c:a", "aac", "-c:v", "copy", "-disposition:v", "attached_pic"),
                make("song.opus", tone, "-c:a", "libopus"),
                make("song.flac", tone),
                make("song.ogg", tone, "-c:a", "libvorbis"),
            )
            flashes = make(
                "flashes.mp4",
                listOf(
                    "-f", "lavfi", "-i", "color=black:s=320x180:r=30:d=4,drawbox=c=white:t=fill:enable='gte(t,1)*lt(mod(t,1),0.1)'",
                    "-f", "lavfi", "-i", "aevalsrc='gte(t,1)*lt(mod(t,1),0.1)*0.8*sin(2*PI*1000*t)':d=4:s=48000",
                ),
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac",
            )
        }
    }
}
