package com.localmusic.core

fun discoverRankingChecks() {
    var count = 0
    fun verify(ok: Boolean, msg: String) { count++; check(ok) { "Discover ranking: $msg" } }
    fun song(vararg artists: String, plays: Long = 0, favorite: Boolean = false) = TasteSong(artists.toList(), plays, favorite)

    // Score = plays + 5 per favorite song + 1 per song owned.
    val seeds = DiscoverRanking.seeds(listOf(
        song("Mira", plays = 10), song("Mira"),
        song("Owl", favorite = true), song("Owl"),
        song("The Lanterns", plays = 3), song("lanterns"),
        song("Duo A", "Duo B", plays = 4),
        song(), song("  ")))
    verify(seeds == listOf(SeedArtist("Mira", 12), SeedArtist("Owl", 7), SeedArtist("Duo A", 5), SeedArtist("Duo B", 5), SeedArtist("The Lanterns", 5)),
        "weights, a song counted for each of its artists, The/case merged, blank names skipped, ties by name: $seeds")
    verify(DiscoverRanking.seeds(List(30) { song("Artist $it") }).size == DiscoverRanking.SEEDS, "at most 20 seeds")
    verify(DiscoverRanking.seeds(emptyList()).isEmpty(), "an empty library has no seeds")

    val a = OnlineArtist("UCa", "Alpha"); val b = OnlineArtist("UCb", "Beta"); val c = OnlineArtist("UCc", "Gamma")
    val owned = OnlineArtist("UCowl", "Owl"); val hidden = OnlineArtist("UChid", "Hidden"); val sameName = OnlineArtist("UCx", "The Owl")
    val suggestions = DiscoverRanking.suggest(
        listOf(SeedArtist("Mira", 12), SeedArtist("Owl", 7), SeedArtist("Lanterns", 5)),
        mapOf("Mira" to listOf(b, owned, hidden, b), "Owl" to listOf(a, b, c), "Lanterns" to listOf(a, sameName), "Nobody" to listOf(c)),
        ownChannels = setOf("UCowl"), libraryArtists = listOf("Mira", "owl", "Lanterns"), hidden = setOf("UChid"))
    verify(suggestions.map { it.artist.id } == listOf("UCb", "UCa", "UCc"),
        "ranked by seeds pointing to each (Beta 2, Alpha 2), then the seeds' scores (19 > 12); own, library and hidden artists removed: $suggestions")
    verify(suggestions[0].because == listOf("Mira", "Owl"), "Beta came from Mira and Owl, best seed first, each once")
    verify(suggestions[1].because == listOf("Owl", "Lanterns"), "Alpha came from Owl and Lanterns")
    verify(suggestions[2].because == listOf("Owl"), "results of an artist that is no seed are ignored")
    verify(DiscoverRanking.suggest(emptyList(), emptyMap(), emptySet(), emptyList(), emptySet()).isEmpty(), "no seeds, no suggestions")

    println("Discover ranking checks passed: $count")
}
