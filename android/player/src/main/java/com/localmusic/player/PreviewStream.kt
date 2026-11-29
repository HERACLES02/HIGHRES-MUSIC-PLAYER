package com.localmusic.player

import android.os.Bundle

/** One resolved preview: a temporary YouTube audio address plus what the lock screen and badge show. Never saved. */
data class PreviewStream(val videoId: String, val title: String, val artist: String, val url: String, val userAgent: String?, val label: String) {
    fun bundle() = Bundle().apply {
        putString("videoId", videoId); putString("title", title); putString("artist", artist)
        putString("url", url); putString("userAgent", userAgent); putString("label", label)
    }
    companion object {
        fun from(args: Bundle) = PreviewStream(requireNotNull(args.getString("videoId")), args.getString("title").orEmpty().take(300),
            args.getString("artist").orEmpty().take(300), requireNotNull(args.getString("url")), args.getString("userAgent"),
            requireNotNull(args.getString("label")).take(120))
    }
}
