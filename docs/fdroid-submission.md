# Submitting ShoutKit to F-Droid

Status on 2026-11-25: not listed. F-Droid builds and signs the F-Droid package itself.
The application id is `com.cascadiacollections.sir.foss`, a separate install from the Play
app (`com.cascadiacollections.sir`). `f-droid.org/packages/com.cascadiacollections.sir.foss/`
returns 404, fdroiddata has no `metadata/com.cascadiacollections.sir.foss.yml`, and neither
fdroiddata merge requests nor the RFP tracker mention the app.

The recipe is [`docs/fdroid/com.cascadiacollections.sir.foss.yml`](/docs/fdroid/com.cascadiacollections.sir.foss.yml).
It builds the `foss` flavor. Listing text, the icon and screenshots come from
`fastlane/metadata/android/en-US/` in this repository. F-Droid scans that directory in the
app's own checkout and attaches what it finds to the metadata id, so the `.foss` suffix does
not need its own fastlane tree. This repo has no per-id layout (`fastlane/metadata/android/<id>/`
is not used). fdroidserver's scan of `fastlane/metadata/android/<locale>/` at the repo root
is what publishes the listing for `com.cascadiacollections.sir.foss`.

## What the recipe does to the source

F-Droid only builds `:app` in the `foss` flavor. `prebuild` installs
`platforms;android-37.1` with `sdkmanager`, the platform package `compileSdk` 37.1 needs
(`gradle/libs.versions.toml`, #353). bauhaus-android's recipe installs that same package.

Before building, the recipe also removes the modules and build lines that exist only for the
Google Play build, so F-Droid's scanner finds no reference to Google Play services or Firebase:

- deletes the `cast`, `wear` and `benchmark` modules and their `include(...)` lines;
- deletes the Foojay toolchain resolver plugin line from `settings.gradle.kts`;
- deletes the Google services and Crashlytics plugin lines from both build files;
- deletes the `dynamicFeatures` line and every `"playImplementation"` dependency.

None of this changes the FOSS APK (see #306). The Foojay `sed` only deletes a matching line.
If that line is already gone, the `plugins` block is left empty, which is valid. F-Droid signs
the APK. The application id stays `com.cascadiacollections.sir.foss`
(`applicationIdSuffix = ".foss"`), a separate install from the Play app.

## Version and commit

`versionName`, `versionCode`, `CurrentVersion` and `CurrentVersionCode` are `1.4.0` and `513`.
That is the release to tag `v1.4.0`. It contains `applicationIdSuffix = ".foss"` (added in
`dacf863`), so the built application id is `com.cascadiacollections.sir.foss`.

`commit` is the placeholder `0000000000000000000000000000000000000000`. Replace it with the full
40-character hash of the `v1.4.0` tag after that tag is pushed. A short hash or the tag name
fails the build. The owner cuts the release. This tree does not tag one and does not publish one.

## Submit the merge request

1. Tag `v1.4.0` (CONTRIBUTING.md, "Releasing"), then replace the `commit` placeholder with that
   tag's full 40-character hash. `versionName`, `versionCode`, `CurrentVersion` and
   `CurrentVersionCode` are already `1.4.0` and `513`.
2. Fork <https://gitlab.com/fdroid/fdroiddata> and create a branch named
   `com.cascadiacollections.sir.foss`. Never commit to `master`.
3. Copy the recipe to `metadata/com.cascadiacollections.sir.foss.yml` in the fork.
4. Check it locally with fdroidserver
   (`pip install git+https://gitlab.com/fdroid/fdroidserver.git`):

   ```bash
   fdroid readmeta
   fdroid rewritemeta com.cascadiacollections.sir.foss
   fdroid lint com.cascadiacollections.sir.foss
   fdroid checkupdates com.cascadiacollections.sir.foss
   fdroid build -v -l com.cascadiacollections.sir.foss
   ```

   `rewritemeta` should leave no diff and `lint` should print nothing. `build` needs the Android
   SDK. You can skip it and let the fork's CI pipeline build instead. F-Droid signs the APK
   its build produces.
5. Commit as `New app: ShoutKit`, push the branch and wait for the fork's pipeline to pass.
6. Open a merge request against `fdroid/fdroiddata` `master`, titled `New app: ShoutKit`, and
   fill in the "App inclusion" template. Points reviewers ask about:
   - License: the app is GPL-3.0-only with an additional permission for app stores
     (`LICENSE-EXCEPTION.md`); the `core` and `libs` modules are MIT.
   - The FOSS build has no Google Play services, Firebase, analytics or crash reporting.
   - Network use: Radio Browser (free, community-run) for the directory, and Apple's iTunes
     Search for album art, which is why the recipe declares `NonFreeNet`.
   - The application id is `com.cascadiacollections.sir.foss`, so the F-Droid package installs
     beside Play. F-Droid signs the build.
7. Answer review comments on the merge request. After it merges, the app appears on
   f-droid.org with the next index update, usually within a few days.

## After it is listed

- Set `fdroid` in `window.SHOUTKIT_LINKS` (`docs/index.html`) to
  `https://f-droid.org/packages/com.cascadiacollections.sir.foss/`. The F-Droid button on the site
  stays hidden until then.
- New versions need nothing further on the F-Droid side: `checkupdates` picks up each `vX.Y.Z`
  tag, as long as `versionCode` and `versionName` in `app/build.gradle.kts` keep moving up.
  F-Droid builds and signs each update from the tag.

## What was and was not verified

The `sed` commands were applied to the Gradle files on `main` at `1.4.0` / `513`. They still
delete the `cast`, `wear` and `benchmark` includes, the Foojay plugin line, the Google services
and Crashlytics plugin lines (including `pluginManager.apply(...)`), the `dynamicFeatures` line,
and every `"playImplementation"` dependency, including Install Referrer. With `cast`, `wear` and
`benchmark` removed, no Gradle file the build still sees references the Google services plugin,
Crashlytics, Play services, Play feature delivery, or Install Referrer.

`fdroid build` has not been run: `commit` is a placeholder until `v1.4.0` is tagged. After the
hash is filled in, run `fdroid build` (or the fork's CI) once before asking for review.

If the scanner still flags the Google entries in `gradle/libs.versions.toml`, delete those lines
in `prebuild` too.
