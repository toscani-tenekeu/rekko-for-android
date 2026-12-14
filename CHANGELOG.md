# Changelog

All notable changes to Rekko for Android are listed here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions follow
[Semantic Versioning](https://semver.org/).

## [0.6.1] - 2026-12-14

### Changed

- Each mode keeps its own sound: Video starts with phone sound, Audio with the microphone, and each remembers your last choice.
- The home screen shows only the Video and Audio buttons. Tapping record opens the sound choices for that mode, with a Start button.

## [0.6.0] - 2026-12-14

### Added

- Video format in Settings: MP4 · H.264 (default, plays everywhere), MP4 · HEVC, or WebM · VP8. A format the phone can't encode is greyed out.
- Audio format in Settings for sound-only recordings: M4A · AAC (default) or Ogg · Opus.

### Changed

- Audio mode starts with the microphone selected, and the microphone is listed first in the sound choices, above phone sound.

### Removed

- Screenshots (full screen and area).

## [0.5.0] - 2026-12-14

### Added

- Screenshots, as on the desktop: full screen, or an area you choose by dragging a frame. Saved as PNG in Pictures/Rekko and listed with the recordings.
- Update check: Rekko asks GitHub for its newest release at start and offers to download it. Also under Settings > About > Updates.

### Changed

- Simpler bottom of the Record tab: a clear Video / Audio switch and three small buttons (Sound, Quality, Screenshot) that open their options in a sheet.
- Recording sound only (microphone or phone sound) keeps Rekko open: it doesn't step aside, since there's no picture to keep it out of.

## [0.4.1] - 2026-12-14

### Fixed

- After a sound-only recording, Rekko said "Saved to Movies/Rekko" although the file is in Music/Rekko. The message now names the right folder, as on the PC (Videos for video, Music for sound only).

## [0.4.0] - 2026-12-14

### Added

- Live sound levels while recording, as on the desktop: a bar for phone sound and one for the microphone under the record button, red when the sound is close to clipping.

## [0.3.1] - 2026-12-14

### Changed

- Settings: About now has a GitHub button that opens Rekko's source code. The phone's details (model, Android version, screen size, HEVC encoder) have their own "This phone" section, apart from the app's.

## [0.3.0] - 2026-12-14

### Added

- Sound only (video off), as in Rekko for the desktop: a Screen / Sound only switch on the Record tab, and "Record the screen" in Settings. It records phone sound, the microphone or both into an .m4a file in Music/Rekko. With the microphone alone, Android doesn't ask for the screen capture.
- Sound-only recordings appear in the Recordings tab, where they can be played, shared and deleted.

## [0.2.0] - 2026-12-14

### Added

- Start over while recording, as in Rekko for the desktop: the button left of Stop throws the take away and records again with the same settings, after the countdown. A take longer than a minute asks first. The notification also has Start over during the first minute.
- An About section in Settings with the version, the phone and its Android version.
- Themed icon support (Android 13 and later).

### Fixed

- Settings: the size, frame rate, format and countdown choices were squeezed to empty bars and some rows were cut off. Every row now keeps its full height and the page scrolls.
- The app icon was too zoomed in. The Rekko mark now sits inside Android's icon safe zone, so launchers no longer crop it.

## [0.1.0] - 2026-12-14

First release of Rekko for Android, for Android 10 and later.

### Added

- Screen recording with the phone's hardware video encoder (H.264, or HEVC where the phone has an encoder for it).
- Sound from the phone, the microphone, or both mixed together, with optional microphone clean-up (noise suppression and level control).
- Pause and resume, a countdown before recording, and an option to go to the home screen when recording starts.
- A notification with a timer, Pause, Resume and Stop, and a Quick Settings tile that starts and stops a recording.
- A Recordings tab with thumbnails, playback, sharing and deleting, for one recording or several.
- Settings for size (screen, 1080p, 720p, 480p), frame rate (24, 30, 60), format and countdown.
- Recordings saved as MP4 in Movies/Rekko, named `Rekko YYYY-MM-DD HH-MM-SS.mp4`.
