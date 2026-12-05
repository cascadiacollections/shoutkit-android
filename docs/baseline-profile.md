# Baseline profile

`app/src/main/baseline-prof.txt` lists the classes and methods a cold start and a first look
around the app use. ART compiles them when the app is installed, before it has run. The file is
generated, not written by hand; the Compose, Media3 and other libraries add their own profiles
at build time.

## Regenerating it

Regenerate after a change to what start-up runs (a new first screen, a new library on the
start-up path). It needs a device or emulator on API 33 or later, unlocked and awake.

```sh
./gradlew :benchmark:connectedBenchmarkAndroidTest \
  -Psir.benchmark.flavor=foss \
  -Pandroid.testInstrumentationRunnerArguments.sirPackage=com.cascadiacollections.sir.foss \
  -Pandroid.testInstrumentationRunnerArguments.class=com.cascadiacollections.sir.benchmark.BaselineProfileGenerator
cp "benchmark/build/outputs/connected_android_test_additional_output/benchmark/connected/<device>/BaselineProfileGenerator_generateBaselineProfile-startup-prof.txt" \
  app/src/main/baseline-prof.txt
```

The two `foss` arguments point the run at the FOSS build, which installs beside a phone's own
copy of the app (`com.cascadiacollections.sir`) and is removed afterwards. Without them the run
targets the Play build's package, and installs over it.

The run starts the app cold, passes the welcome screen, opens each tab and starts and stops the
stream (`BaselineProfileGenerator`). It finds controls by their English labels.

## What it is worth

Pixel 10, Android 17, the `fossBenchmark` build (release, minified), `am start -W` cold starts,
32 per row, verify-only and profile-compiled runs interleaved (2026-12-03):

| Build | Compiled | Mean | Median |
|---|---|---|---|
| Hand-written profile (before) | verify only | 139.8 ms | 140 ms |
| Hand-written profile (before) | speed-profile | 120.7 ms | 118.5 ms |
| Generated profile | verify only | 142.0 ms | 141.5 ms |
| Generated profile | speed-profile | 114.2 ms | 113 ms |

So a profile is worth about 20% of a cold start on this phone, and most of that comes from the
libraries' own profiles: the generated app profile adds about 6 ms (5%) over the hand-written
one, against a spread of 9 ms between runs. The tabs and the start of playback are in the
profile too; their effect was not measured.

`StartupBenchmark` (see [benchmarks.md](benchmarks.md)) with the generated profile, same phone,
5 cold starts each, time to initial display: no compilation 199.4 ms median, baseline profile
172.6 ms, full compilation 193.2 ms. It was not run with the hand-written profile.
