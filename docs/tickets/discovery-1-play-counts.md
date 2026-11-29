# Count plays on the phone

Discovery ticket 1 of 4. Next: `discovery-2-artist-page.md`. Plan: `docs/discovery-plan.md`.

## Problem

Discovery should rank your artists by what you actually listen to, not only by what you own. The app does not count plays today. Counts only become useful after weeks of listening, so this ships first.

## What to build

1. **The rule (pure, `player-core`).** A play counts once one playback of a song passes **half its length or 4 minutes, whichever comes first**. Count **listened time**, not the position: seeking forward does not earn time, and seeking back does not count the song twice within one playback. Each new playback (song start, replay, repeat-one loop) can count once. Songs with unknown duration count after 4 minutes. Write `PlayCountChecks()` first, wire it into `CoreChecks.kt` `main()`, and watch it fail for the behaviour before writing the rule.
2. **Hook it into playback.** `PlaybackAuthority` owns the queue and the timer, so it feeds the rule and records the play once. Crossfade must not double-count the outgoing or incoming song. Direct USB playback is out of scope.
3. **Store it (`player-data`).** Add a per-song play count (and the time of the last counted play) keyed by the stable song identity. Room 5 → 6 with a real migration that keeps all existing data, a frozen `6.json` schema, and a JVM migration check next to the existing ones.
4. **Back it up.** Add play counts to `BackupArchive.kt` (write and restore). An old backup without counts must still restore. Add a check in `BackupRepositoryChecks.kt`.
5. **Show it.** One line, "Played N times", in the Song details dialog (`MainActivity.kt`, the `AlertDialog` titled "Song details"). No new screens.

## Done when

- `android\scripts\test-player-core.ps1`, `android\scripts\test-player-data.ps1` and `android\build-player.ps1` pass, including the new checks and the frozen schema.
- Phone check (user), after installing over the current version:
  - Library, playlists, favorites and the paused session are all still there.
  - Play a song past the halfway mark: Song details shows "Played 1 time".
  - Skip a song after 10 seconds: its count does not change.
  - Repeat-one a short song twice through: the count goes up by 2.
  - Make a backup, then restore it: counts survive.

## Not in scope

Any network code. "Most played" lists. Direct USB mode.
