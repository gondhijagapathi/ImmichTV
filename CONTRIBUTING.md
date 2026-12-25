# Contributing to ImmichTV

Thanks for your interest in contributing to ImmichTV! Bug reports, translations, documentation improvements, and pull requests are all welcome.

Please read our [Code of Conduct](CODE_OF_CONDUCT.md) before participating. For security vulnerabilities, please follow [SECURITY.md](SECURITY.md) instead of opening a public issue.

## Design principles

Before proposing a large feature, keep ImmichTV's core principles in mind:

- **Strictly read-only by default:** Outside of signing in and out, ImmichTV only reads from the user's Immich server. It never uploads, modifies, or deletes media on the server.
- **TV remote first:** Every flow must be fully operable with a standard 5-way D-pad + Back remote (no touch assumptions, no focus traps, clear focus highlights, predictable Back navigation).
- **Smooth on modest TV hardware:** Avoid heavy main-thread work, unnecessary recompositions, or unbounded allocations when scrolling large photo libraries.
- **Privacy and FOSS purity:** Talk only to the user's configured Immich server (plus opt-in manual update checks on GitHub builds). Do not add analytics, ads, crash-reporting trackers, or proprietary Google Play Services / Firebase dependencies.

## Ways to contribute

- **Report bugs:** Use the [Bug Report](https://github.com/gondhijagapathi/ImmichTV/issues/new?template=bug_report.yml) form and include your TV model, Android TV / Fire OS version, Immich server version, auth method, and reproduction steps.
- **Propose features:** Open a [Feature Request](https://github.com/gondhijagapathi/ImmichTV/issues/new?template=feature_request.yml) first before starting large changes so we can agree on scope and UX.
- **Translate the app:** All user-facing strings live in [`app/src/main/res/values/strings.xml`](app/src/main/res/values/strings.xml). Add a locale file such as `app/src/main/res/values-de/strings.xml` (or `values-es/`, `values-fr/`, etc.) and optionally add localized store metadata under `fastlane/metadata/android/<locale>/`.
- **Submit code or docs:** Follow the local setup and PR checklist below.

## Development setup

### Prerequisites

- Android Studio with Android Gradle Plugin 9 support, or the Android SDK command-line tools with **platform 37.2**.
- Gradle downloads its configured JDK toolchain automatically (see `gradle/gradle-daemon-jvm.properties`).

### Common commands

```sh
./gradlew assembleDebug        # Build the debug APK
./gradlew installDebug         # Install on a connected Android TV or emulator
./gradlew testDebugUnitTest    # Run JVM unit tests + Robolectric Compose D-pad UI tests
./gradlew lintDebug            # Run Android Lint checks
./gradlew assembleRelease      # Verify R8 shrinking and release packaging (unsigned without signing secrets)
```

To build a store/FOSS APK with the manual GitHub Releases update-check UI disabled:

```sh
./gradlew assembleRelease -Pimmichtv.enableUpdateCheck=false
```

### Testing without a live Immich server

You can run the bundled mock server in [`tools/mock-immich-server/`](tools/mock-immich-server/README.md) to test timelines, videos, Live Photos, stacks, memories, albums, people, smart search, custom headers, and legacy Immich API behavior:

```sh
python3 tools/mock-immich-server/mock_immich_server.py
```

Connect from an Android TV emulator using `http://10.0.2.2:2283` with `demo@example.com` / `password` or API key `demo-api-key`.

### Testing TV focus and remote behavior

Focus and scrolling on Android TV behave differently from phones:

- Always test changes with a real TV remote or emulator D-pad (Up, Down, Left, Right, Center/OK, Back, and media keys).
- Verify focus never disappears off-screen, never gets trapped inside dialogs or drawers, and restores cleanly when returning from sub-screens or overlays.
- Add or update Robolectric Compose UI tests under `app/src/test/java/` whenever you change D-pad navigation, focus order, dialogs, or settings flows.

## Pull request guidelines

1. Keep each PR focused on a single logical change.
2. Add or update unit and Robolectric UI tests for new behavior or bug fixes.
3. Ensure `./gradlew testDebugUnitTest lintDebug` passes cleanly with zero new lint warnings.
4. Keep all user-visible text in `app/src/main/res/values/strings.xml` (no hardcoded UI strings).
5. If your change alters visible UX or screenshots, consider regenerating screenshots with `./tools/update-screenshots.sh`.
6. Update [`CHANGELOG.md`](CHANGELOG.md) under `## [Unreleased]` for user-visible changes. When bumping `versionCode` / `versionName` in `app/build.gradle.kts`, also add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` (plain ASCII, <= 500 bytes).

## License

By contributing to ImmichTV, you agree that your contributions will be licensed under the [MIT License](LICENSE).
