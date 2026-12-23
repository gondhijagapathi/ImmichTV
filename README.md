# ImmichTV

An Android TV app for browsing your [Immich](https://immich.app) photo library from the couch.
Built for the remote: everything works with a D-pad, and the timeline stays smooth on modest TV
hardware.

[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
![Android TV 9+](https://img.shields.io/badge/Android%20TV-9%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)

> ImmichTV is an unofficial, community-made client. It is not affiliated with or endorsed by the
> Immich project. Outside of signing in and out, it only reads from your server: it never uploads,
> edits or deletes anything.

![The photo timeline on the Home tab](docs/screenshots/timeline.jpg)

<table>
  <tr>
    <td width="50%"><img src="docs/screenshots/scrubber.jpg" alt="The timeline scrubber showing October 2025"><br><sub>Jump through months and years with the scrubber</sub></td>
    <td width="50%"><img src="docs/screenshots/photo.jpg" alt="A photo in the full-screen viewer"><br><sub>Full-screen viewer with the date and place</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/video.jpg" alt="A video playing with its controls"><br><sub>Video playback</sub></td>
    <td><img src="docs/screenshots/albums.jpg" alt="The Albums tab"><br><sub>Albums, grouped by year</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/people.jpg" alt="The People tab"><br><sub>People</sub></td>
    <td><img src="docs/screenshots/login.jpg" alt="The sign-in screen"><br><sub>Sign in with your Immich account</sub></td>
  </tr>
</table>

<sub>Screenshots are of the app running against the <a href="tools/mock-immich-server">mock server</a>, showing
CC0 photos from <a href="https://stocksnap.io">StockSnap</a>.</sub>

## Features

- **Timeline** – your whole library, newest first, grouped by day, including partner-shared
  photos and stack covers, just like the Photos tab in the Immich apps.
- **Timeline scrubber** – a rail on the right with a label per year. Step through months with Up
  and Down and jump years into the past in a couple of presses.
- **Full-screen viewer** – flick through photos with Left and Right. The date, time and place of
  each one fade in and out of the way.
- **Video playback** – plays the copy Immich transcoded for streaming, with seeking, play/pause,
  and support for the remote's media keys.
- **Albums** – your own albums and ones shared with you, grouped by year, each opening to its own
  timeline in the order chosen for it in Immich.
- **People** – everyone you've named in Immich, favorites first, each with a page of their photos.
- **Instant placeholders** – tiles show Immich's ThumbHash blur until the real thumbnail arrives.
- **Multiple profiles** – sign in with more than one Immich account (on the same server or
  different servers), pick a profile on launch, and optionally protect any profile with a local
  4-digit PIN.
- **Light and dark themes**, or follow the system.

## Requirements

- An Android TV or Google TV device running **Android 9 (API 28) or later**.
- An **Immich server** the TV can reach. The app targets the Immich v4 API and falls back
  gracefully on older servers where the API differed (video durations, album listing, people
  paging).
- An **Immich account** with password login enabled on the server.

## Install

Download the APK from the [latest release](https://github.com/gondhijagapathi/ImmichTV/releases/latest)
and sideload it onto the TV, in either of these ways:

- **On the TV:** copy the APK over on a USB drive or with a file-transfer app, open it in a file
  manager, and allow that app to install apps when Android asks.
- **From a computer:** with
  [ADB debugging enabled](https://developer.android.com/training/tv/get-started/hardware#usb-debugging)
  on the TV:

  ```sh
  adb connect <tv-ip-address>
  adb install ImmichTV-2.1.apk
  ```

To update, install a newer release the same way. You stay logged in (except when upgrading from
v1.0, which used API keys and will ask you to sign in once with your email and password).

Release APKs are signed with a certificate whose SHA-256 fingerprint is
`36:1D:B8:DB:9E:61:B3:8E:87:12:9B:52:FA:DF:18:C4:DF:54:B9:80:FB:BD:9E:B0:77:3F:BA:26:8E:B9:C9:C0`.

To build it yourself instead, see [Development](#development).

## Logging in

Open ImmichTV and enter your **Server URL**, **Email**, and **Password** (tip: Android TV's
Google TV phone remote lets you type from your phone).

The server URL must include the scheme, e.g. `https://photos.example.com` or
`http://192.168.1.10:2283`.

Your password is sent only once to `POST /api/auth/login` and is never saved on the TV. ImmichTV
stores only the returned session token. To add or switch profiles, or to sign out, select your
profile picture in the top right. Signing out revokes only that profile's session on the server and
clears cached photos locally; when other profiles remain, ImmichTV returns to the profile picker.
When two or more profiles are signed in (or a single profile has a PIN), the profile picker opens on
launch. You can set, change, or remove a local 4-digit PIN from **Settings → Profile** or from
**Manage profiles** on the picker (and reset a forgotten PIN by signing in again with your Immich
email and password). You can also revoke the TV's session at any time from the Immich web app under
**Account Settings → Authorized Devices**.

## Remote controls

| Where | Key | What it does |
|---|---|---|
| Timeline | D-pad | Move between photos |
| | OK | Open the photo or video |
| | Right, past the last column | Focus the timeline scrubber |
| | Back | Jump back to the newest photos |
| Scrubber | Up / Down | Step through months; the grid follows |
| | OK or Left | Go to the chosen month |
| Photo | Left / Right | Previous / next |
| | OK, Up or Down | Show or hide the details |
| Video | Left / Right | Seek 10 seconds back / forward |
| | OK | Play or pause |
| | Up | Show or hide the details |
| | Down | Move to the on-screen controls (previous, play/pause, next) |
| | Media keys | Play, pause, rewind, fast-forward, previous, next |
| Albums, People | Back | Return to Home |

## Privacy and security

- The app talks **only to your Immich server**. There are no analytics, ads or third-party
  services.
- Your server URLs, session tokens, and optional profile PIN hashes (salted PBKDF2-HMAC-SHA256) are
  stored encrypted with AES-256-GCM, using a key held in the Android Keystore that can't leave the
  device. Signed-in profile avatars are cached in app-private storage so the picker can display them
  before a profile is unlocked. Both are excluded from cloud backups and device transfers. Your
  password is never stored; switching profiles or signing out clears the local photo cache, and
  signing out revokes the session on the server and deletes that profile's cached avatar.
- Because login creates a standard Immich session token rather than a scoped API key, the token has
  your account's permissions on the server even though ImmichTV itself never performs write calls.
  Prefer `https://` whenever the server is reached over the internet.
- Plain `http://` servers are allowed, since many home servers are LAN-only, and certificate
  authorities you've installed on the TV are trusted, so self-signed setups work.

## Development

### Prerequisites

- Android Studio (a recent version with Android Gradle Plugin 9 support), or just the Android SDK
  with platform 37.2.
- No separate JDK setup: Gradle downloads the toolchain it needs.

### Build and test

```sh
./gradlew assembleDebug        # build the debug APK
./gradlew installDebug         # build and install on a connected TV or emulator
./gradlew testDebugUnitTest    # run the unit tests
```

A debug build and a release are signed with different keys, so Android won't install one over the
other. Uninstall the one that's there first.

### Trying it without an Immich server

[`tools/mock-immich-server`](tools/mock-immich-server) is a stand-in server that makes up a
library of photos, videos, albums and people and serves it through the parts of the Immich API the
app uses. Every image is stamped with its date and number, which makes ordering and grouping easy
to check.

```sh
python3 tools/mock-immich-server/mock_immich_server.py
```

Then log in with `http://10.0.2.2:2283` from the Android TV emulator (or
`http://<your computer's IP>:2283` from a real TV), email `demo@example.com`, and password
`password`. See its
[README](tools/mock-immich-server/README.md) for options such as library size, slow responses and
emulating older Immich versions.

For screenshots and demos it can show real photos instead, with `--photos <folder>`. The
screenshots above were taken that way; the same README explains how to get the photos they use.

### Making a release

Release builds are signed with a key kept outside the repository. Gradle reads where it is from
properties, e.g. in `~/.gradle/gradle.properties`:

```properties
immichtv.release.storeFile=/path/to/release.keystore
immichtv.release.storePassword=...
immichtv.release.keyAlias=...
```

Without them, `assembleRelease` makes an unsigned APK. With them:

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`, and merge that.
2. Build and publish, here for version 1.1:

   ```sh
   ./gradlew assembleRelease
   cp app/build/outputs/apk/release/app-release.apk ImmichTV-1.1.apk
   gh release create v1.1 ImmichTV-1.1.apk --generate-notes
   ```

### Project layout

```
app/src/main/java/com/jagapathi/immichtv/
├── data/         Encrypted settings storage (DataStore + Android Keystore)
├── di/           Hilt modules: HTTP clients, image loader, video player
├── model/        Immich API response types
├── network/      Immich API client and authentication interceptor
├── ui/
│   ├── auth/       Login screen
│   ├── main/       Tabs and top navigation bar
│   ├── profiles/   Profile picker and management screen
│   ├── timeline/   Photo grid, scrubber, full-screen viewer, video controls
│   ├── albums/     Albums tab and album pages
│   ├── people/     People tab and person pages
│   ├── settings/   Settings
│   └── components/ Shared TV focus and scrolling helpers
└── util/         ThumbHash decoding and date serializers
tools/
├── mock-immich-server/   Fake Immich server for development and screenshots
└── app-art/              Generates the launcher icon and TV banner from Immich's logo
```

### Built with

[Jetpack Compose](https://developer.android.com/compose) and
[Compose for TV](https://developer.android.com/training/tv/playback/compose) ·
[Media3 ExoPlayer](https://developer.android.com/media/media3) ·
[Coil](https://coil-kt.github.io/coil/) ·
[Ktor](https://ktor.io) ·
[Hilt](https://dagger.dev/hilt/) ·
[DataStore](https://developer.android.com/topic/libraries/architecture/datastore) ·
[kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization)

## Contributing

Bug reports, ideas and pull requests are welcome.

- **Found a bug?** [Open an issue](https://github.com/gondhijagapathi/ImmichTV/issues) with your
  TV model, Android version, Immich server version, and what you did and saw.
- **Sending a pull request?** Keep it to one change, add or update unit tests where the logic can
  be tested off-device, and make sure `./gradlew testDebugUnitTest` passes. Please try the change
  with a real remote or the emulator's D-pad: focus and scrolling behave very differently from
  touch.
- For anything large, open an issue first so we can agree on the approach.

## Acknowledgements

- [Immich](https://github.com/immich-app/immich), the self-hosted photo and video platform this
  app is a client for. The launcher icon and TV banner are derived from Immich's logo.
- [ThumbHash](https://evanw.github.io/thumbhash/) by Evan Wallace. The placeholder decoder is
  ported from its MIT-licensed reference implementation.
- [StockSnap](https://stocksnap.io) and its photographers, for the CC0 photos in the screenshots.

## License

[MIT](LICENSE) © Jagapathi Gondi
