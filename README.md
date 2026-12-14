# Rekko for Android

A fast, simple screen recorder for Android, from the makers of
[Rekko](https://github.com/toscani-tenekeu/rekko) for the desktop.

Built with Rust and [Tauri 2](https://tauri.app), a SolidJS interface, and a
small Kotlin layer that drives Android's screen capture and the phone's
hardware video encoder.

## Features

- Records the screen to MP4 (H.264 by default, or HEVC) or WebM (VP8), with the phone's encoders.
- Records the microphone, phone sound, or both, mixed into one track.
- Sound only (video off, microphone first): saves an .m4a (AAC, default) or .ogg (Opus) in Music/Rekko.
- Live sound levels while recording.
- Update check against the latest GitHub release.
- Pause and resume, start over, a countdown, and an option to go to the home screen on start.
- Stop or pause from the notification, or start and stop from a Quick Settings tile.
- A library of recordings with thumbnails, playback, sharing and deleting.
- Choice of size (screen, 1080p, 720p, 480p), frame rate (24, 30, 60), video format and audio format.

Recordings are saved in **Movies/Rekko** and show up in the phone's gallery.

## Requirements

Android 10 (API 29) or later. Phones with ARM (64-bit or 32-bit) and x86_64
emulators are supported.

About phone sound: Android lets apps record the sound of other apps from
Android 10 on, but apps can opt out. Sound from apps that opt out (many
calling and streaming apps) is not recorded.

## Install

Download `Rekko_<version>_android.apk` from the
[latest release](https://github.com/toscani-tenekeu/rekko-for-android/releases/latest)
and open it on the phone. Android asks to allow installs from your browser or
file manager the first time.

## Build

You need Node 22, Rust (stable) with the Android targets, Java 21, and the
Android SDK and NDK, with `ANDROID_HOME` and `NDK_HOME` set.

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
npm ci
npm test                                   # UI logic tests
(cd src-tauri && cargo test -p rekko-core) # recording plan and settings tests
npx tauri android dev                      # run on a connected phone or emulator
npx tauri android build --apk --aab        # release build
```

The Android project lives in `src-tauri/gen/android`. The recorder is in
`app/src/main/java/com/rekko/android`.

## Releases and signing

GitHub Actions builds the APK and the App Bundle on every push. When the
version in `package.json` has no `v<version>` tag yet, a push to `master`
publishes a release with notes from `CHANGELOG.md`.

Release builds are signed with the key stored in these repository secrets
(Settings > Secrets and variables > Actions):

| Secret | What it holds |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | The keystore file (`.jks`), base64-encoded |
| `ANDROID_KEYSTORE_PASSWORD` | The keystore password |
| `ANDROID_KEY_ALIAS` | The key's alias in the keystore |
| `ANDROID_KEY_PASSWORD` | The key's password (the keystore password if left out) |

Without them, the build is signed with a temporary key made for that run, and
its files and release notes say it is a test build. A phone can't update a
test build with a properly signed one: uninstall it first.

To make a keystore and encode it:

```sh
keytool -genkeypair -v -keystore rekko-release.jks -alias rekko \
  -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 rekko-release.jks > rekko-release.jks.b64
```

Keep the keystore and its passwords safe and private: every future update
must be signed with the same key.

To sign a local build, create `src-tauri/gen/android/keystore.properties`
(it is ignored by git):

```properties
storeFile=/absolute/path/to/rekko-release.jks
storePassword=...
keyAlias=rekko
keyPassword=...
```

## License

[GNU Affero General Public License v3.0](LICENSE).
