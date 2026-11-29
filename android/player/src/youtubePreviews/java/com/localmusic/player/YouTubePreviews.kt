package com.localmusic.player

import com.localmusic.core.PreviewCandidate
import com.localmusic.core.PreviewRules
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Personal build only (see build.gradle.kts): NewPipeExtractor finds one audio-only stream of about 128 kbps for a YouTube video.
 * Its requests go only to PreviewRules.lookupAllowed hosts, without following redirects, like the app's other network clients.
 */
object YouTubePreviews {
    const val AVAILABLE = true
    private val VIDEO = Regex("[A-Za-z0-9_-]{11}")
    private const val LIMIT = 8 * 1024 * 1024

    private object Network : Downloader() {
        override fun execute(request: Request): Response {
            if (!PreviewRules.lookupAllowed(request.url())) throw IOException("YouTube asked for an unsupported address.")
            val connection = URL(request.url()).openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false; connection.connectTimeout = 8000; connection.readTimeout = 10000
                connection.requestMethod = request.httpMethod()
                request.headers().forEach { (name, values) -> values.forEach { connection.addRequestProperty(name, it) } }
                request.dataToSend()?.let { body -> connection.doOutput = true; connection.outputStream.use { it.write(body) } }
                val code = connection.responseCode
                val body = ByteArrayOutputStream()
                (if (code >= 400) connection.errorStream else connection.inputStream)?.use { input ->
                    val buffer = ByteArray(16384)
                    while (true) { val n = input.read(buffer); if (n < 0) break; if (body.size() + n > LIMIT) throw IOException("Response is too large."); body.write(buffer, 0, n) }
                }
                return Response(code, connection.responseMessage, connection.headerFields.filterKeys { it != null }, body.toString(Charsets.UTF_8.name()), request.url())
            } finally { connection.disconnect() }
        }
    }

    @Synchronized fun stream(videoId: String, title: String, artist: String): PreviewStream {
        require(VIDEO.matches(videoId)) { "That isn't a YouTube video." }
        val locale = Locale.getDefault()
        NewPipe.init(Network, Localization.fromLocale(locale), locale.country.takeIf { it.matches(Regex("[A-Z]{2}")) }?.let(::ContentCountry) ?: ContentCountry.DEFAULT)
        val streams = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId").audioStreams
        val chosen = streams[PreviewRules.choose(streams.map {
            PreviewCandidate(it.codec.orEmpty(), it.averageBitrate, it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP,
                it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL)
        }) ?: throw IOException("No plain audio stream.")]
        val url = chosen.content
        if (!PreviewRules.streamAllowed(url)) throw IOException("The stream is not on YouTube's servers.")
        // As in the NewPipe app: visionOS stream addresses are fetched with the visionOS client's user agent.
        val agent = if (YoutubeParsingHelper.isVisionOsStreamingUrl(url)) YoutubeParsingHelper.getVisionOsUserAgent(null) else null
        return PreviewStream(videoId, title, artist, url, agent, PreviewRules.label(chosen.codec.orEmpty(), chosen.averageBitrate))
    }
}
