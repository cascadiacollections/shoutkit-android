# Architecture

SIR is being restructured from a single-module app into a core/feature graph that
mirrors the package layout of its sibling iOS client, ShoutKit. The goal is parity of
*boundaries*, not of code: the same seams (station directory, playback policy,
persistence, design system) exist on both platforms so behaviour can be reasoned about
once.

## Module graph

```
:app                      composition root, Android surfaces (Auto, Tile, Widget, shortcuts)
├── :core:model           platform-neutral domain types (Station, StationQuery)
├── :core:directory       station catalogue boundary + radio-browser client
├── :core:playback        playback policy: equalizer, buffering, sleep timer, metadata,
│                         audio route, retry backoff, stream source and quality
├── :core:persistence     settings store, favourites/recents rules, station serialization
├── :core:artwork         iTunes Search album-art lookup, generated station monograms
├── :cast                 on-demand dynamic feature (Chromecast)
├── :libs:media3-timeshift    DVR/time-shift DataSource (publishable)
├── :libs:okhttp-streaming    streaming-tuned OkHttp client factory (publishable)
└── :libs:audio-levels        live level meter analysis, shared spec with iOS (publishable)

:wear                     Wear OS companion
:benchmark                macrobenchmark / baseline profiles
```

`core` modules are internal to this repo and free to change; `libs` modules are the
ones intended for external publication (see `library-extraction-plan.md`).

## `:core:model`

`Station` is the single station type used by the network layer, the UI and DataStore
persistence. Its `@SerialName`s intentionally match the radio-browser.info payload so
the API response and the user's saved-station blob share one schema — this is what
allowed the type to move out of `:app` without a data migration.

## `:core:directory`

`RadioDirectory` is the only thing the app knows about station discovery. Concrete
behaviour is assembled from decorators by `RadioDirectories.create()`:

```
CuratedFallbackDirectory( SnapshotRadioDirectory( CachingRadioDirectory( RadioBrowserDirectory ) ) )
```

- `RadioBrowserDirectory` — talks to radio-browser.info following its published
  guidance: a descriptive `User-Agent`, no single hard-coded server, and a
  `/json/url/{stationuuid}` report for every user click. URLs are built with
  `HttpUrl.Builder` (no hand-rolled escaping). Mirrors come from
  `DiscoveringMirrorProvider`, which reads `all.api.radio-browser.info/json/servers`
  once per process (24h TTL), shuffles the result per request, falls back to the
  hard-coded `RotatingMirrorProvider.DEFAULT_MIRRORS` when discovery fails, and always
  keeps `all.api.radio-browser.info` as the last resort.

  Each call makes at most three attempts (ShoutKit's `RetryPolicy`), each on the next
  mirror with a 350 ms × 2ⁿ backoff, inside a 30 s wall-clock budget. Failover applies
  to transport errors and to 5xx/408/429 (`HttpStatusException.isRetryable`). A decode
  error or another 4xx is a property of the request, so it fails identically on every
  mirror and stops at the first. The loop checks `ensureActive()` per iteration because
  OkHttp's `execute()` blocks and never observes cancellation on its own. A blank HTTP
  body is treated as a malfunction rather than "no results" — radio-browser answers an
  empty search with `[]`, so a blank body means the mirror is broken.

  Name search and genre browse both use `/json/stations/search` ordered by click count
  (`tagList` for genres, lowercase). `StationSearchFilters` (bitrate range, tag,
  country) are sent as query parameters and re-applied locally after decoding, with a
  missing value never counting as a mismatch. API results pass through
  `StationNameFormatter` (underscores, `[HD]`/`(128k)` clutter, whitespace; http
  favicons upgraded to https). `topTags` feeds the genre list from `/json/tags`.
- Click reporting is wired once, in `:app`: `SettingsRepository.stationSelections`
  fires for every `selectStation` — the one path every entry point (Browse/Library,
  Android Auto, shortcuts, deep links, voice search) uses to start a station, and one
  that resume/reconnect/retry never take — and `StationPlayReporter` turns it into a
  fire-and-forget `reportClick`, gated on the "Report plays to Radio Browser" setting
  (default on). Only radio-browser UUIDs are reported; bundled and imported stations
  are skipped.
- `CachingRadioDirectory` — short-TTL, LRU-bounded, in-memory. Only successful
  responses are stored, so an error never poisons the cache. Filters are part of the
  key; tags get a separate one-hour TTL; `reportClick` is never cached. Built once per process by
  `AppDirectory`, not per composition, so it survives rotation and back-navigation.
- `CuratedFallbackDirectory` — sits *outside* the cache so its results are never
  memoized. It converts a failure into bundled `CuratedStations`; an empty but
  successful response is passed through untouched, because "no such station" is a real
  answer and must not be masked. A failed `topTags` falls back to 18 bundled genres;
  `reportClick` has no fallback.
- `topStations`/`topTags` also take `forceRefresh`, used only by pull-to-refresh on the
  browse tab. `CachingRadioDirectory` skips the lookup (but stores a success, so the next
  ordinary call sees it), and `CuratedFallbackDirectory` passes a forced failure through
  instead of substituting bundled data — the caller already has stations on screen and
  keeps them, flagged "Showing stations from your last visit".

- `SnapshotRadioDirectory` — ShoutKit's `DirectoryDiscoverySnapshot`: the last successful
  discovery answers (`topStations` — the browse tab's 24 — and `topTags`) persisted as one
  JSON file (`DiscoverySnapshot`, `noBackupFilesDir/discovery-snapshot.json`), so a cold
  start paints the browse tab with no request and still shows real stations offline. Each
  section records its `limit` and save time, and the file a `schemaVersion`; a different
  limit, another schema or an undecodable file is a miss. Younger than 6 h is served with
  no request; older is served at once and revalidated in the background
  (stale-while-revalidate, one refresh per section at a time); `forceRefresh` always goes
  to the network. Only non-empty successes are stored. Search, genre browse and lookups
  pass through and are never persisted. `FileDiscoverySnapshotStore` writes a temp file,
  `fsync`s it and renames it over the old one, so a crash never leaves a truncated
  snapshot; the store is an interface, so the policy is tested on the JVM. It sits above
  the in-memory cache (a revalidation can reuse a response cached moments earlier) and
  below the curated fallback (bundled stations only when there is no snapshot at all).
  `AppDirectory.install` (first thing in `SirApp.onCreate`) supplies the file; without it
  the chain has no snapshot layer.

  A background success is announced on `RadioDirectory.discoveryUpdates` (empty by
  default; the other decorators forward it) and `SearchViewModel` swaps it into the grid
  and genre chips, so a stale snapshot is replaced on screen without a reload. A load that
  started before such an update and finished after it is not allowed to paint over it.
- `getStations(ids)` is a batched `byuuid?uuids=a,b,c` lookup (≤ 100 ids per request,
  radio-browser UUIDs only, all batches must succeed). It is never cached and has no
  fallback.

Ordering is owned by the factory rather than by call sites, so the chain can be
re-tuned in one place.

### Background refresh

`BackgroundRefreshWorker` (WorkManager, ShoutKit's `BackgroundRefreshController`) runs
`BackgroundRefresh` every 4 h on unmetered networks with the battery not low — ShoutKit
skips prefetch on cellular and Low Data Mode. It is enqueued with
`enqueueUniquePeriodicWork(KEEP)` from `SirApp.onCreate`. One pass force-refreshes
discovery (which updates the snapshot and anything on screen) and refreshes saved
stations with one batched `getStations` call; it never reports clicks. A pass in which
nothing succeeded retries with backoff, up to three times, then waits for the next period.

Saved stations are updated through `SettingsRepository.refreshSavedStations`, in one
DataStore transaction, by `SavedStationRefresh` (`:core:persistence`). There is no
"edited" flag, so the rule follows what the edit sheet can change: the name and URL are
never touched; `url_resolved`/`hls`/`bitrate`/`codec` are taken only while the directory
still lists the saved URL (an edited URL, or a station the directory moved, is left
alone — playback prefers `url_resolved`, so adopting it would play the stream the user
edited away from); artwork is only filled in when the saved one is blank. The current
selection is not rewritten, so playback never switches streams mid-listen.

## `:core:playback`

Pure policy extracted from `RadioPlaybackService`, which had grown to own ExoPlayer
setup, HTTP, wake locks, equalizer, sleep timer and media session in one class.

- `EqualizerPreset` carries its own gain curve, replacing a `when` block inside the
  service. `NORMAL` has a `null` curve, meaning literally 0 mB per band — deliberately
  not the midpoint of the range, which would be wrong on devices with an asymmetric
  `bandLevelRange`.
- `EqualizerCurves` does the band math with no dependency on
  `android.media.audiofx.Equalizer`, so it is covered by plain JVM tests.
- `PlaybackBufferConfig` turns the `DefaultLoadControl` magic numbers into validated,
  documented data (`LIVE_RADIO` is tuned for a ~64 kbps stream).
- `SleepTimerRestore` decides how a persisted deadline is restored after process
  death, independent of the service lifecycle: re-armed for exactly the time left, with the
  deadline itself unchanged. A timer that fires, is cancelled, or ends with the service
  (`onDestroy`) clears both the deadline and the chosen duration
  (`SettingsRepository.clearSleepTimer`), so the timer button no longer shows it as set.
  Ending with the service is intended: with nothing playing there is nothing to put to sleep.
- `StreamSourceResolver` decides what actually plays, with a fixed precedence:
  debug stream override > user-selected station > the quality-derived SIR URL. The
  service applies the result and no-ops when the URL is unchanged, so unrelated
  settings writes never interrupt playback.

  Both paths that can re-point the player — the service reacting to the persisted
  selection, and Media3 setting whatever `onAddMediaItems` returns — go through
  `adoptStreamSource`, which does the bookkeeping once and hands back the item. Whichever
  runs second sees an unchanged URL and no-ops, so the two cannot install differently
  built items. A selection change also forces playback to start: picking a station is a
  request to hear it, and a cold-launched player is prepared with `playWhenReady = false`,
  so inferring intent from "were we already playing" left the tap silent. Choosing the
  station that is *already* selected changes nothing the selection flow would emit, so the
  service also collects `SettingsRepository.stationSelections` (every `selectStation` call)
  and plays the selection: tapping the paused current station plays it.

  There is no stream-quality intent. All three `StreamQuality` values resolve to the same
  mount today, so the selector was removed from settings and the service action with it;
  the enum and its persisted value remain because the resolver reads them for the default
  stream.
- `StreamEndpoints` decides what the player opens for a station URL. Playback starts
  from `Station.streamUrl` — radio-browser's `url_resolved` when present, else `url` —
  and the endpoint is classified by path: `.m3u8` (or the directory's `hls` flag) is
  opened as HLS, a playlist (`.pls`, `.m3u`, `.xspf`, `.asx`/`.wax`/`.wvx`) is resolved
  once by the service (or the watch) through `PlaylistResolver`, and anything else plays
  directly. The resolver follows the browser extension's rules
  (shoutkit-browser-extension#287): a 64 KiB body cap, one 10 s deadline, nesting two
  levels deep, five entries tried in all, http(s) entries without credentials only,
  relative entries resolved against the playlist's final URL, and loops skipped.
  `PlaylistParsers` reads the four formats with bounded scans (no XML parser, no DTD), and
  HLS (`#EXT-X-` tags) is played as HLS, never read as a list. The entries become
  `StreamCandidates`: before anything has played, a failing entry hands over to the next
  without spending the reconnect budget; after the last, the budget's reconnect starts
  again from the first. A plain URL the player cannot read as audio is checked once for
  being an unnamed playlist (`/listen` served as `audio/x-scpls`, or HLS under a plain
  name). A failed or empty playlist falls back to the original URL. The resolved entries
  live as long as the selection, so reconnects re-prepare them instead of re-fetching; a
  new selection resolves again. In `:app`, `StreamMediaSourceFactory` keeps HLS off the
  time-shift buffer, which models a single continuous connection.
- `StationUrls` is the one rule for a station's address, however it arrives: the Add and
  Edit station fields, the custom stream setting, an imported M3U or PLS file, a favourites
  backup, and an absolute playlist entry. Until 2026-12-17 each had its own check (a
  `startsWith("http")`, `java.net.URI`, OkHttp), and `StationUrlRulesFuzzTest` (a
  differential port of ShoutKit's `url-rules` fuzz target, shoutkit#331) found addresses
  one took and another refused. The rule follows shoutkit#331 so that iOS, Android and
  the extension agree: http(s) with the authority written out (`http:///x` and `http:x`
  have none, though OkHttp reads a host into both); no white space, control, invisible
  format character (U+FEFF, U+200B) or backslash anywhere; no percent escape in the host
  as written, since OkHttp decodes `%41.example` into `a.example`; a host OkHttp reads and
  reads again from its own printed form (#391); and every `xn--` label decoding to text
  OkHttp writes back as that label, so `xn--a.example` is refused and
  `xn--bcher-kva.example` kept. Credentials are allowed in a saved station and refused in
  a playlist entry, read percent-encoded. Two differences from iOS are OkHttp's, not
  choices: an IPv6 zone (`[fe80::1%25en0]`), which iOS keeps, and a label like
  `xn--l(-0fu`, which iOS and the extension keep, are refused, because OkHttp cannot open
  either and a station saved with one could never play. `LogRedaction.urlsIn` ends a URL
  at white space only (OkHttp writes `'` in a path and `"` in a host as they are), and
  `LogRedaction.DropFragment` takes the fragment off a request before the debug HTTP
  logger, since OkHttp writes a fragment's spaces as they are.

  Radio-Browser records take the same rule (`:core:directory` depends on `:core:playback`
  for it). Before, a record only needed a non-blank address, so one with
  `https://xn--a.example/` was listed, played and saved as a favourite whose backup then
  would not restore. `RadioBrowserDirectory` now drops a record whose `streamUrl` (the
  trimmed `url_resolved`, or `url` when that is blank) is not a station address, one record
  at a time, as it drops a nameless one. A good `url` does not rescue a bad `url_resolved`,
  which is the address played. Lookups by UUID apply it too, so a background refresh never
  writes such an address into a favourite. `sir://` links carry only a station id; an imported
  station's id embeds its address, but the link only looks it up among saved and recent
  stations and never plays the address as given, so links have no address to check. `StationUrlRulesFuzzTest` reads each address as
  a record through the real client too, beside a well-formed record that must survive: the
  record is kept exactly when `StationUrls` takes the address, and a kept one survives the
  Add station field, a backup, and its own favourite saved, backed up and restored.
- `StreamMetadataResolver` interprets ICY metadata. Stations routinely emit a constant
  placeholder title instead of the current track, so the resolver knows which titles and
  artists are static and reports whether anything user-visible actually changed — the
  service then rebuilds the notification only when it must.

  It is also where the raw wire value is turned into a track. Media3 passes `StreamTitle`
  through untouched — `IcyInfo.populateMediaMetadata` sets `title` and never `artist` — so
  `IcyMetadataParser` splits the pair and `SongTitleFilter` decides whether the result is
  plausibly a song at all. Both are ports of ShoutKit's equivalents and both are pure
  string logic, so the dialects (classic ICY, broadcaster HLS, Triton cue metadata, and
  iHeart's cue block nested inside a classic ICY field) are covered by plain JVM tests.
  A rejected update is dropped rather than blanked, so the last good track stays on screen.

  Tracks are read from the timed metadata (`Player.Listener.onMetadata`), never from
  `onMediaMetadataChanged`. Media3 gives a `MediaItem`'s own metadata precedence over the
  stream's, and both the phone and the watch title their items with the station, so a
  `StreamTitle` never reaches `player.mediaMetadata`; once the service publishes the
  resolved track to the item, `onMediaMetadataChanged` reports that track, and reading it
  again would split "Artist - Song - Live" a second time. `TimedStreamMetadata` holds that
  rule for both services (the one Media3 call, `populateFromMetadata`, stays in each), and
  `StreamConfig` the default stream's placeholder title and artist.
- `StreamFailure` types why a stream stopped and whether retrying it can help, so a station
  answering 404 fails immediately instead of holding a wake lock through the whole backoff.
  The Media3 half of the mapping lives in `:app` (`PlaybackFailureMapping`) because this
  module deliberately has no player dependency; the policy — which kinds are retryable, and
  that 408/429/5xx are the exceptions to "a 4xx is permanent" — is tested here without one.
  The service also publishes the current failure to its controllers as session extras
  (`PlaybackFailureExtras`, encoded by `StreamFailureCodes`) with a flag saying whether a
  reconnect is pending, because a `PlaybackException` loses its HTTP cause crossing the
  session and a stall give-up is not a player error at all. `RadioViewModel` turns that
  into the status badge (Connecting… / Reconnecting… / Live / the failure's short text),
  ShoutKit's long error copy, and the play button's action (Play / Pause / Cancel / Retry).
  Only playback the listener asked for is recovered or reported: a cold launch prepares the
  last station paused, and offline that prepare fails — it is ignored (no reconnect, no
  extras), and the UI likewise shows neither buffering nor a failure while `playWhenReady`
  is false, so a paused, never-started stream reads as idle with a Play button.
- `StreamRecovery` + `ReconnectBudget` are the one recovery layer, ShoutKit's
  `PlaybackController+Recovery`: a retryable failure gets up to **3** reconnects at 2 s, 4 s
  and 8 s (`RetryBackoff`), each shown as "Reconnecting…" with the last track kept on
  screen, then the failed state with Retry (which starts a fresh budget). Permanent
  failures fail at once. Media3's load-error retries are switched off
  (`StreamLoadErrorHandlingPolicy`, `LOAD_RETRIES_PER_CONNECTION = 0`), so one drop costs
  at most four connection attempts and 14 s of backoff instead of the two layers multiplying.
- `StallCeiling` gives up on a stream stuck in `STATE_BUFFERING` for **30 s**: the player is
  stopped (releasing its locks) and the failure is `Stalled`, offered as Retry.
- `PausedRelease` drops the connection after **10 minutes** paused (including a cold-start
  prepare nobody played): the service calls `stop()` keeping the item, so Media3 lets the
  notification go idle, and the next play — from any controller — rejoins the live edge
  fresh. Pure timer policy on an injected clock; playing again cancels it.
- `FinishedBroadcastPolicy` tells a broadcast that genuinely finished (not live, not dynamic,
  known duration — an hourly newscast file) from a live stream whose server hung up. A live
  end is a drop and goes through the reconnect budget; a finished broadcast stops, paused at
  the start so play replays it, or — with Settings → Playback → "Loop finished broadcasts"
  (`SettingsRepository.loopFinishedBroadcasts`, default off) — repeats via `REPEAT_MODE_ONE`.
- `AudioRoutePolicy` is the noisy/resume state machine. Pausing on
  `ACTION_AUDIO_BECOMING_NOISY` is mandatory; resuming when the route returns is only
  correct if *we* paused. The claim is released when playback **starts** again, from
  `onIsPlayingChanged` — the one point every transport converges on, so the notification,
  the mini player, Auto, Wear and Bluetooth are all covered. Releasing it on the pause
  transition instead would be self-defeating: the route-loss pause is itself a pause, so
  it would cancel the claim it exists to protect. An explicit stop clears it too, since
  stopping never produces a start event.
- `RetryBackoff` holds the reconnect schedule (2s doubling, capped at 8s, 3 attempts).
- `PlaybackLocks` pairs the partial wake lock with the WiFi lock. Both acquires are
  idempotent — double-acquiring corrupts the refcount and leaks the lock past playback,
  which surfaces as battery drain rather than a crash.

`audioplayer-dependency-synergies.md` catalogues which playback policy is worth porting
from ShoutKit's `AudioPlayer`-backed engine, and which of it Media3 already owns — where
the work is to delete our own rather than write more.

## `:core:artwork`

Now Playing artwork, as ShoutKit's `AlbumArtLookup` does it.

- `ITunesSearch` builds the request (`term=<artist title>&media=music&entity=song&limit=1`
  in the device's two-letter storefront, `US` otherwise) and reads the answer: the first
  result's `artworkUrl100` rewritten from `100x100bb` to `600x600bb`, plus its
  `trackViewUrl` for "Open in Apple Music".
- `AlbumArtLookup` performs it over OkHttp with a descriptive `User-Agent` and an 8 s call
  timeout, memoising hits *and* misses per case-insensitive (artist, title) in a 128-entry
  LRU. Transport errors, HTTP errors and unreadable bodies are not cached.
- `StationMonogram` is the placeholder for a station without usable artwork: up to two
  initials, on a hue derived from the station id (FNV-1a, so it is stable everywhere).

The lookup runs in `RadioPlaybackService` (`AlbumArtResolver`), not in a ViewModel, so the
notification, lock screen, Auto and Wear get the art with no UI alive. The result is set
as the session `artworkUri` and mirrored into metadata extras for the phone UI. It is gated
on the "Fetch album artwork" privacy setting (default on): when off, no request is made.

## `:core:persistence`

Collection rules for saved and recently-heard stations, kept out of
`SettingsRepository` so they are testable without DataStore or Robolectric.

- `StationCodec` encodes/decodes station lists to the single JSON blob DataStore
  stores. Because `Station`'s serial names match the radio-browser payload, existing
  `saved_stations` values decode unchanged — no migration was needed.
- `StationCollections` owns the ordering and de-duplication rules: favourites are
  append-only and keyed by station id; recents are most-recent-first, de-duplicated by
  id and capped, so replaying a station moves it to the top rather than duplicating it.
- `SettingsRepository` is the only DataStore-aware layer. `selectStation` writes the
  selection and the recents entry in a single transaction so the two can never diverge.
  It also owns `StreamQuality` and `StreamConfig`, which moved here from `:app` so that
  nothing in the settings layer depends on the application module.

- `RecentShelfStore` is the slice of `SettingsRepository` behind "Hide from Recently Played"
  (recents plus a persisted set of hidden ids). `StationCollections.recentShelf` takes the
  newest five *before* removing hidden ones, so hiding leaves a gap rather than pulling an
  older station up. A hidden station is hidden from every recents surface: the phone's Your
  Stations on the listen tab, the Android TV
  Recent shelf, Android Auto's Your Stations and Recently Played, and the recents sent to
  Wear, and the "Your Stations" group of a search (`RadioBrowserUiState.shownRecentStations`).
  Shortcuts (saved stations) and Cast show no recents, so they need no filter. The listen
  tab offers the action on any tile that is on those lists, a saved one included: it stays on
  the phone's grid (it is saved) and leaves the others.
  Hiding never touches the recents themselves (the Library's history keeps the station);
  `selectStation` un-hides a station when it is played again, in the same transaction, and
  prunes hidden ids that have fallen out of the recents.

- `TrackHistoryRepository` persists Recently Heard — every ICY track resolved by
  `RadioPlaybackService`, up to 1000, newest first — in its own `track_history` DataStore
  file, so a track change never rewrites the settings file and a settings toggle never
  rewrites the history. The service records it, not a ViewModel, so history accrues with no
  UI alive. A track counts only if it came from the selected station's stream: while a new
  station's playlist is fetched the old stream keeps playing, and its tracks are dropped
  rather than filed under the new station. `HeardTracks` owns the rules: consecutive repeats on the same station merge
  (refreshing the timestamp, as ShoutKit does) and the list is capped. `TopTracks` ranks the
  history for the Library (this week / month / all time, ≥1 play, ties to the most recent).
- `FavoritesBackupCodec` reads and writes ShoutKit's favourites backup
  (`{"schemaVersion":1,"favorites":[…]}`), so saved stations move between iOS and Android.
  Both apps key stations by radio-browser's `stationuuid`; import merges by id and appends.
  Favourites are user-ordered: `StationCollections.moveFavorite`/`reorderFavorites` reorder
  in one transaction, and new favourites still append.

The DataStore instance is tracked against its owning application context rather than
through the `preferencesDataStore` property delegate. The delegate caches against the
first context it ever sees, which is correct in production but wrong under Robolectric,
where a test class can get a fresh Application and a fresh files directory — the cached
store would then write through a directory that no longer exists, and its tests would hang
until they timed out.

Exactly one store is held at a time. When a different Application appears, the previous
store's scope is cancelled before the replacement is built: DataStore only releases its
claim on the file when that scope completes, so skipping the cancel leaves two stores
contending for one file. An earlier attempt used a `WeakHashMap` keyed by context, which
looked self-bounding but was not — the cached value's `produceFile` lambda closes over the
very context used as its key, so no entry was ever weakly reachable and no scope was ever
cancelled.

Note for tests: DataStore does real IO on real threads, so `runTest`'s virtual clock
skips past it and turbine times out. Use `runBlocking` with direct `.first()` /
`StateFlow.value` reads, and reset the keys under test in `@Before` — the DataStore
file is shared across tests in a class.

## UI

`:app` hosts a four-tab shell (`SirAppShell`): listen, browse, library and settings.
The shell owns the scaffold, so the navigation bar and the mini player survive tab
changes; each tab contributes content only. The mini player is hidden on the listen tab
while the player card is on screen; once the card has scrolled out of sight (a long list, a
large text size) the mini player stands in for it, and a tap on it scrolls the card back.
Every tab but browse has a title
bar; browse's search field is its top bar (the screen sets a pane title so a screen reader
still announces it). The listen tab's bar actions (share, track history, overflow) keep
their places, so none of them moves under a thumb as the track changes: Share sends the track
while one is playing ("Now playing on Shoutkit: …") and otherwise the station ("Listen to …
on Shoutkit"), and the overflow always opens (its one entry, "Open in Apple Music", is
disabled until the track's page is known).

Screens are still in `:app` rather than in `:feature:*` modules. `SettingsContent` is
bound to the Cast dynamic feature, the playback service and `BuildConfig.DEBUG`, and the
browse and library screens share one `RadioBrowserViewModel`; extracting them today would
relocate that coupling rather than remove it. The screens are already split into
content-only composables (`ListenScreen`, `BrowseScreen`, `LibraryScreen`,
`SettingsContent`), which is the prerequisite for the move.

The listen tab is where the app opens, and it is built for resuming: a compact player card
(artwork, status, station and track, the play button) over "Your Stations", the listener's
saved stations in their own order followed by the recently played ones that are not saved
(`RadioBrowserViewModel.yourStations`, the same `AutoBrowseTree.yourStations` rule Android
Auto uses, minus stations hidden with "Hide from Recently Played"). The list is the first 24
saved stations and then recently played ones, 24 tiles in all, or more where that would
leave fewer than five tiles for recently played stations (29 at most): a tile's menu is the
only place a station can be hidden from the recently played lists, and a station just
played should be one tap away even when it is saved past the 24th. A tile plays on one tap.
The tiles keep their places for one visit of the screen (`SettledOrder`), so playing one does
not shuffle the grid under the listener's thumb, and a station hidden and brought back with
Undo returns to its place; the real order shows the next time the tab is opened or the app
comes back from the background. The current station's tile has an outline and a glyph at the
corner of its artwork for what it is doing (level bars, a pause mark, dots while connecting,
a warning in the error colour), with the words in its TalkBack state: colour alone does not
carry it. The card is `primaryContainer` while the stream is live and a neutral surface
otherwise. Its text block is as tall as two lines of name over two of track whatever it
holds, and its artwork is as tall as that block under the status row, so the card is the same
height for every station and state and the grid under it does not move when a tile is tapped
or a stream fails. A failure message is never cut and never takes a line from the name: where
it needs a third line (a phone about 360 dp wide, or a larger text size) the card grows by
that line.

A listener with fewer than four stations of their own also gets up to six Popular Stations
tiles under them (`wantsListenSuggestions`, `HeldSuggestions`), from the browse tab's
`SearchViewModel` (one request for both tabs, none at all for a listener who has stations).
They too are held for the visit: one that is played stays where it is, selected, instead of
moving up among the listener's own, and they do not vanish when the fourth station is
reached. A new listener whose only stations are ones just played there is told they "will be
here next time", since the empty sentence would otherwise go on promising what has
visibly not happened. "Find stations" at the foot of the grid opens browse with the search field focused.

The grid has as many columns as fit (two on a phone, four on a tablet held upright). At a
font scale of 1.3 or more it is one column on a phone, tile artwork is inset, and the card
puts a small artwork beside the status with the name and track at full width. In a window at
least 600 dp wide and wider than it is tall (a phone or tablet on its side) the card sits
beside the grid.

The browse tab is for finding and discovering. Idle, it shows the genre chips (the first
eight, wrapping, with "More genres" for the rest: nothing scrolls sideways; the directory's
popular tags that are not genres, such as countries and languages, follow the rest under
"Places and other tags") and a Popular
Stations grid (`topStations(24)`, `GridCells.Adaptive(100.dp)`: three across on a phone from
360 dp wide, rows at large text), in one `LazyVerticalGrid` under a `PullToRefreshBox`. A popular tile names
the station and its genre (`GenreCuration.primaryGenre`: the first tag that is a genre, or
nothing); the tile of the station that is on carries the same state glyph as on the listen
tab. While the device is offline (`rememberIsOffline`) the grid, and any search results kept
from earlier, say they are from the last visit, and a search that fails says the connection
is why. The chips are the directory's top tags put
through `GenreCuration`, an allow-list that drops countries, languages and filler such as
"music" and folds spellings such as "1980s" into one genre. Tiles are single merged semantics
nodes whose long-press menu entries are repeated as custom accessibility actions.

A typed name is someone looking for a station they have in mind, so the results are ordered
for that: the listener's own saved and recent stations that match come first, under "Your
Stations" (`SearchRanking.localMatches`; they need no network, so they are offered while the
directory is asked and when it cannot be reached), then the directory's, with names that
start with or contain the query ahead of names that are keyword lists (`SearchRanking.rank`).
Genre results keep the directory's order.

Browse search state lives in its own `SearchViewModel` (search-as-you-type with a 300 ms
debounce, genre browse via `stationsByTag`, in-memory `StationSearchFilters`), so the
browse tab only borrows `RadioBrowserViewModel` for play/save. Every request goes through
one `collectLatest` pipeline, and a generation counter guards each write, so a directory
call that completes after being superseded can never repaint the screen.

### Live level meter

Now Playing's bars are real levels from the audio being played, not an animation. The analysis
lives in the MIT `:libs:audio-levels` module and follows the iOS repo's
[audio levels spec](https://github.com/cascadiacollections/shoutkit/blob/main/docs/audio-levels-spec.md):
24 log bands from a 1024-point FFT, tilted +3 dB/octave, smoothed with fast-rise/slow-fall
ballistics. Both clients pass the spec's golden vectors, so they draw the same bars.

- **Tap.** `RadioPlaybackService` builds its player with `LiveAudioLevels.renderersFactory`,
  whose `DefaultAudioSink` runs a `TeeAudioProcessor`. The tee hands decoded PCM to a process-wide
  `AudioTapPluginSet`; with nothing subscribed it returns after checking the set is empty. The
  service and the UI share a process, so no IPC is needed.
- **Consumer.** `LiveLevelMeter` collects `LiveAudioLevels.levels` only while the stream is live
  and the screen is started. Collection adds a meter to the set and cancellation removes it, so
  the FFT runs only while the bars are visible.
- **Where.** Three places: the listen tab's player card (9 bars folded from the same frames
  with `AudioLevels.resampled`, no caps, 44 x 18 dp, beside the Live badge: a sign of life, not
  the subject of the screen), the mini player (5 bars, 22 x 16 dp, only while live and not at
  large text sizes), and the Android TV banner
  (24 mirrored bars with peak caps, 260 x 32 dp). The mini player is hidden on the listen tab
  while the card is on screen, so normally one meter runs at a time.
- **Drawing.** Per the spec's "Drawing (UI)" section, each frame first goes through `AutoGain`
  (reference starts at 0.3, jumps to the loudest band, decays 0.15/s, never below 0.3; each band
  is `min(1, band / reference)`), because stream loudness varies by 10 dB or more. Bars and caps
  are then drawn at `level^0.6` of the height, so typical 0.1–0.4 levels don't read as a dotted
  line.
- **At rest.** Paused, buffering, failed, or no frame for 500 ms (Cast took over): the bars ease
  to zero over 600 ms (frame-to-frame steps take 120 ms) and the peak caps reset.
- **When hidden.** Settings → Playback → Show visualizer (on by default), or the system's animator
  duration scale at 0 ("Remove animations"). Battery saver does not stop it: on iOS, gating on
  Low Power made the meter look broken, and the work is small.
- **Latency.** The tee sits before the `AudioTrack` buffer, so bars lead the sound by that
  buffer's depth (a few hundred ms at most). Not compensated yet; the ballistics hide most of it.

## Distribution flavors

The `distribution` dimension has two flavors, `play` and `foss`. They are not a
packaging detail — they partition which features exist at all.

| | `play` | `foss` |
|---|---|---|
| Firebase Analytics / Crashlytics | yes | no |
| Play Core (`feature-delivery-ktx`) | yes | **no** |
| `androidx.mediarouter` | yes | **no** |
| `:cast` dynamic feature | installable on demand | not offered |
| Chromecast row in settings | shown | **absent** |
| Wearable Data Layer (phone → watch station sync) | yes | **no** (inert stub) |
| Install Referrer | yes | **no** |

Everything else — playback, directory, persistence, Auto, tile, widget — is identical.

Cast is the whole of the difference, and it is structural rather than conditional.
Split installation is a Play Store service, so a FOSS build can never obtain the module;
shipping the client anyway put a proprietary dependency in the APK and gave FOSS users a
toggle whose install could not succeed.

`CastFeatureManager` and `CastDeviceDetector` therefore live in `src/play` and `src/foss`
as two implementations of one public API. Shared code in `src/main` names them without a
flavor check and the active source set decides which it gets. The FOSS pair is inert: the
manager reports `CastModuleState.Unavailable` permanently and the detector never reports a
receiver.

`Unavailable` is deliberately distinct from `Failed`. A failure invites a retry; this is a
permanent property of the build, and it is the signal `SettingsContent` uses to omit the
Chromecast row entirely rather than render a disabled switch.

Play-only tests live in `src/testPlay`; `src/testFoss` holds `FossCastPartitionTest`,
which fails if the Play implementations are ever moved back into `main`. Both flavors'
unit tests run in CI and in `just verify` — the FOSS variant is a shipped artifact and
had never been tested before this split.

Known gap: `dynamicFeatures` is declared once in the `android {}` block and AGP has no
per-flavor form of it, so `:cast` is still attached to every variant. This does not affect
`assembleFossRelease` — the artifact published to GitHub Pages — because feature code is
not part of the base APK. A FOSS *bundle* would still carry it.

## Platform surfaces

Android Auto, the quick-settings tile, the Glance widget and the Wear app all read from
the same core APIs as the phone UI rather than assuming the SIR stream is what is
playing.

- **Android Auto** browses a root of three browsable categories, which Auto shows as
  tabs (ShoutKit CarPlay's "Your Stations" and "Top Stations", plus "Recently Played"):
  *Your Stations* is the SIR stream, then saved stations in the user's order, then
  recently played stations that are not saved (max 25 stations); *Recently Played* is the
  recents list (max 25); *Top Stations* is `topStations(12)` through the directory chain,
  so it is answered from the discovery snapshot offline and is an empty tab — never an
  error — on failure. Recents hidden from the phone's shelf are hidden here too. The rules
  (order, de-duplication, caps, paging, root-children limit) are pure functions in
  `AutoBrowseTree`; `AutoLibrary` renders them as `MediaItem`s (artwork URI, "Genre ·
  N kbps" subtitle, media id = station id) and sets the root extras: playable items as a
  grid, Recently Played as a list, search supported. The root-children limit Auto sends
  in its root hints is remembered per browser and caps the categories.

  Choosing any item goes through `onAddMediaItems` (Media3's default `onSetMediaItems`
  delegates to it), which resolves the id from saved stations, recents, Top Stations and,
  for a radio-browser UUID found nowhere else, `getStation`. It then calls
  `selectStation` — the same persisted selection the phone UI writes, so the surfaces
  stay in sync, the choice survives a service restart, and recents/play reporting see
  it. The SIR stream item (and any id that cannot be resolved) clears the selection.
  `onSearch`/`onGetSearchResult` answer the car's search: saved stations whose name
  matches, then the directory's name search, 20 at most. Voice "play X" still arrives
  through `onSetMediaItems` with a search query, as before.
- **Voice and shortcut actions** — ShoutKit's Siri shortcuts "What's playing on Holmdel"
  and "Favorite this station in Holmdel". Android has no "ask an app" intent, so each is a
  static app shortcut plus an App Actions capability in `res/xml/shortcuts.xml`. The
  built-in intent catalogue has nothing that fits either (`GET_THING` is a search), so both
  are custom intents (`custom.actions.intent.WHATS_PLAYING` / `FAVORITE_CURRENT_STATION`,
  query patterns in `strings.xml`) next to the existing `actions.intent.PLAY_MEDIA`. Both
  open a headless activity (translucent, nothing drawn, excluded from recents, an explicit
  action each so Assistant and `adb` can reach them):
  - *What's playing?* — `NowPlayingAnnounceActivity` connects a `MediaController`
    asynchronously, builds a `NowPlayingAnnouncement` (pure, JVM-tested) from the session
    metadata and speaks it with `TextToSpeech` ("Now playing *title* by *artist* on
    *station*" / "*station* is playing" / "Nothing is playing"), with a Toast, then finishes.
    It holds `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` while speaking, so ExoPlayer ducks the
    radio rather than pausing it. A resolved track replaces the session title and artist, so
    the service also publishes the station name (`EXTRA_STATION_NAME`) and whether the
    artist is real (`EXTRA_HAS_RESOLVED_ARTIST`) as metadata extras. If the service is not
    running (`RadioPlaybackService.isRunning`), nothing can be playing and it is not bound —
    binding would create it and prepare a stream only to say so.
  - *Favorite this station* — `FavoriteCurrentStationActivity` calls
    `SettingsRepository.favoriteSelectedStation()`, which reads the selection and writes
    favourites in one transaction under `FavoriteCurrentStation`'s rules (`:core:persistence`):
    add-only, so saying it twice never unsaves; the app's own stream (a `null` selection) and
    a selection with no id or stream are no-ops with their own Toast. The service is neither
    started nor bound for the write.
  - *Notification heart.* The media notification (and lock screen, and any controller)
    gets a Media3 `CommandButton` heart from `updateCustomLayout()`, filled when the selected
    station is in My Stations, absent for the app's stream. It sends the
    `ACTION_TOGGLE_FAVORITE` session command, which toggles through the same repository
    call; a collector over the selection and favourites redraws it whoever changed them.
    Once any layout has been published an empty one is sent too, so a heart never outlives
    its station.
  - *Shortcut slots.* The launcher's per-activity limit counts static and dynamic shortcuts
    together, so `StationShortcuts` gives the station shortcuts what is left after the three
    static ones (`STATIC_SHORTCUT_COUNT`, checked against the XML by `StaticShortcutsTest`).
- **Quick-settings tile** takes its subtitle from the media session metadata, so it
  follows a directory station and ICY title updates. It falls back to the app's station
  name when no controller is connected.
- **Quick Play widget** (Glance) plays one favourite: the station pinned per widget in
  `QuickPlayConfigActivity` (its own Glance state), or the first saved station.
  `QuickPlaySelection` (`:core:persistence`) decides what a tap does — select-and-play
  when that station isn't current, otherwise play/pause — and which icon to show. The tap
  is a suspending `ActionCallback` that sends the service an intent; nothing blocks on a
  controller future. `QuickPlayWidgetUpdater` re-renders it (debounced `updateAll`) when
  playback, the selection or the favourites change, and only runs while a widget is
  placed; the service's one hook is publishing `isPlaying` to it.
- **Wear** is a standalone player and does not share a session with the phone; the SIR
  stream comes from `StreamConfig.DEFAULT_STREAM_URL` in `:core:playback`. As in
  ShoutKit's watch app, the phone tells the watch what it last played:
  - *Phone → watch sync (Play flavor only).* `WearStationPublisher` (`src/play`) is started
    from `SirApp` like the other app-scoped collectors. It runs `WatchStationSyncer`
    (`src/main`, pure and unit-tested) over `SettingsRepository.selectedStation` and
    `recentStations`: the pair is combined into a `WatchStationPayload`
    (`{"last": Station?, "recents": [Station…≤10]}`), de-duplicated and debounced (1 s), and
    each settled value is put as one urgent Data Layer `DataItem` at `/sir/stations`
    (`DataMap` key `payload`). The wire format — path, key, cap and a total decoder that
    turns anything unreadable into an empty payload — is `WatchStationSync` in
    `:core:model`, shared by both ends. Phones without Play services, or without the Wear OS
    companion (`ApiException`), simply skip the write. The FOSS flavor ships an inert stub
    with the same API (`isSupported = false`), and `FossWearSyncPartitionTest` fails if the
    Wearable client ever reaches its classpath.
  - *Watch side.* `StationSyncListenerService` (a `WearableListenerService` filtered to
    `/sir/stations`) stores the payload in `WatchStationStore` (one SharedPreferences value,
    so the tile and complication can read it synchronously) and asks the tile and the
    complication to re-render. `WearActivity` also pulls the current item on launch, since
    the listener only hears changes.
  - *UI.* Now Playing, then Stop while something plays, then a Recent Stations
    `ScalingLazyColumn`: the SIR stream first, then the last-played station and the recents
    (`WearStations.list`). Tapping one sends `WearPlaybackService` `ACTION_PLAY_STATION`
    with the station; the service maps it with `WearStations.mediaItem` (resolved stream
    URL, HLS MIME type when the directory flags it — `media3-exoplayer-hls` is on the
    watch — and the station name as title and station). `ACTION_STOP` stops and leaves the
    foreground.
  - *Track titles.* As on the phone, the service reads the stream's track from its timed
    metadata, resolves it with `StreamMetadataResolver`, and publishes it to the item
    (`WearStations.withTrack`: the track as title, its artist as artist, flagged in the
    metadata extras). The media notification shows it from the session; `WearNowPlaying`
    reads it back for the watch app, and the tile takes only the station from it.
  - *"Play last".* `PlayLastComplicationService` (SHORT_TEXT with the name abbreviated to
    seven characters, or SMALL_IMAGE) and a "Play <station>" row on the tile both open
    `WearActivity` with `EXTRA_PLAY_LAST`, which starts `ACTION_PLAY_LAST` — the activity,
    being in the foreground, may start the foreground service on every API level. With
    nothing synced yet it plays the SIR stream.
  - *applicationId.* The Data Layer only delivers between apps with the **same package
    name and signing key**. `:wear` therefore uses the Play phone app's applicationId,
    `com.cascadiacollections.sir` (it was `com.cascadiacollections.sir.wear`, which never
    shipped). The foss phone flavor is `com.cascadiacollections.sir.foss` and does not
    ship the Wearable client, so the watch stays on the Play id. The wear namespace, and
    so its `R` class and Kotlin packages, stays `.wear`. Debug builds share the local
    debug keystore, so sync works between debug installs; a release Wear build must be
    signed with the phone's release key.

## Verification

`just verify` is the gate for this refactor: it assembles the FOSS debug variant, runs
the app, Wear and every `:core` unit test suite, and runs lint with
`warningsAsErrors`. Run it after each extraction step.
