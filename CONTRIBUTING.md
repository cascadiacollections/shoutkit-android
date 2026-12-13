# Contributing

Thanks for helping out. See [README.md](README.md#building) for build and test commands, and
[SECURITY.md](SECURITY.md) for reporting vulnerabilities.

## Developer Certificate of Origin (DCO)

Sign off your commits:

```sh
git commit -s
```

This adds a `Signed-off-by:` trailer certifying the [Developer Certificate of
Origin](https://developercertificate.org): you wrote the change, or otherwise have the right to
submit it under the project's licenses. That keeps the copyright provenance clean, which is what
makes store distribution and any future relicensing possible, without a CLA.

## Licensing of contributions

By contributing, you agree your changes are licensed under the license of the module they touch:

- **GPL-3.0**, including the [app store permission](LICENSE-EXCEPTION.md), for `:app`, `:cast`,
  `:wear`, `:benchmark`, and anything else without its own `LICENSE` file.
- **MIT** for `:core:*`, `:libs:*`, and `build-logic` (each has its own `LICENSE` file).

The app store permission lets the official Google Play build, and any fork's store build, include
your contribution, as long as the source stays available under GPL-3.0. See the
[Licensing section of the README](README.md#license) for the full rule.

Contributions don't grant rights to the Shoutkit name or icon. See [TRADEMARK.md](TRADEMARK.md).

## Pull requests

- Keep PRs focused, and separate refactors from behavior changes.
- Run `just test` and `just lint` (or `just verify`) before pushing.

## Fuzz tests

Code that reads input the app does not control (stream metadata, playlists, backups, directory
and artwork responses, PCM) and the hand-written data structures have
[Jazzer](https://github.com/CodeIntelligenceTesting/jazzer) fuzz tests: the `*FuzzTest` classes
next to the ordinary unit tests in `:core:*` and `:libs:*`.
Each `@FuzzTest` states what must hold for every input, usually "never throws anything but the
documented failure" plus a round trip or a comparison against a simple reference model.

- **Every test run** replays the committed inputs in
  `src/test/resources/<package>/<Class>Inputs/<target>/` as plain regression tests, so
  `just verify` and CI cover them with no extra step.
- **`just fuzz`** runs coverage-guided fuzzing, one target at a time: `just fuzz 5m` gives each
  target five minutes, and `just fuzz 10m PlaylistCodec` only the targets matching that name. The
  generated corpus lands in `.cifuzz-corpus/` (ignored). The `Fuzz` workflow does the same every
  night and on demand.
- **A failure** saves the input as `crash-<hash>` in the target's inputs directory and prints how
  to reproduce it. Commit that file together with the fix, and add an ordinary unit test that
  states the bug in readable form.

A module opts in with the `sir.fuzz` convention plugin, which moves its unit tests onto the JUnit
Platform (JUnit 4 tests keep running through the Vintage engine) and adds Jazzer to the unit-test
classpath only, so nothing reaches a release artifact.

## Releasing

`versionCode` and `versionName` are literals in `app/build.gradle.kts`. F-Droid's `checkupdates`
reads them from that file at each `v*` tag (`UpdateCheckMode: Tags`, `AutoUpdateMode: Version`), so
the tag is the release.

1. In one commit on `main`, bump `versionName` (for example `1.3.0` → `1.4.0`) and increase
   `versionCode` by at least 1. It must never go down or repeat: Play and F-Droid both refuse it.
2. Add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` (at most 500 characters).
3. Merge it. A merge that changes `versionCode` is the only one that uploads to the Play internal
   track.
4. Tag that commit `v<versionName>` and push the tag. `release.yml` builds the signed FOSS APK,
   checks the tag matches `versionName`, and attaches the APK to the GitHub release.

Only `v<major>.<minor>.<patch>` tags count as releases. The `nightly-*` tags are ignored.
