# Similar artists, missing albums and top songs on the artist page

Discovery ticket 2 of 4. Previous: `discovery-1-play-counts.md`. Next: `discovery-3-previews.md`. Plan: `docs/discovery-plan.md`.

## Problem

From an artist you already have, you want to find similar artists, the albums and EPs you're missing, and the songs everyone plays that you don't have. This goes in both the public and personal builds.

## What to build

1. **The switch.** Settings → **"Online discovery (YouTube Music)"**, off by default, with text saying what is sent (artist names and titles you tap; never files, folders or listening history). While it's off, nothing in this ticket makes a request and the new artist-page sections are hidden.
2. **YouTube Music client (`player-data`, `sharedMain`).** Follow `EnrichmentClient`'s rules: HTTPS, host allowlist (`music.youtube.com` for lookups; artist photos come from YouTube's image hosts `lh3.googleusercontent.com`, `yt3.googleusercontent.com` and `yt3.ggpht.com`, allowed for photo downloads only), size limits, a cooldown when the service says it's busy, phone locale for language and region. Three operations:
   - search artists by name (returns name, channel ID, photo);
   - load an artist page (top songs, albums, singles/EPs, "Fans might also like");
   - load the full album list, and the full single/EP list, when the artist page only shows the first few (EPs are often only in the full list).
   Check the current request and response shapes against AsterTune's `innertube` module before coding (see `docs/astertune-1.0.8-youtube-music-and-downloads.md`). Save trimmed real responses as test fixtures and parse them in JVM checks. When a response no longer matches, the client returns a clear "YouTube lookups aren't working right now" error, never a crash.
3. **Matching rules (pure, `player-core`, with `*Checks()` written first).**
   - Artist and song names: ignore case, a leading "The", "feat." credits.
   - Albums: also ignore edition words ("Remastered", "Deluxe", "Expanded", "Anniversary", bracketed years). Different editions count as the same album.
   - Releases: keep albums and EPs. Drop singles. (YouTube Music doesn't label compilations, so they appear among albums.)
   - Top songs: up to 5 that aren't in the library.
4. **Storage (`player-data`).** Room 6 → 7 with migration, frozen schema and JVM checks:
   - the matched YouTube artist per library artist, and whether the user chose it ("Wrong artist?");
   - saved results per artist with the time fetched (kept 7 days);
   - the "Not interested" list (used in ticket 4, created now so there is one migration).
   Add the user's "Wrong artist?" choices and the "Not interested" list to the backup. Saved results stay out of the backup.
5. **Artist page UI (`ArtistPanels.kt`).** Three sections: **Similar artists**, **Albums you don't have**, **Top songs you don't have**. Each item is marked "in your library" or "new to you".
   - The matched artist's name and photo are shown, with a **"Wrong artist?"** button that opens the search results to choose from.
   - A **Refresh** button. Saved results show offline.
   - Each item has **"Open in YouTube Music"** (opens the app or the browser).
   - Personal build only: **"Search on Soulseek"**, which hands the artist or album name to the existing Soulseek search.
   - When lookups fail: the clear message plus any saved results.

## Done when

- `android\scripts\test-player-core.ps1`, `android\scripts\test-player-data.ps1` and `android\build-player.ps1` pass for both the public build and the personal build (`-Psoulseek=true`).
- The public build has no "Search on Soulseek" button.
- Phone check (user):
  - With the switch off, the artist page looks like before.
  - Turn the switch on and open an artist you have: the three sections fill in.
  - Albums you own (any edition) aren't listed as missing.
  - "Wrong artist?" on an artist with a common name lets you pick the right one, and that choice is kept after closing the app.
  - Turn on airplane mode: saved results still show, with the "not working" message on Refresh.
  - "Open in YouTube Music" opens the right artist or album.

## Not in scope

Previews (ticket 3). The Discover screen (ticket 4). Streaming or downloading anything from YouTube. Logging in to YouTube.
