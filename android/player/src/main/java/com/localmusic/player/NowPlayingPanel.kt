@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.localmusic.player

import android.os.Bundle
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import kotlinx.coroutines.launch
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.localmusic.core.*

private fun clockText(ms: Long) = "%d:%02d".format(ms.coerceAtLeast(0) / 60000, ms.coerceAtLeast(0) / 1000 % 60)

/** Cyberpunk accents show album, quality, time codes and active toggles in their cyan info colour; normal themes keep today's colours. */
@Composable
private fun infoColor(normal: Color): Color = if (LocalThemeStyle.current?.cyber != null) MaterialTheme.colorScheme.secondary else normal

/** The Now Playing screen background. Cyberpunk's faint cyan wash starts at the top of the screen, behind the title bar,
 *  so it has no seam under the bar. */
@Composable
internal fun nowPlayingBackground(): Modifier {
    val base = Modifier.background(MaterialTheme.colorScheme.background)
    return if (LocalThemeStyle.current?.cyber != null)
        base.background(Brush.verticalGradient(0f to MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f), 0.5f to Color.Transparent)) else base
}

/** One line that never wraps: shrinks a little when too wide, then cuts the end with "…". */
@Composable
private fun SignalBadgeText(text: String, style: androidx.compose.ui.text.TextStyle) {
    var shrink by remember(text) { mutableStateOf(false) }
    Text(text, style = if (shrink) style.copy(fontSize = style.fontSize * 0.88f) else style, maxLines = 1, softWrap = false,
        overflow = TextOverflow.Ellipsis, onTextLayout = { if (it.hasVisualOverflow && !shrink) shrink = true })
}

@Composable
fun NowPlayingPanel(track: Track, art: String?, playback: PlaybackSnapshot, controller: MediaController?, ready: Boolean,
    artworkSizePreference: String, store: MusicStore?, revision: Long, send: (String, Bundle) -> Unit, actions: FeatureActions,
    openQueue: () -> Unit, details: () -> Unit,openAudio:()->Unit,openAudioInfo:()->Unit,openArtist:()->Unit,openAlbum:()->Unit,openNative:(String)->Unit,clock:PlaybackUiState?=null) {
    var lyricsOpen by rememberSaveable { mutableStateOf(false) }
    var optionsOpen by remember { mutableStateOf(false) }
    var timerOpen by rememberSaveable { mutableStateOf(false) }
    val position = (clock?.position?.longValue ?: 0).coerceAtLeast(0)
    val duration = playback.duration.coerceAtLeast(0)
    val playing = playback.playWhenReady
    val toggle = { if (playing) controller?.pause() else controller?.play(); Unit }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp && maxWidth > maxHeight
        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val panelHeight = maxHeight
        val portraitArtRoom = (maxHeight - 400.dp * fontScale).coerceAtLeast(96.dp)
        val artworkSize = if (wide) {
            val columnWidth = ((maxWidth - 80.dp) * 0.45f).coerceAtLeast(96.dp)
            val preferred = when (artworkSizePreference) {
                "Compact" -> minOf(maxHeight * 0.56f, 220.dp)
                "Full width" -> columnWidth
                else -> minOf(maxHeight * 0.72f, 300.dp)
            }
            minOf(columnWidth, preferred, (maxHeight - 120.dp * fontScale).coerceAtLeast(96.dp)).coerceAtLeast(96.dp)
        } else minOf(portraitArtRoom, maxWidth - 48.dp, when (artworkSizePreference) {
            "Compact" -> 240.dp
            "Full width" -> 480.dp
            else -> 320.dp
        })
        val header: @Composable () -> Unit = {
            val scope = rememberCoroutineScope()
            var offset by remember(track.id) { mutableFloatStateOf(0f) }
            var settling by remember(track.id) { mutableStateOf(false) }
            var epoch by remember(track.id) { mutableIntStateOf(0) }
            val swipeThreshold = with(LocalDensity.current) { 80.dp.toPx() }
            val flingThreshold = with(LocalDensity.current) { 500.dp.toPx() }

            suspend fun settle(velocity: Float) {
                if (settling) return
                settling = true
                val started = epoch
                try {
                    val triggerPrevious = offset > swipeThreshold || velocity > flingThreshold
                    val triggerNext = offset < -swipeThreshold || velocity < -flingThreshold
                    if (triggerPrevious && ready) controller?.seekToPrevious()
                    else if (triggerNext && ready) controller?.seekToNext()

                    animate(offset, 0f, initialVelocity = velocity,
                        animationSpec = spring(dampingRatio = .9f, stiffness = 500f)) { value, _ ->
                        if (started == epoch) offset = value
                    }
                } finally {
                    if (started == epoch) {
                        offset = 0f
                        settling = false
                    }
                }
            }

            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                CoverArt(art, track.tags.title, Modifier.size(artworkSize)
                    .graphicsLayer { translationX = offset }
                    .draggable(
                        state = rememberDraggableState { delta -> if (!settling) offset += delta },
                        orientation = Orientation.Horizontal,
                        enabled = ready,
                        onDragStopped = { velocity -> scope.launch { settle(velocity) } }
                    )
                    .shadow(12.dp, cornerShape(24.dp)).clip(cornerShape(24.dp)))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        MarqueeText(track.tags.title, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold,textAlign=TextAlign.Center),autoScroll=true)
                        MarqueeText(track.tags.artists.joinToString(", ").ifBlank { "Unknown artist" },
                            modifier = Modifier.clickable(onClickLabel = "Open artist page", onClick = openArtist),
                            style = MaterialTheme.typography.bodyLarge.copy(textAlign=TextAlign.Center),
                            color = MaterialTheme.colorScheme.primary,autoScroll=true)
                        track.tags.album?.takeIf { it.isNotBlank() }?.let { MarqueeText(it, modifier = Modifier.clickable(onClickLabel = "Open album", onClick = openAlbum), style = MaterialTheme.typography.bodySmall.copy(textAlign=TextAlign.Center), color = infoColor(MaterialTheme.colorScheme.onSurfaceVariant),autoScroll=true) }
                    }

                }
            }
        }
        val controls: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
            var signalOpen by remember(track.id) { mutableStateOf(false) }
            val badge = playback.preview?.label ?: SignalBadge.short(track.audio, playback.direct)
            TextButton(onClick = { signalOpen = true }, colors = ButtonDefaults.textButtonColors(contentColor = infoColor(MaterialTheme.colorScheme.primary))) {
                SignalBadgeText(badge, readoutStyle(MaterialTheme.typography.labelMedium))
            }
            if (signalOpen) SignalDetailsDialog(controller, track.id.value.toString(), badge, SignalBadge.route(playback.output, playback.direct),
                playback.direct, openAudioInfo) { signalOpen = false }
            SeekControls(track.id, position, duration, ready) { controller?.seekTo(it) }
            PlaybackButtons(playing, ready, { controller?.seekToPrevious() }, toggle, { controller?.seekToNext() },prominent=true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                val toggleColors = IconButtonDefaults.iconToggleButtonColors(checkedContentColor = infoColor(MaterialTheme.colorScheme.primary))
                IconToggleButton(checked = controller?.shuffleModeEnabled == true,
                    onCheckedChange = { controller?.shuffleModeEnabled = it }, enabled = ready, colors = toggleColors) {
                    Icon(PlayerGlyph.Shuffle, if (controller?.shuffleModeEnabled == true) "Shuffle on" else "Shuffle off")
                }
                val repeat = controller?.repeatMode ?: Player.REPEAT_MODE_OFF
                IconToggleButton(checked = repeat != Player.REPEAT_MODE_OFF, enabled = ready, colors = toggleColors,
                    onCheckedChange = { controller?.repeatMode = (repeat + 1) % 3 }) {
                    BadgedBox(badge = { if (repeat == Player.REPEAT_MODE_ONE) Badge { Text("1") } }) {
                        Icon(PlayerGlyph.Repeat, "Repeat ${when (repeat) { Player.REPEAT_MODE_ONE -> "one"; Player.REPEAT_MODE_ALL -> "all"; else -> "off" }}")
                    }
                }
                IconButton(onClick = { lyricsOpen = true }) { Icon(PlayerGlyph.Lyrics, "Open lyrics") }
                IconButton(onClick = openQueue) { Icon(PlayerGlyph.Queue, "Open queue") }
                Box {
                    IconButton(onClick = { optionsOpen = true }) { Icon(PlayerGlyph.More, "Playback options") }
                    DropdownMenu(expanded = optionsOpen, onDismissRequest = { optionsOpen = false }) {
                        DropdownMenuItem(text = { Text("Audio controls") }, onClick = { optionsOpen = false; openAudio() })
                        DropdownMenuItem(text = { Text("Sleep timer") },enabled=ready,onClick={optionsOpen=false;timerOpen=true})
                        DropdownMenuItem(text = { Text("Artist page") }, onClick = { optionsOpen = false; openArtist() })
                        DropdownMenuItem(text = { Text("Song details") }, onClick = { optionsOpen = false; details() })
                        DropdownMenuItem(text = { Text("Stop playback") }, enabled = ready, onClick = { optionsOpen = false; controller?.stop() })
                    }
                }
            }
            when (playback.sleepMode) {
                "IMMEDIATE" -> Text("Sleep timer · ${clockText(clock?.sleepRemaining?.longValue ?: 0)} left", style = MaterialTheme.typography.labelMedium)
                "END_OF_TRACK" -> Text("Sleep timer · after this track", style = MaterialTheme.typography.labelMedium)
            }
            }
        }
        if (wide) Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.weight(0.45f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) { header() }
            Column(Modifier.weight(0.55f).fillMaxHeight().verticalScroll(rememberScrollState()).heightIn(min = panelHeight).padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) { controls() }
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = panelHeight).padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) { header(); controls() }
    }
    if (lyricsOpen) ModalBottomSheet(onDismissRequest = { lyricsOpen = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxHeight().navigationBarsPadding().padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    MarqueeText(track.tags.title, style = MaterialTheme.typography.titleLarge)
                    MarqueeText(track.tags.artists.joinToString(", "), style = MaterialTheme.typography.bodyMedium)
                }
                IconButton(onClick = { lyricsOpen = false }) { Icon(PlayerGlyph.Close, "Close lyrics") }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                LyricsPanel(track, store, revision, position, controller, send, actions, openNative, expanded = true, beforeImport = { lyricsOpen = false })
            }
            if (LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SeekControls(track.id, position, duration, ready, Modifier.weight(1f)) { controller?.seekTo(it) }
                    IconButton(onClick = { controller?.seekToPrevious() }, enabled = ready) { Icon(PlayerGlyph.Previous, "Previous track") }
                    IconButton(onClick = toggle, enabled = ready) { Icon(if (playing) PlayerGlyph.Pause else PlayerGlyph.Play, if (playing) "Pause" else "Play") }
                    IconButton(onClick = { controller?.seekToNext() }, enabled = ready) { Icon(PlayerGlyph.Next, "Next track") }
                }
            } else {
                SeekControls(track.id, position, duration, ready) { controller?.seekTo(it) }
                PlaybackButtons(playing, ready, { controller?.seekToPrevious() }, toggle, { controller?.seekToNext() })
            }
            Spacer(Modifier.height(12.dp))
        }
    }
    if (timerOpen) AlertDialog(onDismissRequest = { timerOpen = false }, title = { Text("Sleep timer") },
        text = { Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
            Text(when (playback.sleepMode) {
                "IMMEDIATE" -> "Pausing in ${clockText(clock?.sleepRemaining?.longValue ?: 0)}."
                "END_OF_TRACK" -> "Pausing after this track ends."
                else -> "No timer set."
            })
            Text("Choose when playback should pause. The timer continues while music is paused.")
            PlayerActions { listOf(1, 15, 30, 45, 60, 90, 120).forEach { minutes ->
                OutlinedButton(enabled = ready, onClick = { send(PlaybackService.SLEEP_SET, Bundle().apply { putInt("minutes", minutes) }); timerOpen = false }) { Text(countLabel(minutes, "minute")) }
            } }
            TextButton(enabled = ready, onClick = { send(PlaybackService.SLEEP_END_TRACK, Bundle.EMPTY); timerOpen = false }) { Text("End of track") }
            TextButton(enabled = ready, onClick = { send(PlaybackService.SLEEP_CANCEL, Bundle.EMPTY); timerOpen = false }) { Text("Cancel timer") }
        } }, confirmButton = { TextButton(onClick = { timerOpen = false }) { Text("Close") } })
}

@Composable
private fun SeekControls(id: TrackId, position: Long, duration: Long, ready: Boolean, modifier: Modifier = Modifier, seek: (Long) -> Unit) {
    var dragged by remember(id) { mutableStateOf<Float?>(null) }
    val active=MaterialTheme.colorScheme.primary
    val inactive=MaterialTheme.colorScheme.outlineVariant
    val rtl=LocalLayoutDirection.current==LayoutDirection.Rtl
    Column(modifier.fillMaxWidth()) {
        Slider(value = dragged ?: if (duration > 0) position.coerceAtMost(duration).toFloat() / duration else 0f,
            onValueChange = { dragged = it }, enabled = ready && duration > 0,
            onValueChangeFinished = { dragged?.let { seek((it * duration).toLong()) }; dragged = null },
            thumb={Box(Modifier.size(16.dp).background(active,handleShape()))},
            track={state->Canvas(Modifier.fillMaxWidth().height(4.dp)){
                val start=Offset(if(rtl)size.width else 0f,center.y)
                val end=Offset(if(rtl)0f else size.width,center.y)
                drawLine(inactive,start,end,strokeWidth=4.dp.toPx(),cap=StrokeCap.Round)
                val fraction=state.value.coerceIn(0f,1f)
                drawLine(active,start,Offset(start.x+(end.x-start.x)*fraction,center.y),strokeWidth=4.dp.toPx(),cap=StrokeCap.Round)
            }},
            modifier = Modifier.semantics { contentDescription = "Playback position" })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val timeColor = infoColor(Color.Unspecified)
            Text(clockText(dragged?.let { (it * duration).toLong() } ?: position), style = readoutStyle(MaterialTheme.typography.labelSmall), color = timeColor)
            Text(if (duration > 0) clockText(duration) else "Unknown duration", style = readoutStyle(MaterialTheme.typography.labelSmall), color = timeColor)
        }
    }
}
