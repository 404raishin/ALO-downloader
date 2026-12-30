package com.alo.downloader.host.media

import com.alo.downloader.host.python.PythonTools
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

data class PixelSize(val width: Int, val height: Int) {
    /** Never larger than this; even numbers, which every ffmpeg filter takes. */
    fun within(box: PixelSize): PixelSize {
        val scale = min(1.0, min(box.width.toDouble() / width, box.height.toDouble() / height))
        fun even(length: Int) = ((length * scale / 2).roundToInt() * 2).coerceAtLeast(2)
        return PixelSize(even(width), even(height))
    }
}

/** What ffprobe says about a file. */
class MediaFacts(
    /** As shown: turned and with square pixels. Null without a moving picture. */
    val size: PixelSize?,
    /** Frames per second as ffmpeg writes it, like 30000/1001. */
    val frameRate: String,
    val hasAudio: Boolean,
    val hasCover: Boolean,
    val seconds: Double?,
    /** How a film for brighter screens stores its light; shown unconverted it looks grey. Null for normal ones. */
    val hdr: String?,
) {
    val framesPerSecond: Double get() = rate(frameRate)

    companion object {
        internal fun parse(json: String): MediaFacts? {
            val root = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
            val streams = root["streams"]?.jsonArray?.map { it.jsonObject }.orEmpty()
            val pictures = streams.filter { it.text("codec_type") == "video" }
            val video = pictures.firstOrNull { !it.isCover }
            val hasAudio = streams.any { it.text("codec_type") == "audio" }
            if (video == null && !hasAudio) return null
            val rates = listOf("avg_frame_rate", "r_frame_rate").mapNotNull { video?.text(it) }.filter { rate(it) > 0 }
            return MediaFacts(
                size = video?.shownSize(),
                frameRate = rates.firstOrNull()?.takeIf { rate(it) in 1.0..MAX_RATE } ?: if (rates.any { rate(it) > MAX_RATE }) "60" else "25",
                hasAudio = hasAudio,
                hasCover = pictures.any { it.isCover },
                seconds = (root["format"]?.jsonObject?.text("duration") ?: video?.text("duration"))?.toDoubleOrNull()?.takeIf { it > 0 },
                hdr = video?.text("color_transfer")?.takeIf { it == "smpte2084" || it == "arib-std-b67" },
            )
        }

        private const val MAX_RATE = 60.5

        private fun rate(text: String): Double {
            val (top, bottom) = text.split('/').map { it.toDoubleOrNull() ?: 0.0 } + 1.0
            return if (bottom == 0.0) 0.0 else top / bottom
        }

        private fun JsonObject.text(name: String) = get(name)?.jsonPrimitive?.contentOrNull

        private val JsonObject.isCover get() = get("disposition")?.jsonObject?.text("attached_pic") == "1"

        private fun JsonObject.shownSize(): PixelSize? {
            val width = text("width")?.toIntOrNull()?.takeIf { it > 0 } ?: return null
            val height = text("height")?.toIntOrNull()?.takeIf { it > 0 } ?: return null
            val pixel = rate(text("sample_aspect_ratio").orEmpty().replace(':', '/')).takeIf { it > 0 } ?: 1.0
            val wide = (width * pixel).roundToInt().coerceAtLeast(1)
            val turn = get("side_data_list")?.jsonArray?.firstNotNullOfOrNull { it.jsonObject.text("rotation")?.toDoubleOrNull() } ?: 0.0
            return if (abs(turn).roundToInt() % 180 == 90) PixelSize(height, wide) else PixelSize(wide, height)
        }
    }
}

/** ALO's own ffmpeg, for looking at what was downloaded. */
class MediaTools(internal val ffmpeg: File, private val ffprobe: File) {
    /** Null when [file] is no video and no sound, or too damaged to say. */
    fun probe(file: File): MediaFacts? {
        val command = listOf(ffprobe.path, "-v", "error", "-show_streams", "-show_format", "-of", "json")
        return MediaFacts.parse(MediaProgram.read(command + MediaProgram.input(file), LIMIT_SECONDS).decodeToString())
    }

    /** A JPEG of a frame a little way into a video, or of the cover in a song; null when there is none. */
    fun thumbnail(file: File, box: PixelSize): ByteArray? {
        val facts = probe(file) ?: return null
        val size = facts.size ?: return if (facts.hasCover) picture(file) else null
        val filter = listOf("-map", "0:V:0", "-vf", videoFilter(facts, size.within(box)) + ",format=yuvj420p")
        // The same place as on the phone. A file that ends too early still has a first frame.
        val early = facts.seconds?.let { listOf("-ss", "%.3f".format(Locale.ROOT, it / 10)) }
        return early?.let { jpeg(file, it, filter) } ?: jpeg(file, emptyList(), filter)
    }

    /** A JPEG of a picture in a format only ffmpeg reads. */
    fun picture(file: File): ByteArray? = jpeg(file, emptyList(), listOf("-vf", "format=yuvj420p"))

    private fun jpeg(file: File, start: List<String>, filter: List<String>): ByteArray? {
        val command = listOf(ffmpeg.path, "-nostdin", "-v", "error") + start + MediaProgram.input(file) + filter +
            listOf("-an", "-sn", "-dn", "-frames:v", "1", "-q:v", "3", "-c:v", "mjpeg", "-f", "image2pipe", "pipe:1")
        return MediaProgram.read(command, LIMIT_SECONDS).takeIf { it.isNotEmpty() }
    }

    companion object {
        private const val LIMIT_SECONDS = 20L

        fun find(): MediaTools? {
            val ffmpeg = PythonTools.find()?.ffmpeg ?: return null
            val ffprobe = File(ffmpeg.parentFile, ffmpeg.name.replace("ffmpeg", "ffprobe")).takeIf { it.isFile } ?: return null
            return MediaTools(ffmpeg, ffprobe)
        }

        internal fun videoFilter(facts: MediaFacts, size: PixelSize): String {
            val scale = "scale=${size.width}:${size.height}:flags=bilinear,setsar=1"
            if (facts.hdr == null) return scale
            // Made smaller first, because the rest is slow. The colours are named, because files often leave some out.
            return "$scale,zscale=tin=${facts.hdr}:pin=2020:min=2020_ncl:rin=limited:t=linear:npl=203,format=gbrpf32le,zscale=p=709," +
                "tonemap=mobius:desat=0,zscale=t=709:m=709:r=limited,format=yuv420p"
        }
    }
}
