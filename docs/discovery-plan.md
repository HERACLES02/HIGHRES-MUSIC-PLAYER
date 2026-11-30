# Plan: music discovery from your own taste (YouTube Music)

Decided with the user on 2026-11-29. Work one increment (ticket) at a time. After each one, report what changed, what was verified and what still needs a phone check, in plain language.

Tickets, in build order:

1. `docs/tickets/discovery-1-play-counts.md`
2. `docs/tickets/discovery-2-artist-page.md`
3. `docs/tickets/discovery-3-previews.md` (personal build only)
4. `docs/tickets/discovery-4-discover-screen.md`

## What the feature does

- **Finds new artists** similar to the ones in your library.
- **Finds what you're missing from artists you already have:** albums and EPs, plus up to 5 top songs that aren't in your library.
- **Learns your taste from your library:** the songs you own, your favorites, and how often you play them. Play counting is new; the app does not count plays today.

## Decisions

| # | Decision |
|---|---|
| Scope | New artists **and** missing albums, EPs and top songs by artists you own. |
| Taste signal | Songs owned per artist, favorites, and play counts (new). |
| What counts as a play | The song plays for half its length or 4 minutes, whichever comes first (Last.fm's rule). Skips don't count. Each new playback that passes the mark counts, including repeat-one and replays. Seeking within one playback never counts twice. |
| Play counting | Always on, stays on the phone, independent of the online switch. Shown as "Played N times" in Song details. Included in app backup. |
| Source | **YouTube Music's internal web API** (`music.youtube.com/youtubei/v1/`, the approach AsterTune uses: see `docs/astertune-1.0.8-youtube-music-and-downloads.md`). No key or account. Unofficial: it can change without notice. Not the YouTube Data API: it needs a key and has no artists, albums or related-artist data. |
| When YouTube breaks | Show a clear message ("YouTube lookups aren't working right now. Saved results are still shown."). Keep showing saved results. No fallback source for now. Deezer is the candidate if a fallback is ever needed: tested 2026-11-29, `api.deezer.com/artist/{id}/related` and `/albums` answer without a key. |
| Privacy switch | One Settings switch, **"Online discovery (YouTube Music)"**, **off by default**. It turns on every discovery lookup, and previews in the personal build. Its text says what is sent: artist names and the song or album titles you tap. Never file names, folders or listening history. While it's off, the app makes no discovery requests and the Discover entry is hidden. |
| Builds | Suggestions, missing albums and top songs go in **both** the public (GitHub main) and personal builds. **Previews** and **"Search on Soulseek"** are **personal build only**. |
| Wrong match | The artist page shows which YouTube artist was matched (name and photo). "Wrong artist?" lets you pick another, and the choice is saved. |
| Saved results | Each artist's results are kept for 7 days, with a Refresh button. They show offline. |
| Tapping a suggestion | "Open in YouTube Music" (app or browser). Personal build also has "Search on Soulseek". |
| Missing releases | Albums and EPs only. Singles and compilations are hidden. Different editions count as the same album ("OK Computer" = "OK Computer OKNOTOK (Remastered)"). |
| Top songs | Up to 5 of the artist's YouTube Music top songs that aren't in your library. |
| Previews | Personal build only. 30 seconds, then stop. Streamed with **NewPipeExtractor** through the app's single player (`PlaybackAuthority`). Your song pauses and continues from the same spot afterward. A preview never enters the queue, history or play counts. Lock screen and notification label it "Preview". EQ and USB output apply. The signal badge reads like "Preview · YouTube · lossy ~128 kbps" so it is never mistaken for a hi-res file. |
| Discover screen | In the main navigation, only while the switch is on. Updates **only** when you tap Refresh (no background requests). Uses your top 20 artists, ranked by play counts, favorites and songs owned. Suggestions are ranked by how many of those artists point to them. Decided in ticket 4: each top artist is looked up exactly as its artist page would be (up to 4 requests), and only when its saved result is missing or over 7 days old, so the first Refresh can take about 60-80 requests and another one within 7 days usually none. |
| Not interested | Hides a suggested artist for good. Undo from Settings. |
| Backup | Backed up: play counts, "Wrong artist?" choices, the "Not interested" list. Not backed up: saved 7-day results (they can be fetched again). |

## Technical choices (agreed defaults)

- **Name matching** ("do I already have this?") ignores letter case, a leading "The", and "feat." credits. Album matching also ignores edition words such as "Remastered", "Deluxe", "Expanded" and bracketed years. These rules are pure logic: put them in `player-core` with a `*Checks()` function.
- **Language and region** of YouTube results follow the phone's locale.
- **Database:** Room was at version 5 when this plan was written; ticket 1 moved it to 6 and ticket 2 to 7 (`android/player-data/src/commonMain/kotlin/com/localmusic/data/PlayerDatabase.kt`, schemas under `android/player-data/schemas`). Each schema change gets a real migration that keeps every existing song, playlist, favorite and session, a frozen schema, and a migration check in `player-data` JVM tests. A schema counts as frozen only once its hash is in `android/player-data/schema-lock.json`; `android/scripts/verify-player-data.py` (run by `android\build-player.ps1`) then fails if it changes, and checks that each new version adds only the expected tables.
- **Network rules** follow `EnrichmentClient` (`android/player-data/src/sharedMain/kotlin/com/localmusic/data/EnrichmentClient.kt`): HTTPS only, an allowlist of hosts, size limits, a cooldown when the service says it's busy, and requests only after a user action. Response parsing is tested on the JVM against saved sample responses, so a YouTube change shows up as a failing check, not a crash.
- **Personal-build gating:** the personal build is the one built with `-Psoulseek=true` (`android/player/build.gradle.kts`). Decided in ticket 3: previews reuse that property (`youtubePreviews = soulseek`). With it, Gradle adds NewPipeExtractor v0.27.1 (from JitPack, limited to the `com.github.TeamNewPipe` group in `settings.gradle.kts`), core library desugaring and `src/youtubePreviews`; without it, `src/noYoutubePreviews` supplies `YouTubePreviews.AVAILABLE = false` and nothing of NewPipe is resolved or packaged.

## Facts checked on 2026-11-29

- The player has no YouTube code yet. All YouTube work is new.
- Favorites exist per song (`FavoriteRow`, `PlayerRepository.kt`).
- An artist only has a MusicBrainz ID if the user looked them up on the artist page (`ArtistProfile.providerId`). That's why discovery searches YouTube by artist name.
- There is no global "online features" setting. Each existing lookup (lyrics, artist info, covers) has its own button.
- ListenBrainz similar-artists (`labs.api.listenbrainz.org/similar-artists/json`) answers without a key but needs MusicBrainz IDs and is not documented as a stable public API. It was not chosen.

## Not in scope

Direct USB mode, `android/native-usb`, `android/app`. Downloading from YouTube. Full-song streaming. Logging in to YouTube. Sending listening history anywhere (scrobbling). A "Most played" screen.
