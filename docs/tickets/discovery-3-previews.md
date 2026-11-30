# 30-second previews from YouTube Music (personal build only)

Discovery ticket 3 of 4. Previous: `discovery-2-artist-page.md`. Next: `discovery-4-discover-screen.md`. Plan: `docs/discovery-plan.md`.

## Problem

Before deciding whether to look for a suggested song or album, you want to hear it inside the app. This streams audio from YouTube, so it is **personal build only** and must never be in the public build.

## What to build

1. **Build gating.** Decide, and write down in the ticket's report, how previews stay out of the public build. Options: reuse `-Psoulseek=true` (the existing personal-build property in `android/player/build.gradle.kts`) or add a separate property. NewPipeExtractor, and any preview code that needs it, must not be packaged in the public build at all.
2. **Getting the audio.** Add NewPipeExtractor (pick the current release when starting and record the version). Keep dependency checksum verification on: add the new artifacts' checksums properly, never turn verification off. Ask for one audio-only stream at a standard quality (about 128 kbps). Add the hosts the stream comes from to an allowlist the same way the other network clients do.
3. **Playing it (`PlaybackAuthority`, the only owner of the player).** Add a preview mode to the authority. Do not create a second player.
   - Pausing: the current song pauses, its position is remembered, then the preview plays.
   - Stopping: the preview stops after 30 seconds, when closed, or when the user presses play on their own music.
   - Afterwards: the song that was playing continues from the same position, paused if it was paused before.
   - A preview never enters the queue, history, play counts or the saved session. If the app is killed during a preview, it restores the user's own song, not the preview.
   - Lock screen and notification: the preview shows with "Preview" in its title.
   - Crossfade: a preview doesn't crossfade.
4. **Audio path and badge.** Previews go through the normal Normal-mode path, so EQ (`MusicAudioProcessor`) and USB routing apply. The signal badge and Audio info say something like **"Preview · YouTube · lossy ~128 kbps"**, built from the stream's real codec and bitrate. Never a hi-res or "bit-perfect" label.
5. **UI.** A play-preview button next to each song in "Top songs you don't have" and on album tracks, only in the personal build and only while the online switch is on. When the stream can't be fetched, show the same clear "YouTube isn't working right now" message.

## Done when

- `android\build-player.ps1` passes for the public build, and the public APK contains no NewPipeExtractor classes and no preview buttons (check the APK, not just the source).
- The personal build (`-Psoulseek=true`) builds and passes its checks.
- Phone check (user, personal build):
  - Preview a song while your own song is playing: yours pauses, the preview plays for 30 s, then yours continues from the same spot.
  - Close a preview early: the same happens.
  - The badge says Preview / YouTube / lossy.
  - The lock screen shows "Preview".
  - Your EQ affects the preview.
  - The play count and queue of your own songs are unchanged afterwards.
  - Kill the app during a preview, reopen it: your own song is restored, paused.

## Not in scope

Full-song playback, downloading, saving previews, Direct USB mode, the public build.
