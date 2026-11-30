package com.localmusic.data

import com.localmusic.core.DiscoveryPage
import com.localmusic.core.OnlineArtist
import com.localmusic.core.OnlineRelease
import com.localmusic.core.OnlineSong
import com.localmusic.core.ReleaseKind
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Every failure the artist page shows: the message is meant for the user. */
class YouTubeLookupException(message: String, cause: Throwable? = null) : Exception(message, cause)
/** [body] is null for a plain download (photos) and JSON for a YouTube Music API call. */
fun interface YouTubeTransport { fun send(url: String, headers: Map<String, String>, body: String?, limit: Int): EnrichmentResponse }
/** A shelf's "More" link: the artist's full album list, or full single/EP list. */
data class ReleaseList(val browseId: String, val params: String, val singles: Boolean)
data class ArtistPageResult(val page: DiscoveryPage, val more: List<ReleaseList>)

/**
 * YouTube Music's internal web API (the approach AsterTune 1.0.8's innertube module uses). Unofficial: any response that no longer
 * has the expected shape becomes [UNAVAILABLE]. Shelves are told apart by their shape, because their titles follow the phone's language.
 */
class YouTubeMusicClient(private val cooldown: LyricsCooldown, private val transport: YouTubeTransport = NetworkYouTubeTransport(),
    private val now: () -> Long = System::currentTimeMillis, private val locale: () -> Locale = Locale::getDefault) {
    companion object {
        const val UNAVAILABLE = "YouTube lookups aren't working right now. Saved results are still shown."
        private const val API = "https://music.youtube.com/youtubei/v1/"
        private const val CLIENT_VERSION = "1.20260114.03.00"
        private const val BROWSER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
        private const val ARTISTS_ONLY = "EgWKAQIgAWoKEAkQChAFEAMQBA%3D%3D"
        private val IMAGE_HOSTS = setOf("lh3.googleusercontent.com", "yt3.googleusercontent.com", "yt3.ggpht.com")
        private val CHANNEL = Regex("UC[A-Za-z0-9_-]{22}")
        private val ALBUM = Regex("MPREb_[A-Za-z0-9_-]{1,40}")
        private val VIDEO = Regex("[A-Za-z0-9_-]{11}")
        private val PARAMS = Regex("[A-Za-z0-9%_=-]{1,600}")
        private val SIZE = Regex("=w\\d+-h\\d+[A-Za-z0-9-]*$")
    }

    private fun safe(url: String, image: Boolean): String {
        val parsed = runCatching { url.toHttpUrl() }.getOrNull()
        val host = parsed?.host
        val allowed = if (image) host in IMAGE_HOSTS else host == "music.youtube.com"
        if (parsed == null || parsed.scheme != "https" || parsed.port != 443 || parsed.username.isNotEmpty() || parsed.password.isNotEmpty() || !allowed)
            throw YouTubeLookupException("YouTube returned an unsupported address.")
        return parsed.toString()
    }
    private fun fetch(url: String, body: String?, image: Boolean): EnrichmentResponse {
        val target = safe(url, image)
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Lookup cancelled.")
        if (cooldown.read() > now()) throw YouTubeLookupException("YouTube Music asked to wait. Try again later; saved results are still shown.")
        val limit = if (image) 2 * 1024 * 1024 else 4 * 1024 * 1024
        val headers = mutableMapOf("User-Agent" to BROWSER, "Accept" to if (image) "image/jpeg,image/png,image/webp" else "application/json")
        if (body != null) headers += mapOf("Content-Type" to "application/json", "X-Origin" to "https://music.youtube.com",
            "Referer" to "https://music.youtube.com/", "X-YouTube-Client-Name" to "67", "X-YouTube-Client-Version" to CLIENT_VERSION)
        val response = try { transport.send(target, headers, body, limit) }
            catch (e: InterruptedException) { throw e }
            catch (e: Exception) { throw YouTubeLookupException(UNAVAILABLE, e) }
        if (response.bytes.size > limit) throw YouTubeLookupException(UNAVAILABLE)
        if (response.status == 429 || response.status == 503) {
            val seconds = response.retryAfter?.toLongOrNull()?.coerceIn(1, 86400) ?: 60
            cooldown.write(now() + seconds * 1000)
            throw YouTubeLookupException("YouTube Music is busy. Try again in $seconds seconds; saved results are still shown.")
        }
        val type = response.contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        if (response.status != 200 || (image && type !in setOf("image/jpeg", "image/png", "image/webp")) || (!image && type != "application/json"))
            throw YouTubeLookupException(UNAVAILABLE)
        return response
    }
    private fun call(endpoint: String, fields: JsonObjectBuilder.() -> Unit): JsonObject {
        val current = locale()
        val hl = current.language.takeIf { it.matches(Regex("[a-z]{2,3}")) } ?: "en"
        val gl = current.country.takeIf { it.matches(Regex("[A-Z]{2}")) } ?: "US"
        val body = buildJsonObject {
            putJsonObject("context") { putJsonObject("client") {
                put("clientName", "WEB_REMIX"); put("clientVersion", CLIENT_VERSION); put("hl", hl); put("gl", gl)
            } }
            fields()
        }.toString()
        val raw = fetch("$API$endpoint?prettyPrint=false", body, image = false).bytes.toString(Charsets.UTF_8)
        return parsed {
            var depth = 0; var quoted = false; var escaped = false
            raw.forEach { c -> if (quoted) { if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false }
                else when (c) { '"' -> quoted = true; '{', '[' -> { depth++; require(depth <= 64) }; '}', ']' -> depth-- } }
            Json.parseToJsonElement(raw).jsonObject
        }
    }
    /** Any shape problem while reading a response means YouTube changed something. */
    private fun <T> parsed(block: () -> T): T = try { block() } catch (e: YouTubeLookupException) { throw e } catch (e: Exception) { throw YouTubeLookupException(UNAVAILABLE, e) }

    private fun JsonElement?.at(vararg path: Any): JsonElement? {
        var value = this
        for (step in path) value = when (step) {
            is String -> (value as? JsonObject)?.get(step)
            is Int -> (value as? JsonArray)?.getOrNull(step)
            else -> null
        }
        return value
    }
    private fun JsonElement?.list(vararg path: Any): List<JsonElement> = (at(*path) as? JsonArray).orEmpty()
    private fun JsonElement?.text(vararg path: Any): String? = (at(*path) as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun runs(value: JsonElement?) = value.list("runs").mapNotNull { it.text("text") }.filter { it.trim() != "•" && it.isNotBlank() }
    private fun pageType(endpoint: JsonElement?) = endpoint.text("browseEndpoint", "browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig", "pageType")
    private fun photo(thumbnails: JsonElement?): String? {
        val url = thumbnails.list("musicThumbnailRenderer", "thumbnail", "thumbnails").lastOrNull().text("url") ?: return null
        val sized = url.replace(SIZE, "=w240-h240-p-l90-rj")
        return sized.takeIf { runCatching { safe(it, image = true) }.isSuccess && it.length <= 2000 }
    }
    private fun name(value: String?) = value?.trim()?.take(300)?.takeIf { it.isNotEmpty() }
    private fun channel(id: String) = id.also { if (!CHANNEL.matches(it)) throw YouTubeLookupException("That isn't a YouTube Music artist.") }
    private fun sections(root: JsonObject) = (root.at("contents", "singleColumnBrowseResultsRenderer", "tabs", 0, "tabRenderer", "content",
        "sectionListRenderer", "contents") as? JsonArray) ?: throw YouTubeLookupException(UNAVAILABLE)

    @Synchronized fun searchArtists(name: String): List<OnlineArtist> {
        val query = name.trim()
        if (query.isEmpty() || query.length > 300) throw YouTubeLookupException("Enter an artist name (1–300 characters).")
        val root = call("search") { put("query", query); put("params", ARTISTS_ONLY) }
        return parsed {
            val shelves = (root.at("contents", "tabbedSearchResultsRenderer", "tabs", 0, "tabRenderer", "content", "sectionListRenderer", "contents") as? JsonArray)
                ?: throw YouTubeLookupException(UNAVAILABLE)
            shelves.flatMap { it.list("musicShelfRenderer", "contents") }.mapNotNull { item ->
                val row = item.at("musicResponsiveListItemRenderer")
                val id = row.text("navigationEndpoint", "browseEndpoint", "browseId")
                if (pageType(row.at("navigationEndpoint")) != "MUSIC_PAGE_TYPE_ARTIST" || id == null || !CHANNEL.matches(id)) return@mapNotNull null
                OnlineArtist(id, name(runs(row.at("flexColumns", 0, "musicResponsiveListItemFlexColumnRenderer", "text")).firstOrNull()) ?: return@mapNotNull null,
                    photo(row.at("thumbnail")))
            }.distinctBy { it.id }.take(20)
        }
    }

    @Synchronized fun artistPage(channelId: String): ArtistPageResult {
        val id = channel(channelId)
        val root = call("browse") { put("browseId", id) }
        return parsed {
            val header = root.at("header", "musicImmersiveHeaderRenderer") ?: root.at("header", "musicVisualHeaderRenderer")
            val artist = OnlineArtist(id, name(runs(header.at("title")).firstOrNull()) ?: throw YouTubeLookupException(UNAVAILABLE),
                photo(header.at("thumbnail")) ?: photo(header.at("foregroundThumbnail")))
            val shelves = sections(root)
            val songs = shelves.firstNotNullOfOrNull { it.at("musicShelfRenderer") }.list("contents").mapNotNull { item ->
                val row = item.at("musicResponsiveListItemRenderer")
                val video = row.text("playlistItemData", "videoId")?.takeIf { VIDEO.matches(it) } ?: return@mapNotNull null
                val columns = row.list("flexColumns").map { it.at("musicResponsiveListItemFlexColumnRenderer", "text") }
                val album = columns.flatMap { it.list("runs") }.firstOrNull { pageType(it.at("navigationEndpoint")) == "MUSIC_PAGE_TYPE_ALBUM" }.text("text")
                OnlineSong(video, name(runs(columns.firstOrNull()).firstOrNull()) ?: return@mapNotNull null, name(album))
            }
            val releases = mutableListOf<OnlineRelease>(); val more = mutableListOf<ReleaseList>(); var similar = emptyList<OnlineArtist>()
            var albumsSeen = false; var singlesSeen = false
            for (shelf in shelves.mapNotNull { it.at("musicCarouselShelfRenderer") }) {
                val items = shelf.list("contents").mapNotNull { it.at("musicTwoRowItemRenderer") }
                val types = items.map { pageType(it.at("navigationEndpoint")) }
                if (similar.isEmpty() && types.isNotEmpty() && types.all { it == "MUSIC_PAGE_TYPE_ARTIST" }) {
                    similar = items.mapNotNull { artistItem(it) }.filter { it.id != id }.distinctBy { it.id }
                } else if (types.isNotEmpty() && types.all { it == "MUSIC_PAGE_TYPE_ALBUM" }) {
                    // The album shelf shows only a year under each title; the single/EP shelf adds "Single" or "EP" first.
                    val singles = items.any { runs(it.at("subtitle")).size >= 2 }
                    if ((singles && singlesSeen) || (!singles && albumsSeen)) continue
                    if (singles) singlesSeen = true else albumsSeen = true
                    releases += items.mapNotNull { releaseItem(it, singles) }
                    val link = shelf.at("header", "musicCarouselShelfBasicHeaderRenderer", "moreContentButton", "buttonRenderer", "navigationEndpoint")
                    val browse = link.text("browseEndpoint", "browseId"); val params = link.text("browseEndpoint", "params")
                    if (browse == "MPAD$id" && params != null && PARAMS.matches(params) && pageType(link) == "MUSIC_PAGE_TYPE_ARTIST_DISCOGRAPHY")
                        more += ReleaseList(browse, params, singles)
                }
            }
            ArtistPageResult(DiscoveryPage(artist, songs, releases.distinctBy { it.id }, similar), more)
        }
    }

    /** The full list behind a shelf's "More" link. */
    @Synchronized fun releases(list: ReleaseList): List<OnlineRelease> {
        if (!list.browseId.startsWith("MPAD") || !CHANNEL.matches(list.browseId.removePrefix("MPAD")) || !PARAMS.matches(list.params))
            throw YouTubeLookupException(UNAVAILABLE)
        val root = call("browse") { put("browseId", list.browseId); put("params", list.params) }
        return parsed {
            val grid = sections(root).firstNotNullOfOrNull { it.at("gridRenderer") } ?: throw YouTubeLookupException(UNAVAILABLE)
            grid.list("items").mapNotNull { it.at("musicTwoRowItemRenderer") }
                .filter { pageType(it.at("navigationEndpoint")) == "MUSIC_PAGE_TYPE_ALBUM" }.mapNotNull { releaseItem(it, list.singles) }
        }
    }

    /** The artist page, with each shelf that has a "More" link replaced by its full list: at most 3 requests. */
    @Synchronized fun discover(channelId: String): DiscoveryPage {
        val result = artistPage(channelId)
        var releases = result.page.releases
        for (list in result.more) {
            val full = releases(list)
            val shelf = { release: OnlineRelease -> (release.kind == ReleaseKind.ALBUM) != list.singles }
            releases = releases.filterNot(shelf) + full
        }
        return result.page.copy(releases = releases.distinctBy { it.id })
    }

    /** An album's track list, for previews. One request; nothing is saved. */
    @Synchronized fun albumTracks(albumId: String): List<OnlineSong> {
        if (!ALBUM.matches(albumId)) throw YouTubeLookupException("That isn't a YouTube Music album.")
        val root = call("browse") { put("browseId", albumId) }
        return parsed {
            val columns = root.at("contents", "twoColumnBrowseResultsRenderer") ?: throw YouTubeLookupException(UNAVAILABLE)
            val title = name(runs(columns.list("tabs", 0, "tabRenderer", "content", "sectionListRenderer", "contents")
                .firstNotNullOfOrNull { it.at("musicResponsiveHeaderRenderer") }.at("title")).firstOrNull())
            val shelf = columns.list("secondaryContents", "sectionListRenderer", "contents").firstNotNullOfOrNull { it.at("musicShelfRenderer") }
                ?: throw YouTubeLookupException(UNAVAILABLE)
            shelf.list("contents").mapNotNull { item ->
                val row = item.at("musicResponsiveListItemRenderer")
                // A track YouTube can't play here has no video ID; it is left out.
                val video = row.text("playlistItemData", "videoId")?.takeIf { VIDEO.matches(it) } ?: return@mapNotNull null
                OnlineSong(video, name(runs(row.at("flexColumns", 0, "musicResponsiveListItemFlexColumnRenderer", "text")).firstOrNull()) ?: return@mapNotNull null, title)
            }.distinctBy { it.id }.take(100)
        }
    }

    /** Not synchronized: a slow photo must not hold up a lookup. */
    fun photo(url: String): ByteArray = fetch(url, null, image = true).bytes

    private fun artistItem(item: JsonElement): OnlineArtist? {
        val id = item.text("navigationEndpoint", "browseEndpoint", "browseId")?.takeIf { CHANNEL.matches(it) } ?: return null
        return OnlineArtist(id, name(runs(item.at("title")).lastOrNull()) ?: return null, photo(item.at("thumbnailRenderer")))
    }
    private fun releaseItem(item: JsonElement, singles: Boolean): OnlineRelease? {
        val id = item.text("navigationEndpoint", "browseEndpoint", "browseId")?.takeIf { ALBUM.matches(it) } ?: return null
        val subtitle = runs(item.at("subtitle"))
        val kind = when {
            !singles -> ReleaseKind.ALBUM
            subtitle.size >= 2 && subtitle.first().trim().equals("EP", ignoreCase = true) -> ReleaseKind.EP
            else -> ReleaseKind.SINGLE
        }
        return OnlineRelease(id, name(runs(item.at("title")).firstOrNull()) ?: return null, kind, subtitle.lastOrNull()?.trim()?.take(20))
    }
}

class NetworkYouTubeTransport : YouTubeTransport {
    private val client = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    override fun send(url: String, headers: Map<String, String>, body: String?, limit: Int): EnrichmentResponse {
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) -> builder.header(k, v) }
        if (body != null) builder.post(body.toRequestBody("application/json".toMediaType()))
        return client.newCall(builder.build()).execute().use { response ->
            val bytes = ByteArrayOutputStream()
            if (response.isSuccessful) response.body.byteStream().use { input ->
                val buffer = ByteArray(16384)
                while (true) { val n = input.read(buffer); if (n < 0) break; require(bytes.size().toLong() + n <= limit) { "Response is too large." }; bytes.write(buffer, 0, n) }
            }
            EnrichmentResponse(response.code, response.header("Content-Type").orEmpty(), bytes.toByteArray(), response.header("Retry-After"))
        }
    }
}
