package com.localmusic.player

import android.content.Context
import android.graphics.BitmapFactory
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.localmusic.core.ArtistProfile
import com.localmusic.core.DiscoveryMatch
import com.localmusic.core.OnlineArtist
import com.localmusic.core.OnlineSong
import com.localmusic.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** What the artist page shows: the matched YouTube Music artist and its saved lookup, if one is still fresh. */
data class DiscoveryShown(val match: DiscoveryArtistRow, val saved: SavedDiscovery?)

/**
 * The "Online discovery (YouTube Music)" switch and every discovery request. Nothing here reaches the network while the switch is
 * off; saved results are read from the database either way.
 */
class OnlineDiscovery(private val context: Context, private val store: MusicStore) {
    private val settings = context.getSharedPreferences("online-discovery", Context.MODE_PRIVATE)
    var enabled by mutableStateOf(settings.getBoolean("enabled", false)); private set
    fun turn(on: Boolean) { settings.edit().putBoolean("enabled", on).apply(); enabled = on }

    private val client = YouTubeMusicClient(object : LyricsCooldown {
        private val file = AtomicFile(File(context.filesDir, "youtube-music-cooldown"))
        override fun read(): Long = try { file.openRead().bufferedReader().use { it.readText().toLong() } } catch (_: java.io.FileNotFoundException) { 0 }
        override fun write(untilMs: Long) { val out = file.startWrite(); try { out.write(untilMs.toString().toByteArray()); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out); throw e } }
    })
    private val photos = File(context.cacheDir, "discovery-photos")

    private fun online() { if (!enabled) throw YouTubeLookupException("Turn on Online discovery in Settings first.") }

    suspend fun saved(artist: String): DiscoveryShown? = withContext(Dispatchers.IO) {
        val key = ArtistProfile.key(artist); val repo = store.repository()
        repo.discoveryMatch(key)?.let { DiscoveryShown(it, repo.discoveryResult(key, System.currentTimeMillis())) }
    }

    /** Looks the artist up again. The first lookup matches the library name to YouTube's best search result. */
    suspend fun refresh(artist: String): DiscoveryShown = withContext(Dispatchers.IO) {
        online()
        val key = ArtistProfile.key(artist); val repo = store.repository()
        val match = repo.discoveryMatch(key) ?: run {
            val found = DiscoveryMatch.pick(artist, runInterruptible { client.searchArtists(artist) })
                ?: throw YouTubeLookupException("YouTube Music has no artist called $artist. Use Wrong artist? to search another name.")
            DiscoveryArtistRow(key, found.id, found.name, found.photoUrl, false, System.currentTimeMillis()).also { repo.saveDiscoveryMatch(it) }
        }
        val page = runInterruptible { client.discover(match.channelId) }
        val now = System.currentTimeMillis()
        repo.saveDiscoveryResult(key, page, now)
        DiscoveryShown(match, SavedDiscovery(page, now))
    }

    suspend fun search(query: String): List<OnlineArtist> = withContext(Dispatchers.IO) { online(); runInterruptible { client.searchArtists(query) } }

    /** "Wrong artist?": keeps the user's pick for good (and in backups), then looks it up. */
    suspend fun choose(artist: String, picked: OnlineArtist): DiscoveryShown = withContext(Dispatchers.IO) {
        online()
        // Backups refuse artist keys over 300 characters (as for saved artist profiles), so never save a choice that would block them.
        if (ArtistProfile.key(artist).length > 300) throw YouTubeLookupException("This artist name is too long to save a choice for.")
        store.repository().saveDiscoveryMatch(DiscoveryArtistRow(ArtistProfile.key(artist), picked.id, picked.name, picked.photoUrl, true, System.currentTimeMillis()))
        refresh(artist)
    }

    /** An album's tracks for previews; looked up on each tap and not saved. */
    suspend fun albumTracks(albumId: String): List<OnlineSong> = withContext(Dispatchers.IO) { online(); runInterruptible { client.albumTracks(albumId) } }

    /** Finds a preview stream (personal build only). Any failure on YouTube's side gives the same clear message as the lookups. */
    suspend fun preview(song: OnlineSong, artist: String): PreviewStream = withContext(Dispatchers.IO) {
        online()
        try { runInterruptible { YouTubePreviews.stream(song.id, song.title, artist) } }
        catch (e: CancellationException) { throw e } catch (e: Exception) { throw YouTubeLookupException(YouTubeMusicClient.UNAVAILABLE, e) }
    }

    /** A cached photo file; downloaded only while the switch is on. */
    suspend fun photo(url: String?): String? = withContext(Dispatchers.IO) {
        if (url == null) return@withContext null
        val name = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
        val file = File(photos, name)
        if (file.isFile) return@withContext file.path
        if (!enabled) return@withContext null
        try {
            val bytes = runInterruptible { client.photo(url) }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) return@withContext null
            photos.mkdirs()
            val old = photos.listFiles().orEmpty().sortedBy { it.lastModified() }
            var total = old.sumOf { it.length() }
            for (stale in old) { if (total + bytes.size <= 16L * 1024 * 1024) break; total -= stale.length(); stale.delete() }
            val staged = File.createTempFile("photo-", ".tmp", photos)
            try { staged.writeBytes(bytes); check(staged.renameTo(file)) } finally { staged.delete() }
            file.path
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
}
