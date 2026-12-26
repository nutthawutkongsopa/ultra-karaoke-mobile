package io.github.nutthawutkongsopa.ultrakaraoke.player

import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.HttpURLConnection
import java.net.URL

/** Does for the player what yt-dlp does on a computer, and answers with the same JSON fields. */
object YouTube {
    private val yt get() = ServiceList.YouTube

    init {
        NewPipe.init(Http, Localization("th", "TH"), ContentCountry("TH"))
    }

    fun search(query: String): JSONObject {
        val ex = yt.getSearchExtractor(query, listOf("videos"), "")
        ex.fetchPage()
        val items = ex.initialPage.items.filterIsInstance<StreamInfoItem>()
        return JSONObject().put("entries", JSONArray(items.map {
            JSONObject().put("id", id(it.url)).put("title", it.name).put("duration", it.duration)
                .put("channel", it.uploaderName).put("channel_id", channelId(it.uploaderUrl)).put("channel_is_verified", it.isUploaderVerified)
        }))
    }

    /** What a link to a video or a channel leads to. */
    fun link(url: String): JSONObject {
        if (yt.streamLHFactory.acceptUrl(url)) {
            val v = StreamInfo.getInfo(yt, url)
            return JSONObject().put("id", v.id).put("title", v.name).put("channel", v.uploaderName).put("channel_id", channelId(v.uploaderUrl))
        }
        val c = ChannelInfo.getInfo(yt, url)
        return JSONObject().put("channel", c.name).put("channel_id", c.id.removePrefix("channel/"))
    }

    /** Where to stream a video from; "audio" is missing when the picture has the sound with it. */
    fun stream(url: String): JSONObject {
        val v = StreamInfo.getInfo(yt, url)
        // HLS first, as on the desktop: YouTube cuts the plain files off after about a minute (HTTP 403)
        v.hlsUrl?.takeIf { it.isNotEmpty() }?.let { url -> pick(NewPipe.getDownloader().get(url).responseBody())?.let { return it } }
        // H.264 up to 1080p: what the video chip of every TV decodes
        val video = v.videoOnlyStreams.filter { it.isUrl && it.format == MediaFormat.MPEG_4 && it.codec.orEmpty().startsWith("avc1") && it.height in 1..1080 }.maxByOrNull { it.height * 1000 + it.fps.coerceAtMost(30) }
        val audio = v.audioStreams.filter { it.isUrl && it.format == MediaFormat.M4A }.maxByOrNull { it.averageBitrate }
        if (video != null && audio != null) return JSONObject().put("video", video.content).put("audio", audio.content)
        return JSONObject().put("video", v.videoStreams.filter { it.isUrl }.maxBy { it.height }.content)
    }

    /** One picture and its sound out of an HLS master playlist; mpv would open every quality first. */
    internal fun pick(master: String): JSONObject? {
        val lines = master.lines()
        fun String.field(name: String) = Regex("[:,]$name=(?:\"([^\"]*)\"|([^,]*))").find(this)?.let { it.groupValues[1] + it.groupValues[2] }
        // H.264 up to 1080p: what the video chip of every TV decodes
        val (info, video) = lines.zipWithNext().filter { (l, _) ->
            l.startsWith("#EXT-X-STREAM-INF") && l.field("CODECS").orEmpty().contains("avc1") && (l.field("RESOLUTION")?.substringAfter("x")?.toIntOrNull() ?: 0) in 1..1080
        }.maxByOrNull { (l, _) -> l.field("BANDWIDTH")?.toLongOrNull() ?: 0 } ?: return null
        val sound = lines.filter { it.startsWith("#EXT-X-MEDIA") && it.field("TYPE") == "AUDIO" && it.field("GROUP-ID") == info.field("AUDIO") }
        val audio = (sound.find { it.field("DEFAULT") == "YES" } ?: sound.firstOrNull())?.field("URI")
        return JSONObject().put("video", video).putOpt("audio", audio)
    }

    private fun id(url: String) = yt.streamLHFactory.fromUrl(url).id

    private fun channelId(url: String?) = url.orEmpty().substringAfter("/channel/", "")

    private object Http : Downloader() {
        override fun execute(request: Request): Response {
            val c = URL(request.url()).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10_000
                c.readTimeout = 15_000
                c.requestMethod = request.httpMethod()
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0")
                request.headers().forEach { (k, values) -> c.setRequestProperty(k, values.joinToString(", ")) }
                request.dataToSend()?.let { c.doOutput = true; c.outputStream.use { out -> out.write(it) } }
                val code = c.responseCode
                if (code == 429) throw ReCaptchaException("YouTube asks to wait (429)", request.url())
                val body = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }
                return Response(code, c.responseMessage, c.headerFields.filterKeys { it != null }, body, c.url.toString())
            } finally {
                c.disconnect()
            }
        }
    }
}
