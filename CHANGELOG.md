# Changelog

All notable changes to ImmichTV are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [3.0.1] - 2026-12-25

### Added
- Fastlane store metadata (`fastlane/metadata/android/en-US/`) for F-Droid, IzzyOnDroid, and Google Play listings.
- Build-time `immichtv.enableUpdateCheck` Gradle property (and `IMMICHTV_ENABLE_UPDATE_CHECK` environment variable) to disable manual GitHub update checks in store/FOSS builds.
- Open-source project governance files (`CONTRIBUTING.md`, `CODE_OF_CONDUCT.md`, `SECURITY.md`, `CHANGELOG.md`, `THIRD_PARTY_LICENSES.md`), GitHub issue/PR templates, and Dependabot configuration.
- Documented minimal read-only Immich API key permissions and ADB screensaver setup steps in `README.md`.

### Changed
- Disabled Android Gradle Plugin's encrypted `dependenciesInfo` signing block (`includeInApk = false`, `includeInBundle = false`) for reproducible F-Droid / IzzyOnDroid builds.

### Fixed
- **Home Memories on Immich v3.0.3+:** Send the user's local ISO-8601 date (`YYYY-MM-DD`) in `GET /api/memories?for=...` with an automatic HTTP 400 fallback to noon-UTC ISO-8601 datetime for Immich v3.0.0–v3.0.2.
- **Networking, auth & pairing:** Isolated preloaded re-auth custom headers by origin, supported Immich v3+ numeric prerelease versions in `GET /api/server/version`, fixed Android 14+ NSD incremental LAN discovery and `_immich._tcp.` priority quotas, synchronized rotated auth headers across same-origin redirects, hardened QR phone pairing server thread pool/sockets/timeouts, and cleared media caches before activating switched profiles.
- **Viewer, video & screensaver:** Deferred video and Live Photo playback until the surface is ready, reset Live Photo state on `ON_STOP` / audio-focus loss, fixed screensaver last-slide refresh and mid-dream profile switching, and improved EXIF camera fallback and slideshow HUD hiding.
- **TV D-pad focus & grids:** Fixed focus restoration across media transitions in `AssetViewer`, retry/loading state transitions, dialog dismissals, search grid scroll resets, place count badges, `TvTextField` rapid keyboard sync, and stale-refresh retries of failed timeline months.

## [3.0] - 2026-12-24

> **Upgrade note:** Starting with v3.0, release APKs use a new signing key (`4E:1D:20:3F:34:1C:C2:8D:1D:64:59:0E:61:63:1E:71:C1:88:CD:A7:72:B7:54:81:CF:B8:0E:F9:5B:64:4F:49`). Uninstall v2.x once before installing v3.0; all v3.x+ updates install in place.

### Added
- **Favorites, Memories, Smart Search & Places:** Dedicated Favorites tab, "On This Day" Memories strip on Home, CLIP/ML Smart Search (with optional TV voice input), and a Places grid grouped by city.
- **Full-screen viewer upgrades:** Optional 4K / fullsize photo display with preview fallback, Live Photo motion playback, Stack filmstrip browsing, and translucent EXIF / camera / location / people details drawer.
- **Slideshow mode:** Crossfades, gentle Ken Burns zoom motion, configurable intervals, shuffle, video-end auto-advance, and optional date/clock overlays.
- **Android TV Screensaver (`DreamService`):** Opt-in screensaver supporting Favorites, Recent, or All library photos with OLED pixel shift, isolated memory-only cache, and strict PIN-lock privacy controls.
- **Flexible sign-in & reverse proxies:** Immich API key login (for OIDC/SSO or scoped read-only access), custom HTTP headers (e.g. Cloudflare Access), mDNS LAN server discovery, and local Wi-Fi QR phone pairing.
- **Diagnostics, cache & updates:** Server reachability/latency/version diagnostics, local photo cache size & clearing, manual on-demand GitHub Releases update checker, Robolectric TV D-pad UI tests, `baselineprofile` module, and automated signed GitHub Actions releases.

### Fixed
- Vertical/rotated video playback on Android TV by using `TextureView` for tracks with non-zero rotation metadata while retaining zero-copy `SurfaceView` for unrotated videos.
- Stale/manual timeline refresh and direct 401 re-authentication flows.

## [2.1] - 2026-12-21

### Changed
- Aligned `ImmichPersonResponseDto.name` to nullable for Immich v4/v5 API compatibility and added regression tests.

### Fixed
- Race condition in `TimelineViewModel` error retries for failing month loads.
- Timeline focus growth animations, startup StateFlow publication ordering, `AesGcmCipher` key recovery on `UnrecoverableKeyException`, serialized avatar cache updates, and cancellation of in-flight media requests when switching or signing out of profiles.
- Focus restoration across albums, people, video controls, and PIN dialogs.

## [2.0] - 2026-12-16

### Added
- Email & password sign-in (sending password once to `/api/auth/login` and storing only the encrypted session token).
- Multiple household profiles (across one or more Immich servers) with optional local 4-digit PIN lock (salted PBKDF2-HMAC-SHA256) and locally cached profile avatars.
- Bundled Baseline & Startup ART Profiles and broad scrolling, thumbnail prefetching, Compose stability, and ExoPlayer startup performance improvements.

### Fixed
- Hardened auth redirect guards, encrypted credential storage, light-theme contrast, lifecycle collection, and `singleTask` relaunch handling.

## [1.0] - 2026-10-02

### Added
- Initial release of ImmichTV for Android TV (Android 9+).
- Day-grouped photo library timeline with year/month scrubber and ThumbHash placeholders.
- Full-screen photo and video viewer with remote media key support.
- Owned and shared Albums and People tabs with dedicated photo grids.
- Read-only API key login via local QR phone pairing or manual entry.

[Unreleased]: https://github.com/gondhijagapathi/ImmichTV/compare/v3.0.1...HEAD
[3.0.1]: https://github.com/gondhijagapathi/ImmichTV/compare/v3.0...v3.0.1
[3.0]: https://github.com/gondhijagapathi/ImmichTV/compare/v2.1...v3.0
[2.1]: https://github.com/gondhijagapathi/ImmichTV/compare/v2.0...v2.1
[2.0]: https://github.com/gondhijagapathi/ImmichTV/compare/v1.0...v2.0
[1.0]: https://github.com/gondhijagapathi/ImmichTV/releases/tag/v1.0
