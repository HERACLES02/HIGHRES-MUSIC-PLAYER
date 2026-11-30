# Discover screen: suggestions from your whole library

Discovery ticket 4 of 4. Previous: `discovery-3-previews.md`. Plan: `docs/discovery-plan.md`.

## Problem

The artist page suggests from one artist at a time. You want one screen that suggests artists from your whole taste. This goes in both builds.

## What to build

1. **Ranking rules (pure, `player-core`, with `*Checks()` written first).**
   - **Seed artists:** your top 20 library artists, scored from play counts (ticket 1), favorites and the number of songs owned. Choose the weights in the check, document them in the code, and keep them simple.
   - **Suggestions:** the similar artists of all seeds put together. Remove artists already in the library and artists on the "Not interested" list. Rank by how many seeds point to each suggestion, then by the seeds' scores.
   - Each suggestion keeps the list of your artists it came from, for the "Because you have X, Y" line.
2. **Fetching.** Reuse ticket 2's client and saved results. A seed whose results are under 7 days old isn't fetched again. Requests happen **only** when the user taps Refresh. No background work, no WorkManager job. Show progress ("Checking 7 of 20 artists") and keep partial results if some lookups fail.
3. **Screen.**
   - Where: a **Discover** entry in the main navigation, shown only while "Online discovery (YouTube Music)" is on.
   - Each suggestion shows: photo, name, "Because you have X, Y", **"Open in YouTube Music"**, **"Not interested"**, and in the personal build **"Search on Soulseek"** and the preview button from ticket 3.
   - Tapping a suggestion shows that artist's top songs and albums, from ticket 2's lookup.
4. **Undo.** Settings gets a "Not interested" list where artists can be removed again.

## Done when

- `android\scripts\test-player-core.ps1`, `android\scripts\test-player-data.ps1` and `android\build-player.ps1` pass for the public and personal builds.
- Phone check (user):
  - With the switch off, there's no Discover entry.
  - With it on, Refresh fills the screen, and no suggested artist is already in your library.
  - "Not interested" removes an artist, and it stays gone after another Refresh.
  - Undo in Settings brings it back on the next Refresh.
  - In airplane mode, the last results still show.

## Not in scope

Background refresh, notifications about new suggestions, scrobbling, a "Most played" screen.
