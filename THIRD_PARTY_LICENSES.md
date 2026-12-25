# Third-Party Licenses & Notices

ImmichTV itself is licensed under the [MIT License](LICENSE). This project builds on open-source libraries, ported algorithms, and public assets whose licenses and notices are listed below.

## Ported Code & Bundled Assets

- **ThumbHash** — Ported to Kotlin in [`app/src/main/java/com/jagapathi/immichtv/util/ThumbHash.kt`](app/src/main/java/com/jagapathi/immichtv/util/ThumbHash.kt) from Evan Wallace's reference implementation (`https://github.com/evanw/thumbhash`), licensed under the MIT License.
- **Demo screenshots** — Photos shown in [`docs/screenshots/`](docs/screenshots/) and `fastlane/metadata/android/en-US/images/` are sourced from [StockSnap](https://stocksnap.io) under the CC0 1.0 Public Domain Dedication.
- **Launcher icon and TV banner** — Currently derived from the [Immich](https://github.com/immich-app/immich) project logo via [`tools/app-art/make_app_art.py`](tools/app-art/make_app_art.py). Immich is licensed under the GNU AGPL v3.0. ImmichTV is an unofficial community client and is not affiliated with or endorsed by Immich.

## Open-Source Dependencies

All runtime dependencies are declared in [`gradle/libs.versions.toml`](gradle/libs.versions.toml) and contain no proprietary Google Play Services, Firebase, or analytics SDKs.

| Component | Project | License |
| --- | --- | --- |
| Kotlin & kotlinx (`coroutines`, `serialization`) | JetBrains | Apache-2.0 |
| AndroidX (`Compose`, `TV Material`, `Navigation`, `Lifecycle`, `DataStore`, `Core`, `ProfileInstaller`) | Android Open Source Project | Apache-2.0 |
| AndroidX Media3 (`ExoPlayer`, `datasource-okhttp`, `ui-compose`) | Android Open Source Project | Apache-2.0 |
| Coil 3 (`coil-compose`, `coil-network-okhttp`) | Coil Contributors | Apache-2.0 |
| Ktor Client (`core`, `okhttp`, `content-negotiation`, `kotlinx-json`) | JetBrains | Apache-2.0 |
| OkHttp | Square, Inc. | Apache-2.0 |
| Dagger / Hilt | Google LLC | Apache-2.0 |
| ZXing Core | ZXing Authors | Apache-2.0 |
| JUnit 4 (test) | JUnit Team | EPL-1.0 |
| Robolectric (test) | Robolectric Contributors | MIT |
