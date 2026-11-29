package com.localmusic.core

import java.text.Normalizer
import java.util.Locale

/** A YouTube Music artist: [id] is its channel ID. */
data class OnlineArtist(val id: String, val name: String, val photoUrl: String? = null)
enum class ReleaseKind { ALBUM, EP, SINGLE, OTHER }
/** [id] is the YouTube Music album browse ID. */
data class OnlineRelease(val id: String, val title: String, val kind: ReleaseKind, val year: String? = null)
/** [id] is the YouTube video ID. */
data class OnlineSong(val id: String, val title: String, val album: String? = null)
/** Everything one artist lookup returns, before it is compared with the library. */
data class DiscoveryPage(val artist: OnlineArtist, val topSongs: List<OnlineSong>, val releases: List<OnlineRelease>, val similar: List<OnlineArtist>)
data class SimilarArtist(val artist: OnlineArtist, val inLibrary: Boolean)
data class DiscoveryView(val similar: List<SimilarArtist>, val missingReleases: List<OnlineRelease>, val missingSongs: List<OnlineSong>)

/** "Do I already have this?" rules for discovery results. */
object DiscoveryMatch {
    const val TOP_SONGS = 5
    private val bracketedCredit = Regex("""\s*[(\[]\s*(feat\.?|ft\.?|featuring)\s[^)\]]*[)\]]""")
    private val trailingCredit = Regex("""\s(feat\.?|ft\.?|featuring)\s.*$""")
    private val edition = setOf("remastered", "remaster", "deluxe", "expanded", "anniversary", "edition")
    private val ordinal = Regex("""\d+(st|nd|rd|th)""")
    private val year = Regex("""(19|20)\d\d""")
    private val bracket = Regex("""[(\[{][^)\]}]*[)\]}]""")

    private fun plain(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        .replace('’', '\'').replace('‘', '\'').replace(bracketedCredit, "").replace(trailingCredit, "")
        .trim().replace(Regex("""\s+"""), " ")
    private fun withoutThe(value: String) = if (value.startsWith("the ") && value.length > 4) value.substring(4) else value

    fun artistKey(name: String) = withoutThe(plain(name))
    fun songKey(title: String) = withoutThe(plain(title))
    /** Edition words always drop out. Years drop out when bracketed or when the title names an edition, but never leave a title empty. */
    fun albumKey(title: String): String {
        val text = plain(title)
        val words = { value: String -> value.split(Regex("""[^\p{L}\p{N}']+""")).filter { it.isNotBlank() } }
        val all = words(text)
        val named = all.any { it in edition }
        val kept = words(text.replace(bracket) { it.value.replace(year, " ") })
            .filterNot { it in edition || ordinal.matches(it) }
        val shortened = if (named) kept.filterNot { year.matches(it) }.ifEmpty { kept } else kept
        return withoutThe(shortened.ifEmpty { all }.joinToString(" "))
    }
    /** Same album when the keys match, or one title extends the other (OK Computer / OK Computer OKNOTOK). One-word titles must match exactly. */
    fun sameAlbum(a: String, b: String): Boolean {
        val (short, long) = listOf(albumKey(a), albumKey(b)).sortedBy { it.length }
        return short == long || (short.contains(' ') && long.startsWith("$short "))
    }
    /** The first candidate whose name matches, otherwise YouTube's top result. */
    fun pick(name: String, candidates: List<OnlineArtist>): OnlineArtist? =
        candidates.firstOrNull { artistKey(it.name) == artistKey(name) } ?: candidates.firstOrNull()

    fun view(page: DiscoveryPage, libraryArtists: Collection<String>, ownedAlbums: Collection<String>, ownedSongs: Collection<String>): DiscoveryView {
        val artists = libraryArtists.mapTo(HashSet(), ::artistKey)
        val songs = ownedSongs.mapTo(HashSet(), ::songKey)
        val releases = mutableListOf<OnlineRelease>()
        for (release in page.releases) {
            if (release.kind != ReleaseKind.ALBUM && release.kind != ReleaseKind.EP) continue
            if (ownedAlbums.any { sameAlbum(it, release.title) } || releases.any { sameAlbum(it.title, release.title) }) continue
            releases += release
        }
        return DiscoveryView(
            page.similar.filter { it.id != page.artist.id }.distinctBy { it.id }.map { SimilarArtist(it, artistKey(it.name) in artists) },
            releases,
            page.topSongs.distinctBy { songKey(it.title) }.filter { songKey(it.title) !in songs }.take(TOP_SONGS))
    }
}
