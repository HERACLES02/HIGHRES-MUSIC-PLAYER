package com.localmusic.data

import com.localmusic.core.ReleaseKind
import java.util.Locale

/** Parses trimmed real YouTube Music responses (captured 2026-11-29 and 2026-11-30, src/jvmTest/resources/youtube). */
fun youTubeMusicChecks() {
    var count = 0
    fun verify(ok: Boolean, label: String) { count++; check(ok) { "YouTube Music: $label" } }
    fun fixture(name: String) = checkNotNull(YouTubeMusicClient::class.java.getResourceAsStream("/youtube/$name.json")).readBytes()
    fun failsClearly(label: String, expected: String? = null, block: () -> Unit) {
        val message = try { block(); null } catch (e: YouTubeLookupException) { e.message }
        verify(!message.isNullOrBlank() && (expected == null || message == expected), label)
    }
    val radiohead = "UCr_iyUANcn9OX_yy9piYoLw"; val selway = "UCVkgYnsZCgJxYBUG8N8g56A"; val okComputer = "MPREb_yXhSI4FCUo6"
    var clock = 10_000L; var until = 0L
    val cooldown = object : LyricsCooldown { override fun read() = until; override fun write(untilMs: Long) { until = untilMs } }
    data class Sent(val url: String, val headers: Map<String, String>, val body: String?)
    val sent = mutableListOf<Sent>()
    var answer: (Sent) -> EnrichmentResponse = { request ->
        val body = request.body.orEmpty()
        val name = when {
            request.url.contains("/search?") -> "search-artists"
            "\"browseId\":\"MPAD$radiohead\"" in body && "ggMIegYIARoCAQI" in body -> "discography-albums"
            "\"browseId\":\"MPAD$radiohead\"" in body -> "discography-singles"
            "\"browseId\":\"MPAD$selway\"" in body -> "discography-singles"
            "\"browseId\":\"$radiohead\"" in body -> "artist-page"
            "\"browseId\":\"$selway\"" in body -> "artist-page-small"
            "\"browseId\":\"$okComputer\"" in body -> "album-page"
            else -> error("Unexpected request $body")
        }
        EnrichmentResponse(200, "application/json; charset=UTF-8", fixture(name))
    }
    val client = YouTubeMusicClient(cooldown, { url, headers, body, _ -> Sent(url, headers, body).let { sent += it; answer(it) } },
        { clock }, { Locale.JAPAN })
    verify(sent.isEmpty(), "construction sends nothing")

    val found = client.searchArtists("Radiohead")
    verify(found.first().id == radiohead && found.first().name == "Radiohead", "artist search returns name and channel ID")
    verify(found.size >= 4 && found.all { it.id.startsWith("UC") }, "every search result is an artist channel")
    verify(found.first().photoUrl?.startsWith("https://lh3.googleusercontent.com/") == true, "artist search returns a photo")
    val search = sent.single()
    verify(search.url == "https://music.youtube.com/youtubei/v1/search?prettyPrint=false" && search.body!!.contains("\"query\":\"Radiohead\""), "search posts to YouTube Music")
    verify(search.body!!.contains("\"hl\":\"ja\"") && search.body.contains("\"gl\":\"JP\""), "phone locale sets language and region")
    verify(search.headers["Content-Type"] == "application/json", "request body is JSON")

    sent.clear()
    val page = client.discover(radiohead)
    verify(sent.size == 3, "the artist page plus the full album and single/EP lists: 3 requests")
    verify(page.artist.id == radiohead && page.artist.name == "Radiohead", "artist header read")
    verify(page.artist.photoUrl?.contains("=w240-h240") == true, "header photo is asked for at a small size")
    verify(page.topSongs.size == 5 && page.topSongs.first().title == "Creep" && page.topSongs.first().album == "Pablo Honey" &&
        page.topSongs.first().id == "zFYEYRcjK2g", "top songs with video ID and album")
    val albums = page.releases.filter { it.kind == ReleaseKind.ALBUM }
    verify(albums.size == 15 && albums.any { it.title == "OK Computer" && it.year == "1997" && it.id == "MPREb_yXhSI4FCUo6" }, "the full album list replaces the first few")
    verify(page.releases.single { it.kind == ReleaseKind.EP }.title == "Drill EP", "the full single/EP list finds the EP")
    verify(page.releases.any { it.kind == ReleaseKind.SINGLE && it.title == "Creep" }, "singles are labelled as singles")
    verify(page.similar.first().name == "David Bowie" && page.similar.size == 10 && page.similar.none { it.id == radiohead }, "Fans might also like")

    sent.clear()
    val small = client.discover(selway)
    verify(sent.size == 2, "an album shelf without a More link needs no extra request")
    verify(small.releases.count { it.kind == ReleaseKind.ALBUM } == 5 && small.topSongs.size == 5 && small.similar.size == 10, "small artist page")

    sent.clear()
    val album = client.albumTracks(okComputer)
    verify(sent.size == 1 && sent.single().body!!.contains("\"browseId\":\"$okComputer\""), "an album's tracks take one request")
    verify(album.size == 12 && album.first().title == "Airbag" && album.first().id == "jNY_wLukVW0" && album.last().title == "The Tourist",
        "album tracks in order with their video IDs")
    verify(album.all { it.album == "OK Computer" }, "album tracks carry the album title")
    sent.clear()
    for (bad in listOf(radiohead, "MPREb_", "MPREb_../x")) failsClearly("invalid album ID $bad rejected") { client.albumTracks(bad) }
    verify(sent.isEmpty(), "an invalid album ID sends nothing")

    answer = { EnrichmentResponse(200, "application/json", fixture("artist-page-ja")) }
    val ja = client.artistPage(radiohead)
    verify(ja.page.releases.count { it.kind == ReleaseKind.ALBUM } == 10 && ja.page.releases.any { it.kind == ReleaseKind.SINGLE } &&
        ja.page.topSongs.size == 5 && ja.page.similar.size == 10, "shelves are found by shape, not by their translated titles")

    for ((label, response) in listOf(
        "unexpected JSON shape" to EnrichmentResponse(200, "application/json", "{}".toByteArray()),
        "broken JSON" to EnrichmentResponse(200, "application/json", "{".toByteArray()),
        "HTML instead of JSON" to EnrichmentResponse(200, "text/html", "<html></html>".toByteArray()),
        "server error" to EnrichmentResponse(500, "application/json", byteArrayOf()))) {
        answer = { response }; failsClearly("$label gives the clear message, not a crash", YouTubeMusicClient.UNAVAILABLE) { client.discover(radiohead) }
        failsClearly("album tracks: $label gives the clear message", YouTubeMusicClient.UNAVAILABLE) { client.albumTracks(okComputer) }
    }
    answer = { throw java.io.IOException("Unable to resolve host") }
    failsClearly("no network gives the clear message", YouTubeMusicClient.UNAVAILABLE) { client.searchArtists("Radiohead") }

    answer = { EnrichmentResponse(429, "application/json", byteArrayOf(), "10") }
    failsClearly("busy service gives a clear message") { client.searchArtists("Radiohead") }
    verify(until >= clock + 10_000, "busy service cooldown is saved")
    sent.clear(); failsClearly("cooldown blocks the next lookup") { client.searchArtists("Radiohead") }
    verify(sent.isEmpty(), "no request while cooling down")
    until = 0

    sent.clear()
    for (bad in listOf("../$radiohead", "UC", "MPAD$radiohead")) failsClearly("invalid channel ID $bad rejected") { client.discover(bad) }
    failsClearly("blank search rejected") { client.searchArtists(" ") }
    verify(sent.isEmpty(), "invalid input sends nothing")

    answer = { EnrichmentResponse(200, "image/jpeg", byteArrayOf(1, 2, 3)) }
    verify(client.photo("https://yt3.googleusercontent.com/abc=w120-h120").contentEquals(byteArrayOf(1, 2, 3)), "photo downloaded from YouTube's image host")
    verify(sent.last().body == null, "photos are plain downloads")
    sent.clear()
    for (bad in listOf("https://evil.invalid/a.jpg", "https://lh3.googleusercontent.com.evil.invalid/a.jpg", "http://lh3.googleusercontent.com/a.jpg", "https://music.youtube.com/a.jpg"))
        failsClearly("photo outside the image hosts rejected: $bad") { client.photo(bad) }
    verify(sent.isEmpty(), "rejected photo addresses are never requested")
    answer = { EnrichmentResponse(200, "text/html", byteArrayOf(1)) }
    failsClearly("non-image photo rejected") { client.photo("https://lh3.googleusercontent.com/a") }

    val tooBig = YouTubeMusicClient(cooldown, { _, _, _, limit -> EnrichmentResponse(200, "application/json", ByteArray(limit + 1)) }, { clock }, { Locale.US })
    failsClearly("oversized response rejected", YouTubeMusicClient.UNAVAILABLE) { tooBig.searchArtists("Radiohead") }
    println("YouTube Music checks passed: $count assertions against saved real responses.")
}
