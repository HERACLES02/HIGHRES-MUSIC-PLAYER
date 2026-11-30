package com.localmusic.player

import android.content.Context
import android.graphics.BitmapFactory
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.localmusic.core.*
import com.localmusic.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** What the artist page shows: the matched YouTube Music artist and its saved lookup, if one is still fresh. */
data class DiscoveryShown(val match: DiscoveryArtistRow, val saved: SavedDiscovery?)

/** The Discover screen's state. [suggestions] is null until they have been worked out once; [checking] counts seeds during a Refresh. */
data class DiscoverState(val suggestions: List<Suggestion>? = null, val checking: Pair<Int, Int>? = null, val error: String = "")

/**
 * The "Online discovery (YouTube Music)" switch and every discovery request. Nothing here reaches the network while the switch is
 * off; saved results are read from the database either way.
 */
class OnlineDiscovery(private val context: Context, private val store: MusicStore, private val scope: CoroutineScope) {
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

    var discover by mutableStateOf(DiscoverState()); private set
    var hidden by mutableStateOf<List<NotInterestedRow>>(emptyList()); private set
    private var refreshing: Job? = null
    @Volatile private var refreshesDone = 0
    // A suggested artist's lookup lives only while the app runs: suggestions are not library artists, so nothing is saved for them.
    private val suggestedPages = java.util.concurrent.ConcurrentHashMap<String, DiscoveryPage>()
    private val suggestedSongs = java.util.concurrent.ConcurrentHashMap<String, OnlineSong>()

    private suspend fun seeds(tracks: List<Track>): List<SeedArtist> {
        val plays = store.repository().playCounts().associate { it.trackId to it.plays }
        return DiscoverRanking.seeds(tracks.map { TasteSong(it.tags.artists, plays[it.id.value.toString()] ?: 0, it.favorite) })
    }

    /** Works suggestions out from saved results only; never reaches the network. */
    private suspend fun suggest(tracks: List<Track>, seeds: List<SeedArtist>): List<Suggestion> {
        val pages = seeds.mapNotNull { seed ->
            try { saved(seed.name)?.saved?.let { seed.name to it.page } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        }.toMap()
        hidden = store.repository().notInterested()
        return DiscoverRanking.suggest(seeds, pages.mapValues { it.value.similar }, pages.values.mapTo(HashSet()) { it.artist.id },
            tracks.flatMap { it.tags.artists + listOfNotNull(it.tags.albumArtist) }, hidden.mapTo(HashSet()) { it.channelId })
    }

    /** Shows the last results (saved for 7 days) when the screen opens. */
    suspend fun loadSuggestions(tracks: List<Track>) = withContext(Dispatchers.IO) {
        if (refreshing?.isActive == true) return@withContext
        val before = refreshesDone
        val suggestions = try { suggest(tracks, seeds(tracks)) } catch (e: CancellationException) { throw e } catch (_: Exception) { return@withContext }
        // A Refresh that started or finished meanwhile has newer results.
        if (refreshing?.isActive != true && refreshesDone == before) discover = discover.copy(suggestions = suggestions)
    }

    /**
     * Refresh on the Discover screen: looks up each seed whose saved result is missing or older than 7 days, one at a time, saving
     * each as the artist page would. It keeps running if the screen is left, and a failed seed only adds to the message at the end.
     */
    fun refreshSuggestions(tracks: List<Track>) {
        if (!enabled || refreshing?.isActive == true) return
        refreshing = scope.launch(Dispatchers.IO) {
            var failed = 0; var lastError = ""
            try {
                val seeds = seeds(tracks)
                seeds.forEachIndexed { index, seed ->
                    if (!enabled) return@forEachIndexed
                    discover = discover.copy(checking = index + 1 to seeds.size, error = "")
                    try { if (saved(seed.name)?.saved == null) refresh(seed.name) } catch (e: CancellationException) { throw e } catch (e: Exception) { failed++; lastError = e.message ?: YouTubeMusicClient.UNAVAILABLE }
                }
                val error = when {
                    seeds.isEmpty() -> "Add some music first: suggestions come from the artists in your library."
                    failed > 0 -> "$failed of ${seeds.size} artists couldn't be checked. $lastError"
                    else -> ""
                }
                discover = DiscoverState(suggest(tracks, seeds), null, error)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                discover = discover.copy(checking = null, error = e.message ?: YouTubeMusicClient.UNAVAILABLE)
            } finally { refreshesDone++ }
        }
    }

    suspend fun notInterested(artist: OnlineArtist) = withContext(Dispatchers.IO) {
        store.repository().markNotInterested(NotInterestedRow(artist.id, artist.name.take(300), System.currentTimeMillis()))
        hidden = store.repository().notInterested()
        discover = discover.copy(suggestions = discover.suggestions?.filterNot { it.artist.id == artist.id })
    }

    /** Settings' undo: the artist can be suggested again from the next Refresh. */
    suspend fun undoNotInterested(channelId: String) = withContext(Dispatchers.IO) {
        store.repository().undoNotInterested(channelId)
        hidden = store.repository().notInterested()
    }

    suspend fun loadHidden() = withContext(Dispatchers.IO) { hidden = store.repository().notInterested() }

    /** A suggested artist's top songs and full album list (up to 3 requests the first time). */
    suspend fun suggestedArtist(artist: OnlineArtist): DiscoveryPage = withContext(Dispatchers.IO) {
        suggestedPages[artist.id] ?: run { online(); runInterruptible { client.discover(artist.id) } }.also { suggestedPages[artist.id] = it }
    }

    /** A suggestion's preview plays the artist's first top song: one request when that song isn't known yet. */
    suspend fun previewArtist(artist: OnlineArtist): PreviewStream = withContext(Dispatchers.IO) {
        online()
        val song = suggestedPages[artist.id]?.topSongs?.firstOrNull() ?: suggestedSongs[artist.id]
            ?: runInterruptible { client.artistPage(artist.id) }.page.topSongs.firstOrNull()?.also { suggestedSongs[artist.id] = it }
            ?: throw YouTubeLookupException("YouTube Music lists no songs to preview for ${artist.name}.")
        preview(song, artist.name)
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
