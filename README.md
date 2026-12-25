# ImmichTV

An Android TV app for browsing your [Immich](https://immich.app) photo library from the couch.
Built for the remote: everything works with a D-pad, and the timeline stays smooth on modest TV
hardware.

[![CI](https://github.com/gondhijagapathi/ImmichTV/actions/workflows/ci.yml/badge.svg)](https://github.com/gondhijagapathi/ImmichTV/actions/workflows/ci.yml)
[![Latest Release](https://img.shields.io/github/v/release/gondhijagapathi/ImmichTV)](https://github.com/gondhijagapathi/ImmichTV/releases/latest)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
![Android TV 9+](https://img.shields.io/badge/Android%20TV-9%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)

> ImmichTV is an unofficial, community-made client. It is not affiliated with or endorsed by the
> Immich project. Outside of signing in and out, it only reads from your server: it never uploads,
> edits or deletes anything.

![The photo timeline and Memories strip on the Home tab](docs/screenshots/timeline.jpg)

<table>
  <tr>
    <td width="50%"><img src="docs/screenshots/scrubber.jpg" alt="The timeline scrubber showing September 2025"><br><sub>Jump through months and years with the scrubber</sub></td>
    <td width="50%"><img src="docs/screenshots/photo.jpg" alt="A photo in the full-screen viewer with Slideshow, Stack, and Details actions"><br><sub>Full-screen viewer with date, place, Slideshow, Stack, and Details</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/details.jpg" alt="The translucent EXIF and camera details drawer in the photo viewer"><br><sub>EXIF, camera, location, and 4K display details drawer</sub></td>
    <td><img src="docs/screenshots/video.jpg" alt="A video playing with its seek bar and controls"><br><sub>Video playback with seeking and viewer controls</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/albums.jpg" alt="The Albums tab grouped by year"><br><sub>Albums, grouped by year (including shared albums)</sub></td>
    <td><img src="docs/screenshots/people.jpg" alt="The People tab"><br><sub>People</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/search.jpg" alt="The Search and Places tab showing cities"><br><sub>Smart Search and Places grouped by city</sub></td>
    <td><img src="docs/screenshots/settings.jpg" alt="Settings screen showing Viewer and Slideshow options"><br><sub>Settings for Appearance, Viewer &amp; Slideshow, Screensaver, and Profile</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/login.jpg" alt="The sign-in screen with LAN discovery, phone pairing, password, API key, and custom headers"><br><sub>Sign in with Email &amp; Password, API key, LAN discovery, or custom headers</sub></td>
    <td><img src="docs/screenshots/pairing.jpg" alt="Local Wi-Fi QR phone sign-in dialog"><br><sub>Scan a local QR code to sign in from your phone</sub></td>
  </tr>
</table>

<sub>Screenshots are rendered from the app against the <a href="tools/mock-immich-server">mock server</a>, showing
CC0 photos from <a href="https://stocksnap.io">StockSnap</a>.</sub>

## Features

- **Timeline & Memories** – your whole library, newest first, grouped by day, including
  partner-shared photos and stack covers, plus an "On This Day" **Memories** strip at the top of
  Home.
- **Timeline scrubber** – a rail on the right with a label per year. Step through months with Up
  and Down and jump years into the past in a couple of presses.
- **Favorites** – a dedicated tab for your favorited photos and videos.
- **Smart Search & Places** – CLIP/ML semantic search (with optional TV voice input when supported
  by the device) alongside a **Places** grid grouped by city.
- **Full-screen viewer** – optional **4K / fullsize** display with automatic preview fallback,
  **Live Photo** motion playback, **Stack** filmstrip browsing, and a translucent **EXIF / camera /
  location / people** details drawer.
- **Slideshow mode** – full-screen couch slideshow with smooth crossfades, gentle Ken Burns zoom
  motion, configurable intervals, shuffle, video-end auto-advance, and optional date/clock overlays.
- **Android TV Screensaver (`DreamService`)** – opt-in ambient screensaver displaying Favorites,
  Recent, or All library photos with OLED pixel-shift protection and strict PIN-lock privacy
  controls.
- **Video playback** – plays the copy Immich transcoded for streaming, with seeking, play/pause,
  and support for the remote's media keys.
- **Albums & People** – your own and shared albums grouped by year, plus everyone you've named in
  Immich (favorites first) with dedicated photo pages.
- **Instant placeholders** – tiles show Immich's ThumbHash blur until the real thumbnail arrives.
- **Flexible sign-in & onboarding** – sign in with **Email & Password** or an **Immich API key**
  (great for OIDC/SSO servers or scoped read-only access), configure **custom HTTP headers** for
  reverse proxies (e.g. Cloudflare Access), auto-discover LAN servers via **mDNS**, or scan a
  local **QR code** to enter credentials from your phone browser.
- **Multiple profiles** – sign in with more than one Immich account (on the same server or
  different servers), pick a profile on launch, and optionally protect any profile with a local
  4-digit PIN.
- **Diagnostics, cache & updates** – test server reachability/latency/version, inspect and clear
  local photo caches, check for new GitHub releases on demand, and choose Light, Dark, or System
  themes.

## Requirements

- An Android TV or Google TV device running **Android 9 (API 28) or later**.
- An **Immich server** the TV can reach. The app targets the Immich v4 API and falls back
  gracefully on older servers where the API differed (video durations, album listing, people
  paging).
- An **Immich account** using either **email & password** login or an **Immich API key** (for
  OIDC/SSO servers or scoped read-only access).

## Install

Download the APK from the [latest release](https://github.com/gondhijagapathi/ImmichTV/releases/latest)
and install it onto the TV in any of these ways:

- **Obtainium:** Add `https://github.com/gondhijagapathi/ImmichTV` in [Obtainium](https://obtainium.imranr.dev) to track GitHub Releases and verify APK updates automatically.
- **On the TV:** copy the APK over on a USB drive or with a file-transfer app, open it in a file
  manager, and allow that app to install apps when Android asks.
- **From a computer:** with
  [ADB debugging enabled](https://developer.android.com/training/tv/get-started/hardware#usb-debugging)
  on the TV:

  ```sh
  adb connect <tv-ip-address>
  adb install ImmichTV-3.0.1.apk
  ```

To update, install a newer release the same way (or check **Settings → Server & About → Check for
updates** to get a QR code for the latest release page). You stay logged in across upgrades.

Release APKs (v3.0+) are signed with a certificate whose SHA-256 fingerprint is
`4E:1D:20:3F:34:1C:C2:8D:1D:64:59:0E:61:63:1E:71:C1:88:CD:A7:72:B7:54:81:CF:B8:0E:F9:5B:64:4F:49`.

To build it yourself instead, see [Development](#development).

### Setting ImmichTV as the TV screensaver

First enable the screensaver for your profile under **Settings → Screensaver** in ImmichTV, then
select **ImmichTV** in **Android TV Settings → Device Preferences → Screen saver**.

Some Google TV and Amazon Fire TV devices hide third-party screensavers from the system menu. On
those devices you can activate ImmichTV over ADB:

```sh
adb connect <tv-ip-address>
# Amazon Fire TV only (disable Amazon Ambient Experience, then reboot before running the next command):
# adb shell settings put secure amazon_ambient_enabled 0
adb shell settings put secure screensaver_components com.jagapathi.immichtv/.screensaver.ImmichDreamService
```

## Logging in

Open ImmichTV and choose any of these ways to connect:

- **Sign in from your phone (QR):** select **Sign in from phone** to start a temporary local Wi-Fi
  pairing page on the TV. Scan the QR code (or open the shown LAN URL + 6-digit code) on your phone
  to type your server URL, email/password or API key, and any custom HTTP headers comfortably from
  your phone keyboard.
- **Find on LAN:** select **Find on LAN** to discover local Immich instances advertised over mDNS.
- **Email & Password or API Key:** enter your **Server URL** (including `https://` or `http://`,
  e.g. `https://photos.example.com` or `http://192.168.1.10:2283`) and either your email & password
  or an **Immich API key** created under **Account Settings → API Keys** in the Immich web app.
- **Custom HTTP headers:** if your server sits behind a reverse proxy such as Cloudflare Access
  (`CF-Access-Client-Id` / `CF-Access-Client-Secret`), select **Custom HTTP headers** before signing
  in (or edit them later in **Settings → Profile**).

When signing in with email & password, your password is sent only once to `POST /api/auth/login`
and is never saved on the TV; ImmichTV stores only the returned session token. To add or switch
profiles, or to sign out, select your profile picture in the top right. Signing out deletes local
credentials and clears cached photos; session-token profiles are also revoked on the server, while
API keys can be revoked at any time under **Account Settings → API Keys**. When two or more
profiles are signed in (or a single profile has a PIN), the profile picker opens on launch. You can
set, change, or remove a local 4-digit PIN from **Settings → Profile** or from **Manage profiles**
on the picker (and reset a forgotten PIN by signing in again as the same Immich user).

### Scoped API key permissions

Because ImmichTV only reads from your server, you can create a least-privilege, read-only API key
in Immich under **Account Settings → API Keys** with just these permissions:

| Permission | Required | Used for |
| --- | --- | --- |
| `user.read` | Yes | Validating the key on sign-in and showing your account name/email |
| `userProfileImage.read` | Yes | Profile picture in the top bar and profile picker |
| `asset.read` | Yes | Timeline, Favorites, EXIF details drawer, Smart Search, and Places |
| `asset.view` | Yes | Thumbnails, previews, full-screen photos, Live Photos, and video playback |
| `album.read` | Yes | Albums tab and album pages (owned and shared) |
| `person.read` | Yes | People tab, person pages, and face thumbnails |
| `person.statistics` | Yes | Item counts on person pages |
| `memory.read` | Yes | "On This Day" Memories strip on Home |
| `stack.read` | Yes | Stack filmstrip browsing in the full-screen viewer |
| `asset.download` | Optional | Only needed when **4K / Fullsize** display quality redirects to the original asset (otherwise ImmichTV automatically falls back to the preview) |
| `server.about` | Optional | Diagnostics server-version fallback on older servers without `/api/server/version` |

No write, upload, share, or delete permissions are ever requested or used.

## Remote controls

| Where | Key | What it does |
|---|---|---|
| Timeline & Favorites | D-pad | Move between photos (Up from the top row enters Memories on Home) |
| | OK | Open the photo or video |
| | Right, past the last column | Focus the timeline scrubber |
| | Back | Jump back to the newest photos |
| Scrubber | Up / Down | Step through months; the grid follows |
| | OK or Left | Go to the chosen month |
| Photo viewer | Left / Right | Previous / next photo |
| | OK, Up or Down | Show or hide the details overlay and action bar (Live Photo, Stack, Slideshow, EXIF Drawer) |
| | Back | Close the drawer / stack strip / slideshow, or exit viewer |
| Slideshow | OK / Play-Pause | Pause or resume slideshow |
| | Left / Right | Previous / next slide |
| | Up / Down | Show controls (interval, shuffle, stop) |
| Video | Left / Right | Seek 10 seconds back / forward |
| | OK | Play or pause |
| | Up | Show or hide the details |
| | Down | Move to the on-screen controls (previous, play/pause, next, stack, slideshow, details) |
| | Media keys | Play, pause, rewind, fast-forward, previous, next |
| Albums, People, Search | Back | Return to Home |

## Privacy and security

- **Your server only (plus opt-in update checks):** ImmichTV talks only to your configured Immich
  server — there are no analytics, ads, or telemetry. Checking for app updates under **Settings →
  Server & About** is strictly manual and makes a single unauthenticated request to the public
  GitHub Releases API only when you ask for it.
- **Encrypted local storage:** server URLs, session tokens, API keys, custom HTTP headers, and
  optional profile PIN hashes (salted PBKDF2-HMAC-SHA256) are stored encrypted with AES-256-GCM
  using a key held in the Android Keystore that cannot leave the device. Both settings and cached
  profile avatars are excluded from cloud backups and device transfers.
- **Origin-scoped headers:** `Authorization`, `x-api-key`, and custom proxy headers are sent only
  to the exact scheme/host/port of the active profile's server and are stripped automatically on
  cross-origin redirects.
- **PIN-safe TV screensaver:** the Android TV screensaver is disabled by default, requires explicit
  per-profile opt-in, uses an isolated memory-only image cache, and refuses to show photos from a
  PIN-locked profile unless you explicitly opt in for that profile.
- **Local-only QR phone pairing:** phone pairing runs strictly on your home LAN with a 192-bit
  one-time token (or rate-limited 6-digit code) and a 5-minute timeout — credentials never pass
  through any third-party relay.
- Plain `http://` servers are allowed for LAN-only setups, and user-installed CA certificates on
  the TV are trusted. Prefer `https://` whenever the server is reached over the internet.

## Development

### Prerequisites

- Android Studio (a recent version with Android Gradle Plugin 9 support), or just the Android SDK
  with platform 37.2.
- No separate JDK setup: Gradle downloads the toolchain it needs.

### Build and test

```sh
./gradlew assembleDebug        # build the debug APK
./gradlew installDebug         # build and install on a connected TV or emulator
./gradlew testDebugUnitTest    # run unit tests + Robolectric Compose D-pad UI tests
./gradlew lintDebug            # run Android Lint
```

For store or F-Droid builds where the manual GitHub Releases update-check UI should be hidden, pass
`-Pimmichtv.enableUpdateCheck=false` (or set `IMMICHTV_ENABLE_UPDATE_CHECK=false`). Release APKs
omit Google's encrypted `dependenciesInfo` signing block (`includeInApk = false`,
`includeInBundle = false`) for clean reproducible builds and F-Droid / IzzyOnDroid verification.

A debug build and a release are signed with different keys, so Android won't install one over the
other. Uninstall the one that's there first.

### Baseline Profiles & startup benchmarks

ImmichTV bundles a Baseline & Startup Profile under `app/src/main/baselineProfiles/` and uses
`androidx.profileinstaller` so even sideloaded APKs benefit from AOT-compiled startup and scrolling
paths. To regenerate profiles or measure cold startup on a connected Android TV device or emulator:

```sh
./gradlew :app:generateReleaseBaselineProfile
./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest
```

### Trying it without an Immich server

[`tools/mock-immich-server`](tools/mock-immich-server) is a stand-in server that makes up a
library of photos, videos, stacks, Live Photos, memories, albums, and people and serves it through
the Immich API endpoints the app uses.

```sh
python3 tools/mock-immich-server/mock_immich_server.py
```

Then log in with `http://10.0.2.2:2283` from the Android TV emulator (or
`http://<your computer's IP>:2283` from a real TV), using email `demo@example.com` / password
`password`, or API key `demo-api-key`. See its [README](tools/mock-immich-server/README.md) for
options such as `--require-header`, `--photos <folder>`, slow responses, and legacy Immich modes.

To regenerate the README and Fastlane screenshots headlessly against the mock server (using
Robolectric Native Graphics and the StockSnap demo photos, no emulator required):

```sh
./tools/update-screenshots.sh
```

### Making a release

Release builds are signed with a key kept outside the repository. Store metadata and per-release
changelogs for F-Droid, IzzyOnDroid, and Google Play live under `fastlane/metadata/android/en-US/`.

#### Automated releases via GitHub Actions (recommended)

Configure these repository secrets under **Settings → Secrets and variables → Actions** (and keep
a backup copy of the keystore and password in a password manager, since GitHub secrets are
write-only):

- `SIGNING_KEYSTORE_BASE64` — base64-encoded PKCS12 keystore (`base64 -w 0 release.keystore` on Linux or `base64 -i release.keystore | tr -d '\n'` on macOS)
- `SIGNING_KEYSTORE_PASSWORD` — keystore password
- `SIGNING_KEY_ALIAS` — key alias inside the keystore
- `SIGNING_KEY_PASSWORD` — *(optional)* key password if different from `SIGNING_KEYSTORE_PASSWORD`

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`, update [`CHANGELOG.md`](CHANGELOG.md),
   add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`, and merge to `main`.
2. Push a matching tag (`git tag v3.0 && git push origin v3.0`) or trigger **Actions → Release →
   Run workflow**. The workflow runs tests and lint, builds and signs `ImmichTV-<version>.apk`,
   verifies the signature with `apksigner`, computes the APK and certificate SHA-256 digests, and
   uploads the APK to the GitHub Release.

#### Local signed build

Gradle also reads local signing properties from `~/.gradle/gradle.properties`:

```properties
immichtv.release.storeFile=/path/to/release.keystore
immichtv.release.storePassword=...
immichtv.release.keyAlias=...
```

Without them (and without `IMMICHTV_RELEASE_*` environment variables), `assembleRelease` makes an
unsigned APK. With them:

```sh
./gradlew assembleRelease
cp app/build/outputs/apk/release/app-release.apk ImmichTV-3.0.apk
gh release create v3.0 ImmichTV-3.0.apk --generate-notes
```

### Project layout

```
app/src/main/java/com/jagapathi/immichtv/
├── data/         Encrypted settings storage (DataStore + Keystore), session & cache managers
├── di/           Hilt modules: HTTP clients, image loader, video player, discovery, pairing
├── model/        Immich API DTOs, credentials, auth methods, and profiles
├── network/      Immich API client, AuthInterceptor, custom headers, mDNS, QR pairing, diagnostics, updates
├── screensaver/  PIN-safe Android TV DreamService screensaver & isolated feed loader
├── ui/
│   ├── auth/       Sign-in screen (password, API key, custom headers, LAN discovery, QR pairing)
│   ├── main/       Tabs (Home, Favorites, Albums, People, Search) and top navigation bar
│   ├── profiles/   Profile picker and management screen
│   ├── timeline/   Photo grid, Memories row, scrubber, 4K/Live/Stack/EXIF viewer, slideshow, video
│   ├── albums/     Albums tab and album pages
│   ├── people/     People tab and person pages
│   ├── search/     Smart search and Places / city grids
│   ├── settings/   Appearance, Viewer & Slideshow, Screensaver, Profile, and Server & About
│   └── components/ Shared TV focus, QR rendering, PIN dialogs, custom headers dialog
└── util/         ThumbHash decoding, monotonic clock, and date serializers
baselineprofile/  Macrobenchmark Baseline & Startup Profile generator and startup benchmarks
fastlane/         Store descriptions, changelogs, and screenshots for F-Droid, IzzyOnDroid, and Google Play
tools/
├── mock-immich-server/   Fake Immich server for development and screenshots
├── app-art/              Generates the launcher icon and TV banner from Immich's logo
└── update-screenshots.sh Regenerates docs/ and fastlane/ screenshots headlessly via Robolectric & mock server
```

### Built with

[Jetpack Compose](https://developer.android.com/compose) and
[Compose for TV](https://developer.android.com/training/tv/playback/compose) ·
[Media3 ExoPlayer](https://developer.android.com/media/media3) ·
[Coil](https://coil-kt.github.io/coil/) ·
[Ktor](https://ktor.io) ·
[Hilt](https://dagger.dev/hilt/) ·
[DataStore](https://developer.android.com/topic/libraries/architecture/datastore) ·
[kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) ·
[ZXing](https://github.com/zxing/zxing) ·
[ProfileInstaller & Baseline Profiles](https://developer.android.com/topic/performance/baselineprofiles/overview) ·
[Robolectric](https://robolectric.org)

## Contributing

Bug reports, translations, ideas, and pull requests are welcome! See
[CONTRIBUTING.md](CONTRIBUTING.md) for development guidelines, our
[Code of Conduct](CODE_OF_CONDUCT.md), and [CHANGELOG.md](CHANGELOG.md) for release history.

- **Found a bug?** Use the [Bug Report](https://github.com/gondhijagapathi/ImmichTV/issues/new?template=bug_report.yml)
  template with your TV model, Android version, Immich server version, and reproduction steps.
- **Found a security issue?** Please report it privately as described in [SECURITY.md](SECURITY.md).
- **Sending a pull request?** Keep it to one change, add or update unit and Robolectric UI tests
  where the logic can be tested off-device, and make sure `./gradlew testDebugUnitTest lintDebug`
  passes. Please try the change with a real remote or the emulator's D-pad: focus and scrolling
  behave very differently from touch.

## Acknowledgements

- [Immich](https://github.com/immich-app/immich), the self-hosted photo and video platform this
  app is a client for. The launcher icon and TV banner are derived from Immich's logo.
- [ThumbHash](https://github.com/evanw/thumbhash) by Evan Wallace. The placeholder decoder is
  ported from its MIT-licensed reference implementation.
- [StockSnap](https://stocksnap.io) and its photographers, for the CC0 photos in the screenshots.
- See [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for open-source dependency notices.

## License

[MIT](LICENSE) © Jagapathi Gondi
