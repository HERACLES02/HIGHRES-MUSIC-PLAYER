package com.localmusic.data

import com.localmusic.core.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.zip.ZipInputStream
import kotlinx.serialization.json.*

fun backupArchiveChecks() {
    var count=0
    fun verify(ok:Boolean,label:String){count++;check(ok){"Backup archive: $label"}}
    fun rejects(label:String,action:()->Unit){var rejected=false;try{action()}catch(_:Exception){rejected=true};verify(rejected,label)}
    val legacyPreferences = """{"version":1,"appearance":"System","autoScan":false,"homeGrid":true}"""
    verify(PreferenceCodec.decode(legacyPreferences).accent==ThemeAccent.SAGE,"older preferences retain the original Sage accent")
    for(accent in ThemeAccent.entries){
        val preference=BackupPreferences(appearance="AMOLED",autoScan=true,homeGrid=false,accent=accent)
        verify(PreferenceCodec.decode(PreferenceCodec.encode(preference))==preference,"accent and existing appearance choices survive persistence: $accent")
    }
    var invalidAccent=false
    try{PreferenceCodec.decode(legacyPreferences.dropLast(1)+",\"accent\":\"UNKNOWN\"}")}catch(_:IllegalArgumentException){invalidAccent=true}
    verify(invalidAccent,"invalid accent cannot silently alter restored appearance")
    PreferenceCodec.decode(legacyPreferences).let{verify(it.cyberAccent==CyberAccent.NEON_STATIC&&it.appearance=="System"&&it.accent==ThemeAccent.SAGE,"older preferences get Neon Static with appearance and accent unchanged")}
    for(cyber in CyberAccent.entries){
        val preference=BackupPreferences(appearance="Cyberpunk",accent=ThemeAccent.OCEAN,cyberAccent=cyber)
        verify(PreferenceCodec.decode(PreferenceCodec.encode(preference))==preference,"Cyberpunk keeps both accents through persistence: $cyber")
    }
    val bothAccents=BackupPreferences(appearance="Dark",accent=ThemeAccent.ROSE,cyberAccent=CyberAccent.HAZARD)
    PreferenceCodec.mergeRestore(BackupPreferences(appearance="Cyberpunk",accent=ThemeAccent.AMBER,cyberAccent=CyberAccent.NIGHT_RIDE),bothAccents).let{
        verify(it.appearance=="Dark"&&it.accent==ThemeAccent.ROSE&&it.cyberAccent==CyberAccent.HAZARD,"restore merge takes the backup's normal and Cyberpunk accents independently")}
    rejects("unknown Cyberpunk accent rejected"){PreferenceCodec.decode(legacyPreferences.dropLast(1)+",\"cyberAccent\":\"UNKNOWN\"}")}
    rejects("non-text Cyberpunk accent rejected"){PreferenceCodec.decode(legacyPreferences.dropLast(1)+",\"cyberAccent\":1}")}
    BackupArchive.validate(AppBackup(preferences=BackupPreferences(appearance="Cyberpunk")))
    rejects("backup validation still rejects an unknown appearance"){BackupArchive.validate(AppBackup(preferences=BackupPreferences(appearance="Neon")))}
    fun encodedArtwork(text: String) = Json.parseToJsonElement(PreferenceCodec.encode(PreferenceCodec.decode(text))).jsonObject["artworkSize"]?.jsonPrimitive?.content
    verify(encodedArtwork(legacyPreferences) == "Large", "legacy settings default to large artwork")
    val compactPreferences = legacyPreferences.dropLast(1) + ",\"artworkSize\":\"Compact\"}"
    verify(encodedArtwork(compactPreferences) == "Compact", "artwork size survives preference round-trip")
    rejects("invalid artwork size rejected") { PreferenceCodec.decode(legacyPreferences.dropLast(1) + ",\"artworkSize\":\"huge\"}") }
    val id=TrackId(UUID(0,101));val pid=PlaylistId(UUID(0,102));val lyricId=UUID(0,103)
    val track=Track(id,MusicTags("বাংলা",listOf("Artist")),AudioProperties(100000,"audio/flac",96000,2,24),
        listOf(TrackSource("content://media/external/audio/media/101",SourceKind.MEDIA_STORE,ContentStamp(1024,2))),Availability.AVAILABLE,1,true)
    val entries=(0..1).map{PlaylistEntry(EntryId.new(),pid,id,it.toLong())}
    val q=ListeningQueue().apply{start(listOf(id,id),1,origin="Playlist · Mix");updatePosition(23000)}
    val backup=AppBackup(listOf(track),listOf(BackupPlaylist(Playlist(pid,"Mix"),entries)),
        listOf(SavedLyrics(lyricId,id,"[00:01]বাংলা",LyricsOrigin.USER_SELECTED,250)),mapOf(id to lyricId),
        mapOf(id to LibraryExtras(tagFields=mapOf("TITLE" to "App title"),lyricsAdjustmentMs=250)),
        listOf(ResumeRow(id.value.toString(),23000,false,4)),session=q.snapshot(),preferences=BackupPreferences("AMOLED",false,false))
    fun encode(b:BackupBundle)=ByteArrayOutputStream().also{BackupArchive.write(b,it)}.toByteArray()
    val bytes=encode(BackupBundle(backup))
    verify(BackupArchive.read(ByteArrayInputStream(bytes)).state==backup,"Unicode, identities, duplicate order, lyrics, preferences and session round-trip")
    verify(BackupArchive.read(ByteArrayInputStream(encode(BackupBundle(AppBackup())))).state==AppBackup(),"empty archive round-trip")
    val art=byteArrayOf(1,3,5,7);val name="art/${BackupArchive.sha(art)}.img"
    val withArt=backup.copy(extras=mapOf(id to LibraryExtras(artworkOverride=name)))
    val decodedArt=BackupArchive.read(encode(BackupBundle(withArt,mapOf(name to art))).inputStream())
    verify(decodedArt.state==withArt&&decodedArt.assets.getValue(name).contentEquals(art),"portable chosen artwork round-trip")
    rejects("missing chosen artwork rejected"){encode(BackupBundle(withArt))}
    rejects("unreferenced artwork rejected"){encode(BackupBundle(backup,mapOf(name to art)))}
    rejects("truncated central directory rejected"){BackupArchive.read(bytes.copyOf(bytes.size-22).inputStream())}
    val contents=linkedMapOf<String,ByteArray>()
    ZipInputStream(bytes.inputStream()).use{zip->while(true){val e=zip.nextEntry?:break;contents[e.name]=zip.readBytes();zip.closeEntry()}}
    val changed=ByteArrayOutputStream().also{out->ZipOutputStream(out).use{zip->contents.forEach{(key,value)->
        zip.putNextEntry(ZipEntry(key));zip.write(if(key=="data.json") value+byteArrayOf(32) else value);zip.closeEntry()
    }}}.toByteArray()
    rejects("metadata checksum detects valid ZIP tampering"){BackupArchive.read(changed.inputStream())}
    rejects("truncated archive rejected"){BackupArchive.read(ByteArrayInputStream(bytes.copyOf(bytes.size/2)))}
    rejects("binary input rejected"){BackupArchive.read(ByteArrayInputStream(byteArrayOf(1,2,3)))}
    fun raw(name:String)=ByteArrayOutputStream().also{out->ZipOutputStream(out).use{it.putNextEntry(ZipEntry(name));it.write(byteArrayOf(1));it.closeEntry()}}.toByteArray()
    rejects("path traversal rejected"){BackupArchive.read(ByteArrayInputStream(raw("../data.json")))}
    rejects("unknown archive entry rejected"){BackupArchive.read(ByteArrayInputStream(raw("unexpected.bin")))}
    rejects("duplicate track identities rejected"){encode(BackupBundle(backup.copy(tracks=listOf(track,track))))}
    rejects("dangling lyric selection rejected"){encode(BackupBundle(backup.copy(selections=mapOf(id to UUID.randomUUID()))))}
    rejects("duplicate occurrence IDs rejected"){encode(BackupBundle(backup.copy(playlists=listOf(BackupPlaylist(Playlist(pid,"Mix"),listOf(entries[0],entries[0]))))))}
    rejects("artwork absolute path rejected"){encode(BackupBundle(backup.copy(extras=mapOf(id to LibraryExtras(artworkOverride="/private/arbitrary.jpg")))))}
    rejects("oversized asset rejected"){encode(BackupBundle(backup,mapOf("art/${"a".repeat(64)}.img" to ByteArray(BackupArchive.MAX_ASSET+1))))}
    rejects("invalid preference rejected"){encode(BackupBundle(backup.copy(preferences=BackupPreferences("unrecognized"))))}
    val oldData=Json.parseToJsonElement(contents.getValue("data.json").toString(Charsets.UTF_8)).jsonObject.toMutableMap()
    oldData["version"]=JsonPrimitive(1)
    oldData["preferences"]=JsonObject(oldData.getValue("preferences").jsonObject.filterKeys{it in setOf("appearance","autoScan","homeGrid")})
    val legacyData=JsonObject(oldData).toString().toByteArray()
    val legacyManifest=buildJsonObject{put("format","local-music-backup");put("version",1);put("entries",buildJsonArray{add(buildJsonObject{put("name","data.json");put("length",legacyData.size);put("sha256",BackupArchive.sha(legacyData))})})}.toString().toByteArray()
    val legacy=ByteArrayOutputStream().also{out->ZipOutputStream(out).use{zip->for((n,v)in mapOf("manifest.json" to legacyManifest,"data.json" to legacyData)){zip.putNextEntry(ZipEntry(n));zip.write(v);zip.closeEntry()}}}.toByteArray()
    verify(BackupArchive.read(legacy.inputStream()).state==backup.copy(version=1),"version 1 backups restore with effects off and no invented profiles")
    val v2Data = Json.parseToJsonElement(contents.getValue("data.json").toString(Charsets.UTF_8)).jsonObject.toMutableMap()
    v2Data["version"] = JsonPrimitive(2)
    val v2Bytes = JsonObject(v2Data).toString().toByteArray()
    val v2Manifest = buildJsonObject{put("format","local-music-backup");put("version",2);put("entries",buildJsonArray{add(buildJsonObject{put("name","data.json");put("length",v2Bytes.size);put("sha256",BackupArchive.sha(v2Bytes))})})}.toString().toByteArray()
    val v2Zip = ByteArrayOutputStream().also{out->ZipOutputStream(out).use{zip->for((n,v)in mapOf("manifest.json" to v2Manifest,"data.json" to v2Bytes)){zip.putNextEntry(ZipEntry(n));zip.write(v);zip.closeEntry()}}}.toByteArray()
    verify(BackupArchive.read(v2Zip.inputStream()).state==backup.copy(version=2),"version 2 backups restore correctly")
    val counted=backup.copy(playCounts=listOf(PlayCountRow(id.value.toString(),3,1_700_000_000_000)))
    val countedBytes=encode(BackupBundle(counted))
    verify(BackupArchive.read(countedBytes.inputStream()).state==counted,"play counts and last play time round-trip")
    val v3Data=Json.parseToJsonElement(ZipInputStream(countedBytes.inputStream()).use{zip->generateSequence{zip.nextEntry}.first{it.name=="data.json"};zip.readBytes()}.toString(Charsets.UTF_8)).jsonObject.toMutableMap()
    v3Data["version"]=JsonPrimitive(3);v3Data.remove("playCounts")
    val v3Bytes=JsonObject(v3Data).toString().toByteArray()
    val v3Manifest=buildJsonObject{put("format","local-music-backup");put("version",3);put("entries",buildJsonArray{add(buildJsonObject{put("name","data.json");put("length",v3Bytes.size);put("sha256",BackupArchive.sha(v3Bytes))})})}.toString().toByteArray()
    val v3Zip=ByteArrayOutputStream().also{out->ZipOutputStream(out).use{zip->for((n,v)in mapOf("manifest.json" to v3Manifest,"data.json" to v3Bytes)){zip.putNextEntry(ZipEntry(n));zip.write(v);zip.closeEntry()}}}.toByteArray()
    verify(BackupArchive.read(v3Zip.inputStream()).state==backup.copy(version=3),"a version 3 backup without play counts still restores")
    rejects("play count for a song outside the backup rejected"){encode(BackupBundle(backup.copy(playCounts=listOf(PlayCountRow(UUID(0,999).toString(),1,1)))))}
    rejects("duplicate play counts rejected"){encode(BackupBundle(backup.copy(playCounts=counted.playCounts+counted.playCounts)))}
    rejects("zero play count rejected"){encode(BackupBundle(backup.copy(playCounts=listOf(PlayCountRow(id.value.toString(),0,1)))))}
    val choice=DiscoveryArtistRow("mira","UCaaaaaaaaaaaaaaaaaaaaaa","Mira","https://lh3.googleusercontent.com/p=w240-h240",true,5)
    val hidden=NotInterestedRow("UCbbbbbbbbbbbbbbbbbbbbbb","Guest",6)
    val discovered=backup.copy(discoveryChoices=listOf(choice),notInterested=listOf(hidden))
    val discoveredBytes=encode(BackupBundle(discovered))
    verify(BackupArchive.read(discoveredBytes.inputStream()).state==discovered,"Wrong artist? choices and the Not interested list round-trip")
    val v4Data=Json.parseToJsonElement(ZipInputStream(discoveredBytes.inputStream()).use{zip->generateSequence{zip.nextEntry}.first{it.name=="data.json"};zip.readBytes()}.toString(Charsets.UTF_8)).jsonObject.toMutableMap()
    v4Data["version"]=JsonPrimitive(4);v4Data.remove("discoveryChoices");v4Data.remove("notInterested")
    val v4Bytes=JsonObject(v4Data).toString().toByteArray()
    val v4Manifest=buildJsonObject{put("format","local-music-backup");put("version",4);put("entries",buildJsonArray{add(buildJsonObject{put("name","data.json");put("length",v4Bytes.size);put("sha256",BackupArchive.sha(v4Bytes))})})}.toString().toByteArray()
    val v4Zip=ByteArrayOutputStream().also{out->ZipOutputStream(out).use{zip->for((n,v)in mapOf("manifest.json" to v4Manifest,"data.json" to v4Bytes)){zip.putNextEntry(ZipEntry(n));zip.write(v);zip.closeEntry()}}}.toByteArray()
    verify(BackupArchive.read(v4Zip.inputStream()).state==backup.copy(version=4),"a version 4 backup without discovery choices still restores")
    rejects("an automatic match is not a backed-up choice"){encode(BackupBundle(backup.copy(discoveryChoices=listOf(choice.copy(chosen=false)))))}
    rejects("choice with an invalid channel rejected"){encode(BackupBundle(backup.copy(discoveryChoices=listOf(choice.copy(channelId="UC../x")))))}
    rejects("choice for an unnormalized artist key rejected"){encode(BackupBundle(backup.copy(discoveryChoices=listOf(choice.copy(artistKey="Mira")))))}
    rejects("choice with a non-HTTPS photo rejected"){encode(BackupBundle(backup.copy(discoveryChoices=listOf(choice.copy(photoUrl="http://lh3.googleusercontent.com/p")))))}
    rejects("duplicate choices rejected"){encode(BackupBundle(backup.copy(discoveryChoices=listOf(choice,choice.copy(channelId=hidden.channelId)))))}
    rejects("duplicate Not interested entries rejected"){encode(BackupBundle(backup.copy(notInterested=listOf(hidden,hidden.copy(name="Again")))))}
    rejects("Not interested entry with an invalid channel rejected"){encode(BackupBundle(backup.copy(notInterested=listOf(hidden.copy(channelId="")))))}
    val artist=com.localmusic.core.ArtistProfile("00000000-0000-0000-0000-000000000005","Mira",biography="Offline biography",imagePath=name,imageCredit="Test creator",savedAtMs=123)
    val prefs=backup.preferences.copy(audio=AudioSettings(true,EqPreset("Test",-2.0),listOf(EqPreset("Saved")),ReplayGainMode.ALBUM,4),artists=mapOf("mira" to artist),widgets=WidgetSettings("Light",false),accent=ThemeAccent.OCEAN)
    val modern=backup.copy(preferences=prefs)
    verify(BackupArchive.read(encode(BackupBundle(modern,mapOf(name to art))).inputStream()).state==modern,"v2 saves effects, preset bank, widget choice and credited artist with artwork")
    val converted=checkNotNull(AudioCodec::class.java.getResourceAsStream("/eq/external-graphic.json")).bufferedReader(Charsets.UTF_8).use{AudioCodec.importPreset(it.readText()).preset}
    val independent=modern.copy(preferences=prefs.copy(artists=mapOf("mira" to artist.copy(providerId="wikipedia:123",biographyUrl="https://en.wikipedia.org/?curid=123")),
        audio=prefs.audio.copy(preset=converted,presets=listOf(converted))),
        lyrics=modern.lyrics.map{it.copy(providerId="lyrics.ovh:fixture",sourceUrl="https://api.lyrics.ovh/v1/Fixture/Title")})
    verify(BackupArchive.read(encode(BackupBundle(independent,mapOf(name to art))).inputStream()).state==independent,"v2 archive preserves converted EQ, independent Wikipedia identity and alternate lyric provenance")
    val storage=java.nio.file.Files.createTempDirectory("backup-artwork-").toFile()
    try {
        val missing=java.io.File(storage,"missing.jpg")
        val state=modern.copy(preferences=prefs.copy(artists=mapOf("mira" to artist.copy(imagePath=missing.path))))
        val captured=BackupArtwork.capture(state,storage)
        val restored=BackupArchive.read(encode(captured.bundle).inputStream())
        verify(captured.missingFiles==1,"missing artist image is explicitly reported")
        verify(restored.state==state.copy(preferences=state.preferences.copy(artists=mapOf("mira" to artist.copy(imagePath=null)))),"missing image does not lose artist text, playlist, queue, settings or other data")
        verify(state.preferences.artists.getValue("mira").imagePath==missing.path,"export does not repair live artist references")
        val reExported = BackupArtwork.capture(restored.state, storage)
        verify(reExported.missingFiles == 0 && reExported.bundle.state == restored.state, "re-export of restored archive succeeds cleanly without missing files")
        val baseForPlaylist = modern.copy(preferences = prefs.copy(artists = emptyMap()))
        val playlistArtFile = java.io.File(storage, "playlist-art.jpg").apply { writeBytes(art) }
        val withPlaylistDesc = baseForPlaylist.copy(playlists = listOf(BackupPlaylist(Playlist(pid, "Mix", playlistArtFile.path, "seeded description"), emptyList())))
        val capDesc = BackupArtwork.capture(withPlaylistDesc, storage)
        verify(capDesc.missingFiles == 0, "existing playlist artwork has 0 missing files")
        verify(capDesc.bundle.state.playlists.single().playlist.artwork == name && capDesc.bundle.state.playlists.single().playlist.description == "seeded description", "v3 preserves playlist artwork reference and description")
        verify(capDesc.bundle.assets.containsKey(name), "playlist artwork asset included in v3 bundle")
        val restoredV3 = BackupArchive.read(encode(capDesc.bundle).inputStream())
        verify(restoredV3.state.playlists.single().playlist.artwork == name && restoredV3.state.playlists.single().playlist.description == "seeded description", "v3 archive round-trips playlist artwork and description")

        // Missing playlist artwork counts in missing files warning but preserves description
        val missingPlaylistArt = java.io.File(storage, "missing-playlist-art.jpg")
        val withMissingArt = baseForPlaylist.copy(playlists = listOf(BackupPlaylist(Playlist(pid, "Mix", missingPlaylistArt.path, "seeded description"), emptyList())))
        val capMissing = BackupArtwork.capture(withMissingArt, storage)
        verify(capMissing.missingFiles == 1, "missing playlist artwork increments missingFiles count")
        verify(capMissing.bundle.state.playlists.single().playlist.artwork == null && capMissing.bundle.state.playlists.single().playlist.description == "seeded description", "missing playlist artwork omitted but description preserved")
        val both=state.copy(extras=state.extras+(id to state.extras.getValue(id).copy(artworkOverride=missing.path)))
        val absent=BackupArtwork.capture(both,storage)
        verify(absent.missingFiles==1&&absent.bundle.state.extras.getValue(id).artworkOverride==null,"missing album image is omitted and shared missing path counted once")
        BackupArchive.read(encode(absent.bundle).inputStream())
        val present=java.io.File(storage,"present.jpg").apply{writeBytes(art)}
        val available=both.copy(extras=both.extras+(id to both.extras.getValue(id).copy(artworkOverride=present.path)),
            preferences=both.preferences.copy(artists=mapOf("mira" to artist.copy(imagePath=present.path))))
        val included=BackupArtwork.capture(available,storage)
        verify(included.missingFiles==0&&included.bundle.assets.size==1&&included.bundle.assets.getValue(name).contentEquals(art),"existing shared artwork is included exactly once")
        verify(BackupArchive.read(encode(included.bundle).inputStream()).state==included.bundle.state,"included artwork still passes strict archive validation")
        fun withPath(path:String)=state.copy(preferences=state.preferences.copy(artists=mapOf("mira" to artist.copy(imagePath=path))))
        rejects("outside-storage path remains an error even when missing"){BackupArtwork.capture(withPath(java.io.File(storage.parentFile,"outside-art.jpg").path),storage)}
        rejects("unreadable directory is not treated as a missing image"){BackupArtwork.capture(withPath(storage.path),storage)}
        val large=java.io.File(storage,"large.jpg").apply{java.io.RandomAccessFile(this,"rw").use{it.setLength(BackupArchive.MAX_ASSET+1L)}}
        rejects("oversized artwork still fails"){BackupArtwork.capture(withPath(large.path),storage)}
    } finally { storage.deleteRecursively() }
    println("Backup archive checks passed: $count assertions.")
}
