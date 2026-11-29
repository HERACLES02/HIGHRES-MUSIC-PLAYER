package com.localmusic.core

fun discoveryChecks() {
    var count = 0
    fun verify(ok: Boolean, msg: String) { count++; check(ok) { "Discovery: $msg" } }
    fun same(a: String, b: String) = DiscoveryMatch.sameAlbum(a, b) && DiscoveryMatch.sameAlbum(b, a)

    verify(DiscoveryMatch.artistKey("The Beatles") == DiscoveryMatch.artistKey("beatles"), "a leading The is ignored")
    verify(DiscoveryMatch.artistKey("Theory of a Deadman") != DiscoveryMatch.artistKey("ory of a Deadman"), "The is only dropped as a whole word")
    verify(DiscoveryMatch.artistKey("RADIOHEAD") == DiscoveryMatch.artistKey("  Radiohead "), "case and outer spaces are ignored")
    for (credit in listOf("Mira feat. Guest", "Mira ft. Guest", "Mira featuring Guest", "Mira (feat. Guest)", "Mira [ft. Guest]"))
        verify(DiscoveryMatch.artistKey(credit) == DiscoveryMatch.artistKey("Mira"), "feat. credit ignored: $credit")
    verify(DiscoveryMatch.songKey("Creep (feat. Guest)") == DiscoveryMatch.songKey("creep"), "song feat. credit ignored")
    verify(DiscoveryMatch.songKey("Left Behind") != DiscoveryMatch.songKey("Le"), "ft inside a word is not a credit")
    verify(DiscoveryMatch.songKey("Don’t Stop") == DiscoveryMatch.songKey("Don't Stop"), "curly and straight apostrophes match")

    verify(same("OK Computer", "OK Computer OKNOTOK (Remastered)"), "the plan's OK Computer example")
    verify(same("OK Computer", "OK Computer OKNOTOK 1997 2017"), "YouTube's OKNOTOK title")
    verify(same("Abbey Road", "Abbey Road (Remastered 2009)"), "remaster year in brackets")
    verify(same("Abbey Road", "Abbey Road - Remastered 2009"), "remaster year after a dash")
    verify(same("Blackstar", "Blackstar (Deluxe Edition)"), "deluxe edition of a one-word title")
    verify(same("Kid A", "Kid A (20th Anniversary Expanded Edition)"), "anniversary expanded edition")
    verify(same("Nevermind", "Nevermind [2011]"), "bracketed year")
    verify(same("In Rainbows", "In Rainbows (Disk 2)"), "a disc of the same album")
    verify(same("The Bends", "bends"), "albums ignore a leading The")
    verify(same("1999", "1999 (Deluxe)"), "an album titled with a year keeps its year")
    verify(!same("Up", "Up All Night"), "a one-word title is not a prefix match")
    verify(!same("Live 1975", "Live 1980"), "plain years in a title still tell albums apart")
    verify(!same("Amnesiac", "Kid A"), "different albums differ")
    verify(!same("1984", "1999"), "different year titles differ")

    val page = DiscoveryPage(OnlineArtist("UC1", "Mira"),
        topSongs = listOf(OnlineSong("v1", "Creep"), OnlineSong("v2", "Owned One (feat. Guest)"), OnlineSong("v3", "Two"),
            OnlineSong("v3", "Two"), OnlineSong("v4", "Three"), OnlineSong("v5", "Four"), OnlineSong("v6", "Five"), OnlineSong("v7", "Six")),
        releases = listOf(OnlineRelease("a1", "OK Computer OKNOTOK 1997 2017", ReleaseKind.ALBUM),
            OnlineRelease("a2", "Pablo Honey", ReleaseKind.ALBUM, "1993"), OnlineRelease("a3", "Pablo Honey (Deluxe)", ReleaseKind.ALBUM),
            OnlineRelease("e1", "Drill EP", ReleaseKind.EP), OnlineRelease("s1", "Creep", ReleaseKind.SINGLE),
            OnlineRelease("o1", "Something", ReleaseKind.OTHER)),
        similar = listOf(OnlineArtist("UC2", "The Other"), OnlineArtist("UC3", "New Person"), OnlineArtist("UC1", "Mira")))
    val view = DiscoveryMatch.view(page, libraryArtists = listOf("Other", "Mira"), ownedAlbums = listOf("OK Computer"),
        ownedSongs = listOf("creep", "Owned One"))
    verify(view.missingReleases.map { it.id } == listOf("a2", "e1"), "albums and EPs kept, owned editions, singles and others dropped, editions collapsed")
    verify(view.missingSongs.map { it.id } == listOf("v3", "v4", "v5", "v6", "v7"), "up to 5 top songs not in the library, without repeats")
    verify(view.similar == listOf(SimilarArtist(OnlineArtist("UC2", "The Other"), true), SimilarArtist(OnlineArtist("UC3", "New Person"), false)),
        "similar artists keep order, are marked in your library or new, and never include the artist itself")

    val candidates = listOf(OnlineArtist("UC7", "Mira Tribute"), OnlineArtist("UC8", "The MIRA"), OnlineArtist("UC9", "Mira"))
    verify(DiscoveryMatch.pick("Mira", candidates)?.id == "UC8", "the first exact name match is chosen over the top result")
    verify(DiscoveryMatch.pick("Nobody", candidates)?.id == "UC7", "without an exact match the top result is chosen")
    verify(DiscoveryMatch.pick("Mira", emptyList()) == null, "no candidates means no match")
    println("Discovery checks passed: $count assertions.")
}
