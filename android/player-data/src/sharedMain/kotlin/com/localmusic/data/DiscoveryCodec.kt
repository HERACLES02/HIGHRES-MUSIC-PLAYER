package com.localmusic.data

import com.localmusic.core.*
import kotlinx.serialization.json.*

data class SavedDiscovery(val page: DiscoveryPage, val fetchedAtMs: Long)

/** Wire format of a saved YouTube Music lookup (discovery_result.payload), independent of Kotlin property names. */
object DiscoveryCodec {
    const val KEEP_MS = 7L * 24 * 60 * 60 * 1000
    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.also { require(it.isString) }.content
    private fun JsonObject.opt(key: String) = get(key)?.takeUnless { it == JsonNull }?.jsonPrimitive?.also { require(it.isString) }?.content
    private fun artist(a: OnlineArtist) = buildJsonObject { put("id", a.id); put("name", a.name); put("photo", a.photoUrl) }
    private fun artist(o: JsonObject) = OnlineArtist(o.str("id"), o.str("name"), o.opt("photo"))
    private fun JsonObject.list(key: String) = getValue(key).jsonArray.also { require(it.size <= 1000) }.map { it.jsonObject }

    fun encode(page: DiscoveryPage): String = buildJsonObject {
        put("v", 1); put("artist", artist(page.artist))
        put("songs", JsonArray(page.topSongs.map { s -> buildJsonObject { put("id", s.id); put("title", s.title); put("album", s.album) } }))
        put("releases", JsonArray(page.releases.map { r -> buildJsonObject { put("id", r.id); put("title", r.title); put("kind", r.kind.name); put("year", r.year) } }))
        put("similar", JsonArray(page.similar.map(::artist)))
    }.toString()

    fun decode(text: String): DiscoveryPage {
        val o = Json.parseToJsonElement(text).jsonObject
        require(o.getValue("v").jsonPrimitive.int == 1) { "Unsupported saved discovery format" }
        return DiscoveryPage(artist(o.getValue("artist").jsonObject),
            o.list("songs").map { OnlineSong(it.str("id"), it.str("title"), it.opt("album")) },
            o.list("releases").map { OnlineRelease(it.str("id"), it.str("title"), ReleaseKind.valueOf(it.str("kind")), it.opt("year")) },
            o.list("similar").map(::artist))
    }
}
