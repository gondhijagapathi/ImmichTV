# Changelog

All notable changes to ImmichTV are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added
- Fastlane store metadata (`fastlane/metadata/android/en-US/`) for F-Droid, IzzyOnDroid, and Google Play listings.
- Build-time `immichtv.enableUpdateCheck` Gradle property (and `IMMICHTV_ENABLE_UPDATE_CHECK` environment variable) to disable manual GitHub update checks in store/FOSS builds.
- Open-source project governance files (`CONTRIBUTING.md`, `CODE_OF_CONDUCT.md`, `SECURITY.md`, `CHANGELOG.md`, `THIRD_PARTY_LICENSES.md`), GitHub issue/PR templates, and Dependabot configuration.
- Documented minimal read-only Immich API key permissions and ADB screensaver setup steps in `README.md`.

### Changed
- Disabled Android Gradle Plugin's encrypted `dependenciesInfo` signing block (`includeInApk = false`, `includeInBundle = false`) for reproducible F-Droid / IzzyOnDroid builds.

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

[Unreleased]: https://github.com/gondhijagapathi/ImmichTV/compare/v3.0...HEAD
[3.0]: https://github.com/gondhijagapathi/ImmichTV/compare/v2.1...v3.0
[2.1]: https://github.com/gondhijagapathi/ImmichTV/compare/v2.0...v2.1
[2.0]: https://github.com/gondhijagapathi/ImmichTV/compare/v1.0...v2.0
[1.0]: https://github.com/gondhijagapathi/ImmichTV/releases/tag/v1.0
