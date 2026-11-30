package com.localmusic.core

fun previewChecks() {
    var count = 0
    fun verify(ok: Boolean, msg: String) { count++; check(ok) { "Preview: $msg" } }
    fun stream(codec: String, kbps: Int, progressive: Boolean = true, original: Boolean = true) = PreviewCandidate(codec, kbps, progressive, original)

    // The real list YouTube offered for one song on 2026-11-30 (itags 139, 140, 249, 250, 251).
    val offered = listOf(stream("mp4a.40.5", 48), stream("mp4a.40.2", 128), stream("opus", 50), stream("opus", 70), stream("opus", 160))
    verify(PreviewRules.choose(offered) == 1, "the ~128 kbps AAC stream is chosen")
    verify(PreviewRules.choose(listOf(stream("opus", 160), stream("opus", 70))) == 0, "without 128 kbps, the closest bitrate wins")
    verify(PreviewRules.choose(listOf(stream("opus", 128), stream("mp4a.40.2", 128))) == 1, "a tie prefers AAC")
    verify(PreviewRules.choose(listOf(stream("mp4a.40.2", 128, progressive = false), stream("opus", 50))) == 1, "only directly streamable files are used")
    verify(PreviewRules.choose(listOf(stream("mp4a.40.2", 128, original = false), stream("opus", 160))) == 1, "a dubbed audio track is never chosen")
    verify(PreviewRules.choose(listOf(stream("mp4a.40.2", 128, progressive = false))) == null, "nothing usable gives no stream")
    verify(PreviewRules.choose(emptyList()) == null, "no streams gives no stream")

    verify(PreviewRules.label("mp4a.40.2", 128) == "Preview · YouTube · AAC lossy ~128 kbps", "AAC label")
    verify(PreviewRules.label("opus", 160) == "Preview · YouTube · Opus lossy ~160 kbps", "Opus label")
    verify(PreviewRules.label("", 0) == "Preview · YouTube · lossy", "unknown codec and bitrate still say lossy")
    for (label in listOf(PreviewRules.label("flac", 1411), PreviewRules.label("mp4a.40.2", 128)))
        verify("lossy" in label && listOf("hi-res", "Hi-Res", "bit-perfect", "kHz", "/").none { it in label }, "never a hi-res label: $label")

    verify(PreviewRules.streamAllowed("https://rr1---sn-q4ocqauq-q5js.googlevideo.com/videoplayback?expire=1&itag=140"), "YouTube's stream host")
    for (url in listOf("http://rr1---sn-q4ocqauq-q5js.googlevideo.com/videoplayback?itag=140", "https://googlevideo.com/videoplayback",
        "https://evil.example/videoplayback?host=.googlevideo.com", "https://rr1.googlevideo.com.evil.example/videoplayback",
        "https://user@rr1.googlevideo.com/videoplayback", "https://rr1.googlevideo.com:8443/videoplayback", "https://rr1.googlevideo.com/other", "not a url"))
        verify(!PreviewRules.streamAllowed(url), "stream address refused: $url")
    verify(PreviewRules.lookupAllowed("https://www.youtube.com/youtubei/v1/player?prettyPrint=false") &&
        PreviewRules.lookupAllowed("https://youtubei.googleapis.com/youtubei/v1/player"), "the extractor's two hosts")
    for (url in listOf("http://www.youtube.com/youtubei/v1/player", "https://example.com/", "https://www.youtube.com.evil.example/", "https://x@www.youtube.com/"))
        verify(!PreviewRules.lookupAllowed(url), "lookup address refused: $url")

    for (playing in listOf(true, false)) {
        for (end in listOf(PreviewEnd.TIME_UP, PreviewEnd.CLOSED, PreviewEnd.FINISHED, PreviewEnd.FAILED))
            verify(PreviewRules.resumePlaying(playing, end) == playing, "after $end your song is ${if (playing) "playing" else "paused"} again")
        verify(PreviewRules.resumePlaying(playing, PreviewEnd.PLAY_OWN), "pressing Play on your own music plays it")
        verify(!PreviewRules.resumePlaying(playing, PreviewEnd.PAUSED), "a pause or interruption leaves your song paused")
    }
    println("Preview checks passed: $count assertions.")
}
