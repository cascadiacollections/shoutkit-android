# Agent notes

Build, test, and contribution rules live in [README.md](README.md#building) and
[CONTRIBUTING.md](CONTRIBUTING.md). This file adds the headless Compose preview
workflow used to check UI without a device or emulator.

## Build and test

```bash
./gradlew assemblePlayDebug assembleFossDebug :wear:assembleDebug
./gradlew testPlayDebugUnitTest testFossDebugUnitTest :wear:testDebugUnitTest
```

`:app` is flavored (`play` / `foss`). Always name the variant; a plain `:app` debug
task looks for `debug` and fails.

## Headless Compose previews

Install [Android CLI](https://developer.android.com/tools/agents/android-cli):

```bash
# Linux
curl -fsSL https://dl.google.com/android/cli/latest/linux_x86_64/install.sh | bash

# macOS
brew tap android/tap && brew install android-cli
```

List `@Preview` functions. Pass the variant explicitly — `:app@playDebug` or
`:app@fossDebug` for the phone/TV app, `:wear@debug` for Wear. Plain `:app` fails
looking for `debug`.

```bash
android preview list :app@playDebug --format=json
android preview list :wear@debug --format=json
```

Render previews to `build/previews` (gitignored). Do not commit the PNGs or JSON.

```bash
android preview render :app@playDebug --fqn=<fqn> --output=build/previews --component-tree
android preview render :wear@debug --fqn=<fqn> --output=build/previews --component-tree
```

Add `--daemon` for fast repeat renders of the same module.

Preview composables use fixed fixture data and the app theme. Keep them free of
network, database, and runtime playback dependencies.
