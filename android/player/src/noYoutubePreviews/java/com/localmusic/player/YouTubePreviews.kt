package com.localmusic.player

/** The public build has no YouTube previews: NewPipeExtractor is not packaged (see build.gradle.kts). */
object YouTubePreviews {
    const val AVAILABLE = false
    fun stream(videoId: String, title: String, artist: String): PreviewStream = throw UnsupportedOperationException("Previews are not in this build.")
}
