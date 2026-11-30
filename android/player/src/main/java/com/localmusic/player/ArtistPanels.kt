package com.localmusic.player

import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.localmusic.core.*
import com.localmusic.data.LibraryExtras
import com.localmusic.data.YouTubeMusicClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
private fun SourceLink(label:String,url:String){
    val handler=LocalUriHandler.current
    TextButton(onClick={runCatching{handler.openUri(url)}}){Text(label,maxLines=2,overflow=TextOverflow.Ellipsis)}
}

@Composable
fun ArtworkCredits(detail:LibraryExtras?){
    detail?.artworkCredit?.let{Text("Artwork: $it",style=MaterialTheme.typography.bodySmall)}
    detail?.artworkSourceUrl?.let{SourceLink("Artwork source",it)}
}

@Composable
fun ArtistPage(name:String,tracks:List<Track>,profile:ArtistProfile?,store:MusicStore?,ready:Boolean,ui:ListeningToolsUi,
    send:(String,Bundle)->Unit,play:(List<Track>,Int,Boolean)->Unit,details:(Track)->Unit,addToPlaylist:(Track)->Unit,album:(Track)->Unit,addCollectionToPlaylist:(List<Track>)->Unit,
    editTags:((Track)->Unit)?=null,discovery:OnlineDiscovery?=null,libraryArtists:Collection<String> = emptyList(),soulseekSearch:((String)->Unit)?=null,
    previewing:PreviewShown?=null){
    val online=discovery?.takeIf{it.enabled}
    val scope=rememberCoroutineScope()
    var shown by remember(name){mutableStateOf<DiscoveryShown?>(null)}
    var lookupBusy by remember(name){mutableStateOf(false)}
    var lookupError by remember(name){mutableStateOf("")}
    var choosing by remember(name){mutableStateOf(false)}
    fun lookup(block:suspend()->DiscoveryShown){
        if(lookupBusy)return
        lookupBusy=true;lookupError=""
        scope.launch{try{shown=block()}catch(e:CancellationException){throw e}catch(e:Exception){lookupError=e.message?:YouTubeMusicClient.UNAVAILABLE}finally{lookupBusy=false}}
    }
    LaunchedEffect(name,online){
        if(online==null)return@LaunchedEffect
        val saved=try{online.saved(name)}catch(e:CancellationException){throw e}catch(_:Exception){null}
        shown=saved
        if(saved?.saved==null)lookup{online.refresh(name)}
    }
    if(choosing&&online!=null)WrongArtistDialog(name,online,{choosing=false}){picked->choosing=false;lookup{online.choose(name,picked)}}
    var editingNote by rememberSaveable(name){mutableStateOf(false)}
    var note by rememberSaveable(name){mutableStateOf("")}
    var photoTarget by rememberSaveable{mutableStateOf<String?>(null)}
    var clear by rememberSaveable(name){mutableStateOf(false)}
    val photo=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        val target=photoTarget;photoTarget=null
        if(uri!=null&&target!=null)send(PlaybackService.ARTIST_PHOTO,Bundle().apply{putString("name",target);putString("uri",uri.toString())})
    }
    val albums=remember(tracks){tracks.groupBy{(it.tags.album.orEmpty()) to (it.tags.albumArtist?:it.tags.artists.joinToString(", "))}}
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        item{CoverArt(profile?.imagePath,name,Modifier.fillMaxWidth().height(180.dp));MarqueeText(name,Modifier.padding(top=12.dp),style=MaterialTheme.typography.headlineMedium)
            profile?.description?.takeIf{it.isNotBlank()}?.let{Text(it,color=MaterialTheme.colorScheme.onSurfaceVariant)}
            Text(countLabel(tracks.size, "song") + " · " + countLabel(albums.size, "album"),style=MaterialTheme.typography.bodyMedium)
        }
        item{PlayerActions(){Button(enabled=ready&&tracks.isNotEmpty(),onClick={play(tracks,0,false)}){Icon(PlayerGlyph.Play,null);Spacer(Modifier.width(6.dp));Text("Play artist")}
            FilledTonalButton(enabled=ready&&tracks.isNotEmpty(),onClick={play(tracks,0,true)}){Icon(PlayerGlyph.Shuffle,null);Spacer(Modifier.width(6.dp));Text("Shuffle")}}
        }
        item{Text("About ${profile?.name?:name}",style=MaterialTheme.typography.titleLarge)
            Text(profile?.biography?.takeIf{it.isNotBlank()}?:"No saved biography. Find an artist match or add your own note.")
            if(profile!=null){Text("Saved for offline use · ${java.time.Instant.ofEpochMilli(profile.savedAtMs).atZone(java.time.ZoneId.systemDefault()).toLocalDate()}",style=MaterialTheme.typography.labelSmall)
                profile.biographyLicense?.let{Text(it,style=MaterialTheme.typography.bodySmall)}
                if(profile.biographyLicense?.contains("CC BY-SA")==true)SourceLink("CC BY-SA 4.0 license","https://creativecommons.org/licenses/by-sa/4.0/")
                profile.biographyUrl?.let{SourceLink("Biography source & contributors",it)}
                profile.identityUrl?.let{SourceLink("Selected ${profile.providerName} match",it)}
                profile.imageCredit?.let{Text("Image: $it",style=MaterialTheme.typography.bodySmall)}
                profile.imageLicense?.let{Text(it,style=MaterialTheme.typography.bodySmall)}
                profile.imageSourceUrl?.let{SourceLink("Image source & license",it)}
            }
            PlayerActions(){
                OutlinedButton(enabled=ready&&store!=null,onClick={ui.resetLookup();ui.artistTarget=name}){Text(if(profile?.identityUrl==null)"Find artist" else "Change / refresh match")}
                TextButton(enabled=ready,onClick={note=profile?.biography.orEmpty();editingNote=true}){Text("Edit note")}
                TextButton(enabled=ready,onClick={photoTarget=name;photo.launch(arrayOf("image/*"))}){Text("Choose photo")}
                if(profile!=null)TextButton(enabled=ready,onClick={clear=true}){Text("Remove match")}
            }
            Text("Online searches run only when you request them. Saving a match does not edit your music tags.",style=MaterialTheme.typography.bodySmall)
        }
        if(online!=null)item(key="discovery"){DiscoverySection(name,tracks,libraryArtists,online,shown,lookupBusy,lookupError,soulseekSearch,
            refresh={lookup{online.refresh(name)}},wrongArtist={choosing=true},previewing=previewing,send=send)}
        item{HorizontalDivider();Text("Albums",style=MaterialTheme.typography.titleLarge)}
        items(albums.entries.toList(),key={it.key.toString()}){entry->val first=entry.value.first()
            CollectionRow(first.tags.album ?: "Unknown album", store?.artwork(first.id), entry.value.size, "Album", ready,
                open={album(first)}, play={play(entry.value,0,false)}, shuffle={play(entry.value,0,true)},
                addToPlaylist={addCollectionToPlaylist(entry.value)}, extraActions=listOf("Find cover" to {ui.resetLookup();ui.coverTargets=entry.value}))
        }
        item{Text("Songs",style=MaterialTheme.typography.titleLarge)}
        items(tracks,key={it.id.value.toString()}){track->
            val menu=remember(track.id){mutableStateOf(false)}
            ListItem(modifier=Modifier.combinedClickable(enabled=ready,onClick={if(track.availability==Availability.AVAILABLE)play(tracks,tracks.indexOf(track),false)},onLongClickLabel="Song options",onLongClick={menu.value=true}),
            leadingContent={CoverArt(store?.artwork(track.id),track.tags.title,Modifier.size(48.dp),contentScale=ContentScale.Crop)},headlineContent={MarqueeText(track.tags.title)},
            supportingContent={MarqueeText(track.tags.album.orEmpty())},trailingContent={TrackMenu(track,ready,send,{addToPlaylist(track)},{details(track)},menu,editTags?.let{{it(track)}})})}
    }
    if(editingNote)AlertDialog(onDismissRequest={editingNote=false},title={Text("Artist note")},text={OutlinedTextField(note,{note=it.take(6000)},modifier=Modifier.fillMaxWidth().heightIn(min=160.dp,max=340.dp),label={Text("About this artist")})},
        confirmButton={TextButton(enabled=ready,onClick={send(PlaybackService.ARTIST_NOTE,Bundle().apply{putString("name",name);putString("text",note)});editingNote=false}){Text("Save")}},dismissButton={TextButton(onClick={editingNote=false}){Text("Cancel")}})
    if(clear)AlertDialog(onDismissRequest={clear=false},title={Text("Remove saved artist match?")},text={Text("The cached biography and chosen artist photo will be removed. Your songs and album covers stay.")},
        confirmButton={TextButton(enabled=ready,onClick={send(PlaybackService.ARTIST_CLEAR,Bundle().apply{putString("name",name)});clear=false}){Text("Remove")}},dismissButton={TextButton(onClick={clear=false}){Text("Cancel")}})
}

@Composable
fun ArtistLookupDialogs(ui:ListeningToolsUi,store:MusicStore?,ready:Boolean,send:(String,Bundle)->Unit){
    val target=ui.artistTarget
    if(target!=null){
        var query by rememberSaveable(target){mutableStateOf(target)}
        var wikipedia by rememberSaveable(target){mutableStateOf(false)}
        fun close(){ui.artistTarget=null;ui.resetLookup()}
        val review=ui.artistReview
        AlertDialog(onDismissRequest={close()},title={Text(if(review==null)"Find an artist" else "Review artist match")},text={Column(Modifier.heightIn(max=460.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(review==null){
                PlayerActions(){
                    FilterChip(!wikipedia,{wikipedia=false;ui.resetLookup()},enabled=!ui.lookupBusy,label={Text("MusicBrainz")})
                    FilterChip(wikipedia,{wikipedia=true;ui.resetLookup()},enabled=!ui.lookupBusy,label={Text("Wikipedia")})
                }
                OutlinedTextField(query,{query=it.take(300)},enabled=!ui.lookupBusy,label={Text("Artist name")},singleLine=true)
                Button(enabled=!ui.lookupBusy&&store!=null&&query.isNotBlank(),onClick={ui.artists=emptyList();ui.lookup{ui.artistReview=null;ui.artists=store!!.artistLookup.searchArtists(query,wikipedia)}}){Text(if(wikipedia)"Search Wikipedia" else "Search MusicBrainz")}
                Text(if(wikipedia)"Searches English Wikipedia directly. Review the article to make sure it is your artist. Credited Commons photos are included when available."
                    else "Sends this query to MusicBrainz. A selected match can then load a linked Wikipedia biography and credited Commons image.",style=MaterialTheme.typography.bodySmall)
                ui.artists.forEach{candidate->OutlinedCard(onClick={if(!ui.lookupBusy&&store!=null)ui.lookup{ui.artistReview=store.artistLookup.previewArtist(candidate.id)}}){Column(Modifier.fillMaxWidth().padding(12.dp)){
                    Text(candidate.name,style=MaterialTheme.typography.titleMedium);Text(candidate.description.ifBlank{"No distinguishing details"})
                }}}
                if(ui.artists.isEmpty()&&!ui.lookupBusy&&ui.lookupError.isBlank())Text("Search to see possible matches. Nothing is saved automatically.")
            }else{
                review.image?.let{CoverArt(it,review.profile.name,Modifier.fillMaxWidth().height(170.dp))}
                Text(review.profile.name,style=MaterialTheme.typography.titleLarge);Text(review.profile.description)
                Text(review.profile.biography.ifBlank{"No linked English biography is available for this artist."})
                review.profile.biographyLicense?.let{Text(it,style=MaterialTheme.typography.bodySmall)}
                if(review.profile.biographyLicense?.contains("CC BY-SA")==true)SourceLink("CC BY-SA 4.0 license","https://creativecommons.org/licenses/by-sa/4.0/")
                review.profile.biographyUrl?.let{SourceLink("Biography source",it)}
                review.profile.identityUrl?.let{SourceLink("${review.profile.providerName} identity",it)}
                review.profile.imageCredit?.let{Text("Image credit: $it",style=MaterialTheme.typography.bodySmall)}
                review.profile.imageLicense?.let{Text(it,style=MaterialTheme.typography.bodySmall)}
                review.profile.imageSourceUrl?.let{SourceLink("Image source & license",it)}
                TextButton(enabled=!ui.lookupBusy,onClick={ui.artistReview=null}){Text("Choose a different match")}
            }
            if(ui.lookupBusy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(ui.lookupError.isNotBlank())Text(ui.lookupError,color=MaterialTheme.colorScheme.error)
        }},confirmButton={if(review!=null)TextButton(enabled=ready&&!ui.lookupBusy,onClick={send(PlaybackService.ARTIST_SAVE,Bundle().apply{putString("name",target);putString("receipt",review.receipt)});close()}){Text("Save for offline use")}},
            dismissButton={TextButton(onClick={close()}){Text("Cancel")}})
    }
    val coverTracks=ui.coverTargets
    if(coverTracks!=null){
        val first=coverTracks.firstOrNull()?:return
        var artist by rememberSaveable(first.id.value.toString()){mutableStateOf(first.tags.albumArtist?:first.tags.artists.joinToString(", "))}
        var album by rememberSaveable(first.id.value.toString()){mutableStateOf(first.tags.album.orEmpty())}
        fun close(){ui.coverTargets=null;ui.resetLookup()}
        val review=ui.coverReview
        AlertDialog(onDismissRequest={close()},title={Text(if(review==null)"Find album artwork" else "Review album cover")},text={Column(Modifier.heightIn(max=460.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(review==null){
                OutlinedTextField(artist,{artist=it.take(300)},label={Text("Artist")},singleLine=true)
                OutlinedTextField(album,{album=it.take(300)},label={Text("Album")},singleLine=true)
                Button(enabled=store!=null&&!ui.lookupBusy&&artist.isNotBlank()&&album.isNotBlank(),onClick={ui.lookup{ui.releases=store!!.artistLookup.searchCovers(artist,album)}}){Text("Search releases")}
                Text("Searches MusicBrainz. Choose a release to preview a front cover from Cover Art Archive.",style=MaterialTheme.typography.bodySmall)
                ui.releases.forEach{release->OutlinedCard(onClick={if(!ui.lookupBusy&&store!=null)ui.lookup{ui.coverReview=store.artistLookup.previewCover(release.id)}}){Column(Modifier.fillMaxWidth().padding(12.dp)){
                    Text(release.title,style=MaterialTheme.typography.titleMedium);Text(release.artist);Text(listOf(release.date,release.country,release.edition).filter{it.isNotBlank()}.joinToString(" · "))
                }}}
                if(ui.releases.isEmpty()&&!ui.lookupBusy)Text("Search to see releases. Some editions may have no available cover.")
            }else{
                CoverArt(review.image,review.release.title,Modifier.fillMaxWidth().height(210.dp))
                Text(review.release.title,style=MaterialTheme.typography.titleLarge);Text(listOf(review.release.artist,review.release.date,review.release.country,review.release.edition).filter{it.isNotBlank()}.joinToString(" · "))
                Text(review.credit,style=MaterialTheme.typography.bodySmall);SourceLink("Release & cover source",review.sourceUrl)
                Text("Use this cover for ${coverTracks.size} songs in the app. Music files stay unchanged.")
                TextButton(onClick={ui.coverReview=null}){Text("Choose another release")}
            }
            if(ui.lookupBusy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(ui.lookupError.isNotBlank())Text(ui.lookupError,color=MaterialTheme.colorScheme.error)
        }},confirmButton={if(review!=null)TextButton(enabled=ready&&!ui.lookupBusy,onClick={send(PlaybackService.COVER_SAVE,Bundle().apply{putString("receipt",review.receipt);putStringArrayList("ids",ArrayList(coverTracks.map{it.id.value.toString()}))});close()}){Text("Use cover in app")}},
            dismissButton={TextButton(onClick={close()}){Text("Cancel")}})
    }
}

internal fun youTubeArtist(id:String)="https://music.youtube.com/channel/$id"
internal fun youTubeAlbum(id:String)="https://music.youtube.com/browse/$id"
internal fun youTubeSong(id:String)="https://music.youtube.com/watch?v=$id"

@Composable
internal fun DiscoveryPhoto(discovery:OnlineDiscovery,url:String?,name:String,modifier:Modifier){
    val path by produceState<String?>(null,url){value=discovery.photo(url)}
    CoverArt(path,name,modifier,contentScale=ContentScale.Crop)
}

/** A preview button's state: [toggle] starts the preview, or closes it while [playing]. */
internal class PreviewButton(val playing:Boolean,val busy:Boolean,val label:String?,val toggle:()->Unit)

/** Starts and closes previews for one page's rows; [key] tells the rows apart while one is starting. */
internal class PreviewControl(private val scope:CoroutineScope,private val send:(String,Bundle)->Unit){
    var busy by mutableStateOf<String?>(null)
    var error by mutableStateOf("")
    /** Null in the public build, so no preview button is ever drawn there. */
    fun button(key:String,playing:Boolean,label:String?,start:suspend()->PreviewStream):PreviewButton?=if(!YouTubePreviews.AVAILABLE)null else PreviewButton(playing,busy==key,label){
        if(playing)send(PlaybackService.PREVIEW_STOP,Bundle())
        else if(busy==null){busy=key;error=""
            scope.launch{try{send(PlaybackService.PREVIEW_START,start().bundle())}
                catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:YouTubeMusicClient.UNAVAILABLE}finally{busy=null}}}
    }
}

/** One suggestion: [mark] says "In your library", "New to you" or why it is suggested. [preview] exists only in the personal build. */
@Composable
internal fun DiscoveryRow(title:String,mark:String,url:String,soulseek:(()->Unit)?,preview:PreviewButton?=null,more:List<Pair<String,()->Unit>> = emptyList(),
    leading:(@Composable ()->Unit)?=null,onClick:(()->Unit)?=null){
    val handler=LocalUriHandler.current
    var open by remember(url){mutableStateOf(false)}
    ListItem(modifier=if(onClick!=null)Modifier.clickable(onClick=onClick) else Modifier,leadingContent=leading,
        headlineContent={MarqueeText(title)},supportingContent={Text(preview?.label?.takeIf{preview.playing}?:mark)},trailingContent={Row(verticalAlignment=Alignment.CenterVertically){
        if(preview!=null)IconButton(enabled=!preview.busy,onClick=preview.toggle){
            if(preview.busy)CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)
            else Icon(if(preview.playing)PlayerGlyph.Close else PlayerGlyph.Play,if(preview.playing)"Close 30-second preview of $title" else "Play 30-second preview of $title")
        }
        Box{
            IconButton(onClick={open=true}){Icon(PlayerGlyph.More,"Options for $title")}
            DropdownMenu(expanded=open,onDismissRequest={open=false}){
                DropdownMenuItem(text={Text("Open in YouTube Music")},onClick={open=false;runCatching{handler.openUri(url)}})
                if(soulseek!=null)DropdownMenuItem(text={Text("Search on Soulseek")},onClick={open=false;soulseek()})
                more.forEach{(label,action)->DropdownMenuItem(text={Text(label)},onClick={open=false;action()})}
            }
        }
    }})
}

@Composable
private fun DiscoverySection(name:String,tracks:List<Track>,libraryArtists:Collection<String>,discovery:OnlineDiscovery,shown:DiscoveryShown?,
    busy:Boolean,error:String,soulseekSearch:((String)->Unit)?,refresh:()->Unit,wrongArtist:()->Unit,previewing:PreviewShown?,send:(String,Bundle)->Unit){
    val handler=LocalUriHandler.current
    val scope=rememberCoroutineScope()
    val previews=remember(name){PreviewControl(scope,send)}
    // Album track lists are looked up when asked for and kept only while this page is open.
    val albumTracks=remember(name){mutableStateMapOf<String,List<OnlineSong>>()}
    var albumBusy by remember(name){mutableStateOf<String?>(null)}
    fun previewButton(song:OnlineSong)=previews.button(song.id,previewing?.videoId==song.id,previewing?.label){discovery.preview(song,shown?.match?.name?:name)}
    fun showTracks(id:String){
        if(albumBusy!=null)return
        albumBusy=id;previews.error=""
        scope.launch{try{albumTracks[id]=discovery.albumTracks(id)}catch(e:CancellationException){throw e}catch(e:Exception){previews.error=e.message?:YouTubeMusicClient.UNAVAILABLE}finally{albumBusy=null}}
    }
    val page=shown?.saved?.page
    val view=remember(page,tracks,libraryArtists){page?.let{DiscoveryMatch.view(it,libraryArtists,tracks.mapNotNull{t->t.tags.album},tracks.map{t->t.tags.title})}}
    Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
        HorizontalDivider();Text("From YouTube Music",style=MaterialTheme.typography.titleLarge)
        shown?.match?.let{match->Row(verticalAlignment=Alignment.CenterVertically){
            DiscoveryPhoto(discovery,match.photoUrl,match.name,Modifier.size(56.dp));Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)){Text(match.name,style=MaterialTheme.typography.titleMedium)
                Text(if(match.chosen)"Chosen by you" else "Matched by name",style=MaterialTheme.typography.labelSmall)}
        }}
        PlayerActions(){
            OutlinedButton(enabled=!busy,onClick=wrongArtist){Text("Wrong artist?")}
            TextButton(enabled=!busy,onClick=refresh){Text("Refresh")}
            shown?.match?.let{match->TextButton(onClick={runCatching{handler.openUri(youTubeArtist(match.channelId))}}){Text("Open in YouTube Music")}}
        }
        shown?.saved?.let{Text("Saved for offline use · ${java.time.Instant.ofEpochMilli(it.fetchedAtMs).atZone(java.time.ZoneId.systemDefault()).toLocalDate()}",style=MaterialTheme.typography.labelSmall)}
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        if(previews.error.isNotBlank())Text(previews.error,color=MaterialTheme.colorScheme.error)
        if(view!=null){
            Text("Similar artists",style=MaterialTheme.typography.titleMedium)
            if(view.similar.isEmpty())Text("YouTube Music lists no similar artists.")
            view.similar.forEach{s->DiscoveryRow(s.artist.name,if(s.inLibrary)"In your library" else "New to you",youTubeArtist(s.artist.id),soulseekSearch?.let{{it(s.artist.name)}})}
            Text("Albums you don't have",style=MaterialTheme.typography.titleMedium)
            if(view.missingReleases.isEmpty())Text("You have every album and EP listed.")
            view.missingReleases.forEach{r->DiscoveryRow(r.title,listOfNotNull(if(r.kind==ReleaseKind.EP)"EP" else "Album",r.year,"New to you").joinToString(" · "),
                youTubeAlbum(r.id),soulseekSearch?.let{{it("$name ${r.title}")}},more=if(YouTubePreviews.AVAILABLE&&r.id !in albumTracks)listOf("Show tracks to preview" to {showTracks(r.id)}) else emptyList())
                if(albumBusy==r.id)LinearProgressIndicator(Modifier.fillMaxWidth())
                albumTracks[r.id]?.let{list->Column(Modifier.padding(start=16.dp)){
                    if(list.isEmpty())Text("YouTube Music lists no playable tracks for this album.",style=MaterialTheme.typography.bodySmall)
                    list.forEach{song->DiscoveryRow(song.title,r.title,youTubeSong(song.id),null,previewButton(song))}
                }}}
            Text("Top songs you don't have",style=MaterialTheme.typography.titleMedium)
            if(view.missingSongs.isEmpty())Text("You have all of the top songs listed.")
            view.missingSongs.forEach{song->DiscoveryRow(song.title,listOfNotNull(song.album,"New to you").joinToString(" · "),
                youTubeSong(song.id),soulseekSearch?.let{{it("$name ${song.title}")}},previewButton(song))}
        }
    }
}

@Composable
private fun WrongArtistDialog(name:String,discovery:OnlineDiscovery,close:()->Unit,choose:(OnlineArtist)->Unit){
    val scope=rememberCoroutineScope()
    var query by rememberSaveable(name){mutableStateOf(name)}
    var results by remember{mutableStateOf<List<OnlineArtist>?>(null)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    fun search(){
        busy=true;error=""
        scope.launch{try{results=discovery.search(query)}catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:YouTubeMusicClient.UNAVAILABLE}finally{busy=false}}
    }
    LaunchedEffect(Unit){search()}
    AlertDialog(onDismissRequest=close,title={Text("Choose the right artist")},text={Column(Modifier.heightIn(max=460.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
        OutlinedTextField(query,{query=it.take(300)},enabled=!busy,label={Text("Artist name")},singleLine=true)
        Button(enabled=!busy&&query.isNotBlank(),onClick={search()}){Text("Search YouTube Music")}
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        if(results?.isEmpty()==true)Text("No artists found. Try another spelling.")
        results.orEmpty().forEach{artist->OutlinedCard(onClick={choose(artist)}){Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically){
            DiscoveryPhoto(discovery,artist.photoUrl,artist.name,Modifier.size(48.dp));Spacer(Modifier.width(12.dp))
            Text(artist.name,style=MaterialTheme.typography.titleMedium)
        }}}
        Text("Your choice is kept for this artist, and included in backups.",style=MaterialTheme.typography.bodySmall)
    }},confirmButton={},dismissButton={TextButton(onClick=close){Text("Cancel")}})
}
