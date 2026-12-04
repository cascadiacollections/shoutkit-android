# Benchmarks

`:benchmark` holds a cold start benchmark (`StartupBenchmark`) and the baseline profile
generator (`BaselineProfileGenerator`). Both need a device or emulator, unlocked and awake.

## Running them beside an installed copy of the app

A run installs the app's `benchmark` build and removes it afterwards. By default that is the
Play build, `com.cascadiacollections.sir`: on a phone that already has the app, the run
installs over it and then uninstalls it, data included. Point the run at the FOSS build
instead, which is a separate package:

```sh
./gradlew :benchmark:connectedBenchmarkAndroidTest \
  -Psir.benchmark.flavor=foss \
  -Pandroid.testInstrumentationRunnerArguments.sirPackage=com.cascadiacollections.sir.foss \
  -Pandroid.testInstrumentationRunnerArguments.class=com.cascadiacollections.sir.benchmark.StartupBenchmark
```

`sir.benchmark.flavor` picks which build of the app is installed; `sirPackage` tells the tests
which package to start. They must name the same build.

Results are written under
`benchmark/build/outputs/connected_android_test_additional_output/benchmark/connected/<device>/`
(`*-benchmarkData.json`, plus a Perfetto trace per start).

## Android 17

Macrobenchmark 1.5.0 cannot read start-up times on Android 17: every `StartupBenchmark` test
fails with "Error with query". 1.6.0-alpha03 can, which is why the module is on an alpha.
Checked on a Pixel 10 (2026-12-03).
