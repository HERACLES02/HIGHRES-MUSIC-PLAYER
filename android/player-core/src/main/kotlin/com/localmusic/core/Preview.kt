package com.localmusic.core

import java.net.URI

/** One audio-only stream YouTube offers for a song. [progressive] means a plain file the player can stream directly. */
data class PreviewCandidate(val codec: String, val averageKbps: Int, val progressive: Boolean, val originalAudio: Boolean)

/** Why a preview stopped. */
enum class PreviewEnd { TIME_UP, CLOSED, FINISHED, FAILED, PLAY_OWN, PAUSED }

/** 30-second YouTube previews (personal build only): which stream to ask for, how it is labelled, and where it may come from. */
object PreviewRules {
    const val LIMIT_MS = 30_000L
    private const val STANDARD_KBPS = 128
    private val LOOKUP_HOSTS = setOf("www.youtube.com", "youtubei.googleapis.com")
    private val STREAM_HOST = Regex("[a-z0-9-]+(\\.[a-z0-9-]+)*\\.googlevideo\\.com")

    /** The stream closest to a standard ~128 kbps; a tie prefers AAC, which every Android phone decodes. */
    fun choose(candidates: List<PreviewCandidate>): Int? = candidates.indices
        .filter { candidates[it].progressive && candidates[it].originalAudio }
        .minWithOrNull(compareBy<Int> { kotlin.math.abs(candidates[it].averageKbps - STANDARD_KBPS) }.thenBy { codec(candidates[it].codec) != "AAC" })

    /** The badge for a preview, from the stream's own codec and bitrate. Always says lossy, never a sample rate or bit depth. */
    fun label(codec: String, averageKbps: Int): String =
        listOfNotNull("Preview · YouTube · " + listOfNotNull(codec(codec), "lossy").joinToString(" "), averageKbps.takeIf { it > 0 }?.let { "~$it kbps" })
            .joinToString(" ")

    private fun codec(value: String) = when {
        value.startsWith("mp4a", ignoreCase = true) -> "AAC"
        value.equals("opus", ignoreCase = true) -> "Opus"
        else -> null
    }

    /** The audio itself: HTTPS from YouTube's video servers only. */
    fun streamAllowed(url: String): Boolean = https(url) { host, path -> STREAM_HOST.matches(host) && path == "/videoplayback" }

    /** NewPipeExtractor's own requests while finding the stream. */
    fun lookupAllowed(url: String): Boolean = https(url) { host, _ -> host in LOOKUP_HOSTS }

    private fun https(url: String, allowed: (String, String) -> Boolean): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host ?: return false
        return uri.scheme == "https" && uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443) && allowed(host, uri.rawPath.orEmpty())
    }

    /** Whether your own song plays again once the preview is over. */
    fun resumePlaying(wasPlaying: Boolean, end: PreviewEnd): Boolean = when (end) {
        PreviewEnd.PLAY_OWN -> true
        PreviewEnd.PAUSED -> false
        else -> wasPlaying
    }
}
