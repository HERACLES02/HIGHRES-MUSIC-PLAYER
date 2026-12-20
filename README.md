# HIGHRES Music Player

**Local Music** is a standalone Android player for your offline music library. Browse by song, album, artist, or folder, organize playlists, and tune playback with graphic or parametric EQ.

**[Download Local Music 0.14.2 Beta 1](https://github.com/HERACLES02/HIGHRES-MUSIC-PLAYER/releases/tag/v0.14.2-beta1)** · Android 11 or later

The release page includes the signed APK, its SHA-256 checksum, and backup and restore steps for anyone switching from a preview signed with a different key.

## Project guides

- [Local Music for Android](android/player/README.md) covers player features and how to build from source.
- [Flask Music Player](docs/flask-player.md) covers setup and use of the local browser player.
- [Music USB Probe](android/STAGE_A.md) covers the separate Android USB audio diagnostic.

## Local Music screenshots

| Library | Now Playing | Equalizer |
| --- | --- | --- |
| <img src="docs/screenshots/library.jpg" alt="Library with search, song sorting, and the mini-player" width="220"> | <img src="docs/screenshots/now-playing.jpg" alt="Now Playing with cover art, audio format, and playback controls" width="220"> | <img src="docs/screenshots/equalizer.jpg" alt="Equalizer response graph and preamp controls" width="220"> |

## Report a beta bug

Open [one GitHub issue per bug](https://github.com/HERACLES02/HIGHRES-MUSIC-PLAYER/issues/new). Include:

- Local Music version
- Phone model and Android version
- Steps to reproduce
- Expected behavior and actual behavior

For a playback problem, go to **Settings → Playback & support → Save playback report**. Review the report for song titles before sharing it.

## License

Copyright (C) 2026 HERACLES02

This program is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.

This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the [GNU General Public License](LICENSE) for more details.

Bundled third-party code, libraries, fonts and icons keep their own licenses; see the notice files next to them (for example `android/native-usb/notices`, `android/native-tags/notices` and `android/player/src/main/assets`).
