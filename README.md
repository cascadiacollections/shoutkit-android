<div align="center">

# Shoutkit — Internet Radio for Android

[![Build Status](https://github.com/cascadiacollections/shoutkit-android/workflows/Android%20CI/badge.svg)](https://github.com/cascadiacollections/shoutkit-android/actions)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/cascadiacollections/shoutkit-android/badge)](https://scorecard.dev/viewer/?uri=github.com/cascadiacollections/shoutkit-android)
[![API](https://img.shields.io/badge/API-24%2B-brightgreen.svg?style=flat)](https://android-arsenal.com/api?level=24)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-blue.svg?logo=kotlin)](https://kotlinlang.org)
[![Latest Release](https://img.shields.io/github/v/release/cascadiacollections/shoutkit-android?include_prereleases&label=nightly)](https://github.com/cascadiacollections/shoutkit-android/releases)
[![License: GPL-3.0 app, MIT libraries](https://img.shields.io/badge/License-GPL--3.0%20%2F%20MIT-blue.svg)](#license)

*A lightweight, battery-efficient internet radio app for Android, optimized for streaming audio playback.*

[Features](#features) • [Download](#getting-shoutkit) • [Building](#building) • [Tech Stack](#tech-stack) • [Privacy](#privacy)

</div>

---

## Features

- **One-tap playback** — Tap to start/stop streaming
- **Media controls** — Notification, lock screen, and Quick Settings tile
- **Smart audio** — Auto-pause on headphone disconnect, resume on reconnect
- **Sleep timer** — 15/30/45/60/90 minute auto-stop
- **Equalizer** — Normal, Bass Boost, Vocal, and Treble presets
- **Chromecast** — Cast to any device (on-demand dynamic module)
- **Home screen widget** — Glance widget with Material 3 theming
- **Android Auto** — Hands-free media controls
- **Android TV** — A remote-driven home with search, My Stations, Recently Played and Popular shelves
- **Wear OS** — Standalone companion app
- **ChromeOS** — Resizable windows, keyboard/mouse support
- **App shortcuts** — Long-press to instantly start playback
- **Auto-reconnect** — Exponential backoff retry on stream errors
- **Open source licenses** — In-app OSS license viewer
- **Automation** — Play links for routines, Tasker and home-screen shortcuts (below)

## Automation

Any station can be started without opening the app, e.g. the NPR hourly newscast every
morning. Long-press a station on Listen Now, in search results, or among Library's saved
stations, then:

- **Copy automation link** copies `sir://play/<station id>`.
- **Add to home screen** pins a shortcut that plays the station (launchers that support
  pinning only).

Opening `sir://play/<id>` plays that station with no UI. `sir://play` with no id plays the
last selected station. (`sir://station/<id>` still opens the app on the station.) The NPR
Newscast link is `sir://play/a5314180-7573-4b46-aafc-51ed2d5b9e71`. It is a ~5 minute file,
not a live stream, so it plays once and stops unless Settings → "Loop finished broadcasts"
is on.

**Google Assistant routine.** Google Home app → Routines → e.g. "Good morning" → Add
action → "Try adding your own" (custom command) → `play NPR Newscast on Shoutkit`. This uses
Shoutkit's voice search, which checks your saved stations by name and then the directory. Which
Assistant routine features are available depends on your device and on Google's rollout
of Gemini, so this one is untested.

**Tasker / MacroDroid / Automate.** Trigger at 7:00, then either:

- open the URL `sir://play/<id>` (Tasker: *Net → Browse URL*), or
- send an intent to an **activity** with action
  `com.cascadiacollections.sir.action.PLAY_STATION` and data `sir://play/<id>` (Tasker:
  *System → Send Intent*, Target: Activity).

Android only lets a background app open an activity in limited cases, so the automation
app needs its "Display over other apps" permission (Tasker and MacroDroid ask for it).

**Samsung Modes & Routines.** Untested on a Samsung device. If your version has an action
that opens a link, use `sir://play/<id>`. Otherwise, pin the station with **Add to home
screen** and use that shortcut where Routines lets you pick an app shortcut.

**Testing from a computer:**

```bash
adb shell am start -a android.intent.action.VIEW -d sir://play/<id>
```

## Getting Shoutkit

Shoutkit is free software. Every feature is in the free build.

| Where | Price | Build | Notes |
|-------|-------|-------|-------|
| [GitHub Releases](https://github.com/cascadiacollections/shoutkit-android/releases) | Free | FOSS | Signed nightlies, see [Nightly APK](#nightly-apk) |
| F-Droid | Free | FOSS | Built and signed by F-Droid. Separate install from the Play version. |
| Google Play | Paid | Play | Chromecast and the Wear OS companion. Buying it funds development. |
| Source | Free | Either | See [Building](#building) |

Play (`com.cascadiacollections.sir`) and the FOSS builds (`com.cascadiacollections.sir.foss`)
are different apps, so both can stay installed. F-Droid and GitHub Releases are the same FOSS
app with different signing keys, so uninstall one before installing the other. Export your
stations (Settings) before you do. With both apps installed, a `sir://` link asks which one
to open.

## Variants

| Variant | Description |
|---------|-------------|
| **Play** | Google Play build with Firebase Crashlytics + Analytics, Chromecast, Wear OS. Id `com.cascadiacollections.sir`. |
| **FOSS** | Fully open-source build, no proprietary Google services. Id `com.cascadiacollections.sir.foss`. |

## Optimizations

### Lightweight APK

- **~3.9 MB FOSS / ~4.8 MB Play release APK** (~4.5 MB Wear APK) with R8 full-mode shrinking and resource optimization
- Locale resource filtering (`en`, `zh-rCN`) and stripped packaging/VCS metadata
- On-demand Chromecast dynamic module downloaded only when needed
- ARM + x86_64 ABIs (phones, tablets, ChromeOS)

### Audio Playback

- **HTTP/2** via OkHttp 5 with connection pooling and DNS caching
- **Modern TLS only** — `ConnectionSpec.MODERN_TLS` rejects legacy ciphers
- **Network security config** — cleartext traffic blocked, debug proxy support
- **Optimized buffering** tuned for 64kbps live radio (2.5s initial, 15-60s adaptive)
- **ICY metadata** for track info display
- **IPv4 preference** on mobile networks for faster connections

### Power Management

- Partial wake lock + WiFi lock during playback only
- Automatic lock release when paused/stopped
- Foreground service with efficient notification updates

## Tech Stack

- **Kotlin** 2.4.21 with **Compose** UI + Material 3 Expressive
- **Media3** 1.11.1 (ExoPlayer + MediaSession + Cast)
- **OkHttp** 5.5.1 for HTTP/2 networking
- **DataStore** for preferences
- **Glance** for home screen widget
- **Firebase Crashlytics/Analytics** (Play builds only)
- **aboutlibraries** for OSS license display
- **LeakCanary** in debug builds

### Build Toolchain

- **AGP 9.5.3** with R8 full mode and configuration cache
- **OpenJDK 21 (Temurin)** via Foojay / mise
- **Gradle 9.9.3** with parallel builds and build cache
- **Static analysis** — Detekt + ktlint + Compose rules, Android Lint (`warningsAsErrors`), and `-Werror` on Kotlin compilation
- **JaCoCo** coverage with 5% minimum threshold
- **Baseline profiles** for AOT compilation
- **Convention plugins** (`build-logic/`) for shared config

## Building

```bash
# Install mise (https://mise.jdx.dev/getting-started.html)
mise install

# Preferred local build commands (clean, minimal Gradle output)
just build       # uses default flavor ("foss")
just build-foss

# Debug build (Play variant)
./gradlew assemblePlayDebug

# Debug build (FOSS variant)
./gradlew assembleFossDebug

# Release build (requires signing config)
./gradlew assemblePlayRelease assembleFossRelease

# Run tests
./gradlew testPlayDebugUnitTest :wear:testDebugUnitTest

# Lint and static analysis
just lint        # or: ./gradlew detekt lintPlayDebug lintFossDebug :wear:lintDebug

# Refactor baseline validation
just verify
```

## Architecture

The app is split into a core/feature module graph that mirrors the boundaries of its
sibling iOS client:

| Module | Responsibility |
| --- | --- |
| `:app` | Composition root, Compose UI, Android surfaces (Auto, Tile, Widget, shortcuts) |
| `:wear` | Standalone Wear OS app, Tile, complication, and phone → watch sync |
| `:cast` | On-demand Chromecast dynamic feature (Play flavor only) |
| `:benchmark` | Macrobenchmark & Baseline Profile generator |
| `:core:model` | Platform-neutral domain types (`Station`, `StationQuery`) |
| `:core:directory` | `RadioDirectory` boundary: radio-browser client, mirror rotation, caching, curated fallback |
| `:core:playback` | Playback policy: equalizer curves, buffer config, sleep timer restore, audio route, stream source |
| `:core:persistence` | Settings store, favourites/recents rules, station serialization |
| `:core:artwork` | iTunes Search album-art lookup and generated station monograms |
| `:libs:media3-timeshift` | DVR/time-shift Media3 `DataSource` (publishable) |
| `:libs:okhttp-streaming` | Streaming-tuned OkHttp client factory (publishable) |
| `:libs:notification-colors` | Shared media-notification accent color palette |
| `:libs:audio-levels` | Live level meter analysis, shared spec and golden vectors with iOS (publishable) |

See [`docs/architecture.md`](docs/architecture.md) for the design rationale.

## Nightly Builds

<div align="center">

**Development builds are automatically published on every commit to `main`**

[![Download Nightly](https://img.shields.io/badge/Download-Nightly%20Build-blue?style=for-the-badge&logo=android)](https://github.com/cascadiacollections/shoutkit-android/releases)

</div>

| Artifact | Description |
|----------|-------------|
| `app-play-release.aab` | Signed AAB for Play Store |
| `app-play-release-unsigned.apk` | Play release build with Crashlytics |
| `app-foss-release-unsigned.apk` | FOSS release build (no Google deps) |
| `app-play-debug.apk` | Debug build with LeakCanary + StrictMode |

## Requirements

- Android 7.0 (API 24) or higher
- Internet connection for streaming

## Privacy

The FOSS build (F-Droid and GitHub Releases, `com.cascadiacollections.sir.foss`) has no Firebase and no Play Install Referrer. Preferences stay on the device. See the [FOSS privacy policy](https://cascadiacollections.github.io/shoutkit-android/privacy/).

The Google Play build (`com.cascadiacollections.sir`) includes Firebase Analytics, Firebase Crashlytics, and a one-time Install Referrer read. See the [Play privacy policy](https://cascadiacollections.github.io/shoutkit-android/privacy/play/). What to enter in Play Console’s Data safety form is recorded in [docs/play-data-safety.md](docs/play-data-safety.md). The form itself is filled in by the maintainer, not from this repository.

## License

| Component | License |
|-----------|---------|
| App modules: `:app`, `:cast`, `:wear`, `:benchmark` | [GPL-3.0](LICENSE), with an [app store permission](LICENSE-EXCEPTION.md) |
| Libraries: `:core:*`, `:libs:*`, and `build-logic` | MIT (per-module `LICENSE` files) |

If you add a module, a `LICENSE` file in its directory makes it MIT. Without one, it inherits
GPL-3.0 from the root `LICENSE`. An MIT module must not depend on a GPL-3.0 one. CI checks this
in the `license-boundary` job (`.github/scripts/check-license-boundary.sh`).

[`REUSE.toml`](REUSE.toml) records the same split per path for [REUSE](https://reuse.software)
tools, with the license texts in `LICENSES/`. The same CI job runs `reuse lint`. An MIT module
outside `core/` and `libs/` needs its own entry there too.

The GPL-3.0 terms apply from version 1.3.0 onward. Releases up to and including 1.2.1 were
published under MIT, and those copies stay MIT. The Simplified Chinese translation
(`app/src/main/res/values-zh-rCN/`, #138) was contributed under MIT and keeps its MIT terms
inside the GPL-3.0 app. MIT is GPL-compatible, so no relicensing is needed for it.

The licenses don't cover the Shoutkit name and icon. See [TRADEMARK.md](TRADEMARK.md).

Copyright © 2026 Cascadia Collections

## Nightly APK

The [project site](https://cascadiacollections.github.io/shoutkit-android/) download button points at the newest signed FOSS nightly. The nightly workflow rewrites that link after each publish. You can also choose `shoutkit-android-nightly.apk` from the newest [Nightly Build](https://github.com/cascadiacollections/shoutkit-android/releases). Builds publish on pushes to main, daily at 10:23 UTC, and manual Actions runs. Enable installation from unknown sources, then open the APK. Nightlies use a persistent signing key so subsequent builds install as updates; switching from a store or locally signed build may require uninstalling first.

Maintainers: `NIGHTLY_KEYSTORE_BASE64` holds a persistent JKS with alias `androiddebugkey` and store/key password `android`. Preserve this secret to keep installed nightlies updateable. The workflow verifies signatures and publishes `SHA256SUMS`. Each build uses a unique tag because this repository enforces immutable releases, then updates the site download links to that tag.
