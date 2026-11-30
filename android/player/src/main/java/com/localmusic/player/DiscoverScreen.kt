package com.localmusic.player

import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.localmusic.core.*
import com.localmusic.data.YouTubeMusicClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private fun because(names: List<String>) =
    "Because you have " + (if (names.size <= 3) names.joinToString(", ") else names.take(3).joinToString(", ") + " and ${names.size - 3} more")

/** Suggestions from the user's top artists. Only Refresh sends requests; opening the screen shows the last saved results. */
@Composable
fun DiscoverScreen(discovery: OnlineDiscovery, tracks: List<Track>, soulseekSearch: ((String) -> Unit)?, previewing: PreviewShown?, send: (String, Bundle) -> Unit) {
    val scope = rememberCoroutineScope()
    val previews = remember { PreviewControl(scope, send) }
    // Which video a suggestion's preview resolved to, so its button shows "close" while that video plays.
    val previewed = remember { mutableStateMapOf<String, String>() }
    var opened by remember { mutableStateOf<Suggestion?>(null) }
    val state = discovery.discover
    LaunchedEffect(tracks) { discovery.loadSuggestions(tracks) }
    fun previewButton(artist: OnlineArtist) = previews.button(artist.id, previewed[artist.id]?.let { it == previewing?.videoId } == true, previewing?.label) {
        discovery.previewArtist(artist).also { previewed[artist.id] = it.videoId }
    }
    fun hide(artist: OnlineArtist) { scope.launch { try { discovery.notInterested(artist) } catch (e: CancellationException) { throw e } catch (_: Exception) {} } }
    opened?.let { suggestion ->
        BackHandler { opened = null }
        SuggestedArtist(suggestion, discovery, soulseekSearch, previews, previewing, close = { opened = null },
            hide = { hide(suggestion.artist); opened = null })
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Discover", style = MaterialTheme.typography.headlineMedium)
            Text("Artists like the ones you play most, from YouTube Music. It looks up your top 20 artists only when you tap Refresh; " +
                "results are kept for 7 days and show offline.", style = MaterialTheme.typography.bodySmall)
            PlayerActions { Button(enabled = state.checking == null && discovery.enabled, onClick = { discovery.refreshSuggestions(tracks) }) { Text("Refresh") } }
            state.checking?.let { (done, total) ->
                Text("Checking $done of $total artists")
                LinearProgressIndicator(progress = { done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
            }
            if (state.error.isNotBlank()) Text(state.error, color = MaterialTheme.colorScheme.error)
            if (previews.error.isNotBlank()) Text(previews.error, color = MaterialTheme.colorScheme.error)
            val list = state.suggestions
            if (state.checking == null) when {
                list == null -> {}
                list.isEmpty() -> Text("No suggestions yet. Tap Refresh to look up artists similar to yours.")
                else -> Text(countLabel(list.size, "suggestion"), style = MaterialTheme.typography.labelMedium)
            }
        }
        items(state.suggestions.orEmpty(), key = { it.artist.id }) { suggestion ->
            val artist = suggestion.artist
            DiscoveryRow(artist.name, because(suggestion.because), youTubeArtist(artist.id), soulseekSearch?.let { { it(artist.name) } }, previewButton(artist),
                more = listOf("Not interested" to { hide(artist) }),
                leading = { DiscoveryPhoto(discovery, artist.photoUrl, artist.name, Modifier.size(56.dp)) }, onClick = { opened = suggestion })
        }
    }
}

/** A suggestion's own page: its top songs and albums from one lookup, kept only while the app runs. */
@Composable
private fun SuggestedArtist(suggestion: Suggestion, discovery: OnlineDiscovery, soulseekSearch: ((String) -> Unit)?, previews: PreviewControl,
    previewing: PreviewShown?, close: () -> Unit, hide: () -> Unit) {
    val artist = suggestion.artist
    val handler = LocalUriHandler.current
    var page by remember(artist.id) { mutableStateOf<DiscoveryPage?>(null) }
    var busy by remember(artist.id) { mutableStateOf(true) }
    var error by remember(artist.id) { mutableStateOf("") }
    LaunchedEffect(artist.id) {
        try { page = discovery.suggestedArtist(artist) } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message ?: YouTubeMusicClient.UNAVAILABLE }
        finally { busy = false }
    }
    // The artist isn't in the library, so every album and top song is new; view() still drops singles and repeated editions.
    val view = remember(page) { page?.let { DiscoveryMatch.view(it, emptyList(), emptyList(), emptyList()) } }
    fun songPreview(song: OnlineSong) = previews.button(song.id, previewing?.videoId == song.id, previewing?.label) { discovery.preview(song, artist.name) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            TextButton(onClick = close) { Icon(PlayerGlyph.Back, null); Spacer(Modifier.width(6.dp)); Text("Discover") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                DiscoveryPhoto(discovery, artist.photoUrl, artist.name, Modifier.size(96.dp)); Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    MarqueeText(artist.name, style = MaterialTheme.typography.headlineSmall)
                    Text(because(suggestion.because), style = MaterialTheme.typography.bodySmall)
                }
            }
            PlayerActions {
                TextButton(onClick = { runCatching { handler.openUri(youTubeArtist(artist.id)) } }) { Text("Open in YouTube Music") }
                if (soulseekSearch != null) TextButton(onClick = { soulseekSearch(artist.name) }) { Text("Search on Soulseek") }
                TextButton(onClick = hide) { Text("Not interested") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            if (previews.error.isNotBlank()) Text(previews.error, color = MaterialTheme.colorScheme.error)
        }
        if (view != null) {
            item { Text("Top songs", style = MaterialTheme.typography.titleMedium); if (view.missingSongs.isEmpty()) Text("YouTube Music lists no top songs.") }
            items(view.missingSongs, key = { "song:" + it.id }) { song ->
                DiscoveryRow(song.title, song.album.orEmpty(), youTubeSong(song.id), soulseekSearch?.let { { it("${artist.name} ${song.title}") } }, songPreview(song))
            }
            item { Text("Albums and EPs", style = MaterialTheme.typography.titleMedium); if (view.missingReleases.isEmpty()) Text("YouTube Music lists no albums or EPs.") }
            items(view.missingReleases, key = { "album:" + it.id }) { r ->
                DiscoveryRow(r.title, listOfNotNull(if (r.kind == ReleaseKind.EP) "EP" else "Album", r.year).joinToString(" · "), youTubeAlbum(r.id),
                    soulseekSearch?.let { { it("${artist.name} ${r.title}") } })
            }
        }
    }
}
