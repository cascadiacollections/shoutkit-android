package com.cascadiacollections.sir

import android.Manifest
import android.app.PendingIntent
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.PlaybackStatsListener
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.cascadiacollections.android.media3.timeshift.PlaybackMode
import com.cascadiacollections.android.media3.timeshift.TimeShiftController
import com.cascadiacollections.android.media3.timeshift.TimeShiftDataSource
import com.cascadiacollections.sir.core.directory.search
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.FavoriteCurrentStation
import com.cascadiacollections.sir.core.persistence.HeardTrack
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.core.persistence.StationCollections
import com.cascadiacollections.sir.core.persistence.TrackHistoryRepository
import com.cascadiacollections.sir.core.playback.AdBreakDetector
import com.cascadiacollections.sir.core.playback.AdBreakMuter
import com.cascadiacollections.sir.core.playback.AdBreakSignal
import com.cascadiacollections.sir.core.playback.AudioRoutePolicy
import com.cascadiacollections.sir.core.playback.EndOfStreamAction
import com.cascadiacollections.sir.core.playback.EqualizerCurves
import com.cascadiacollections.sir.core.playback.EqualizerPreset
import com.cascadiacollections.sir.core.playback.FinishedBroadcastPolicy
import com.cascadiacollections.sir.core.playback.LogRedaction
import com.cascadiacollections.sir.core.playback.PausedRelease
import com.cascadiacollections.sir.core.playback.PlaybackBufferConfig
import com.cascadiacollections.sir.core.playback.PlaybackLocks
import com.cascadiacollections.sir.core.playback.PlaylistResolution
import com.cascadiacollections.sir.core.playback.RawStreamMetadata
import com.cascadiacollections.sir.core.playback.RecoveryDecision
import com.cascadiacollections.sir.core.playback.ServiceNetworkResume
import com.cascadiacollections.sir.core.playback.SleepTimerRestore
import com.cascadiacollections.sir.core.playback.StallCeiling
import com.cascadiacollections.sir.core.playback.StreamCandidates
import com.cascadiacollections.sir.core.playback.StreamConfig
import com.cascadiacollections.sir.core.playback.StreamEndpoint
import com.cascadiacollections.sir.core.playback.StreamEndpoints
import com.cascadiacollections.sir.core.playback.StreamFailure
import com.cascadiacollections.sir.core.playback.StreamMetadata
import com.cascadiacollections.sir.core.playback.StreamMetadataResolver
import com.cascadiacollections.sir.core.playback.StreamRecovery
import com.cascadiacollections.sir.core.playback.StreamSource
import com.cascadiacollections.sir.core.playback.StreamSourceResolver
import com.cascadiacollections.sir.core.playback.StreamUrlKind
import com.cascadiacollections.sir.core.playback.TimedStreamMetadata
import com.cascadiacollections.sir.notificationcolors.NotificationAccentColor
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch

/**
 * Foreground [MediaLibraryService] owning ExoPlayer playback, Media3 session and Android Auto
 * browse tree serving, ICY metadata parsing, reconnect backoff, equalizer, sleep timer,
 * spatial audio, and live PCM tapping.
 */
class RadioPlaybackService : MediaLibraryService() {

    private var mediaSession: MediaLibrarySession? = null
    private var player: ExoPlayer? = null
    private val audioManager: AudioManager by lazy { getSystemService(AudioManager::class.java) }
    private var isNoisyReceiverRegistered = false
    private var isRouteReceiverRegistered = false
    private val audioRoutePolicy = AudioRoutePolicy()

    // The one reconnect budget (3 attempts: 2s, 4s, 8s). Media3 retries nothing underneath
    // it — see StreamLoadErrorHandlingPolicy — so the two can no longer multiply.
    private val recovery = StreamRecovery()

    // Play request → first audio, logged at debug level and shown in Settings' debug section.
    private val timeToFirstAudio = TimeToFirstAudio(nowMs = SystemClock::elapsedRealtime)
    private val stallCeiling = StallCeiling()
    private var reconnectRunnable: Runnable? = null

    // Drops the connection after ten minutes paused; play then rejoins the live stream fresh.
    private val pausedRelease = PausedRelease(clock = SystemClock::elapsedRealtime)
    private var pausedReleaseRunnable: Runnable? = null

    // Once the reconnect budget gives up on a dropped connection, waits (up to ten minutes)
    // for the network to come back and resumes. Listens to the network only while waiting.
    private val networkResume by lazy {
        ServiceNetworkResume.create(this, sleepTimerHandler, onResume = ::resumeAfterNetworkReturn, logTag = TAG)
    }

    // Settings → Playback → "Loop finished broadcasts" (finite media only; live streams rejoin).
    private var loopFinishedBroadcasts = false

    // Settings → Playback → "Skip or mute ad breaks" (HLS segment filtering + ICY auto-mute).
    @Volatile
    private var skipAdBreaksEnabled = false
    private val adBreakMuter = AdBreakMuter(clock = SystemClock::elapsedRealtime)
    private var adBreakSafetyRunnable: Runnable? = null
    private var lastHlsAllAds = false

    // Settings → Spatial Audio, applied to the player now and to any player built later
    private var spatialAudioEnabled = false

    // Locks to keep device active during playback
    private var playbackLocks: PlaybackLocks? = null

    // Current stream metadata from ICY headers
    private val metadataResolver = StreamMetadataResolver(
        staticTitles = StreamConfig.DEFAULT_STREAM_STATIC_TITLES,
        staticArtists = StreamConfig.DEFAULT_STREAM_STATIC_ARTISTS
    )
    private var streamMetadata = StreamMetadata()
    private val currentTrackTitle: String? get() = streamMetadata.trackTitle
    private val currentArtist: String? get() = streamMetadata.artist
    private val currentStation: String? get() = streamMetadata.station

    // Sleep timer
    private val sleepTimerHandler = Handler(Looper.getMainLooper())
    private var sleepTimerRunnable: Runnable? = null

    // When the running sleep timer is due, on SystemClock.elapsedRealtime; see resyncSleepTimer.
    private var sleepTimerDeadlineMs = 0L

    // Equalizer
    private var equalizer: Equalizer? = null
    private var currentEqualizerPreset: EqualizerPreset = EqualizerPreset.NORMAL

    // A custom curve and a named preset are mutually exclusive; this flag says which of
    // currentEqualizerPreset / currentCustomEqualizerBands is currently in effect.
    private var isUsingCustomEqualizerBands: Boolean = false
    private var currentCustomEqualizerBands: List<Float> = emptyList()

    // Reading the saved equalizer; cancelled by a choice made before it has been read.
    private var equalizerRestore: Job? = null

    // Generated ourselves in onCreate so the equalizer can be constructed without racing
    // renderer initialization. Media3's C.AUDIO_SESSION_ID_UNSET is @UnstableApi and is
    // defined as this exact constant, so using the platform one keeps the property
    // declaration free of an opt-in requirement.
    private var audioSessionId: Int = AudioManager.AUDIO_SESSION_ID_GENERATE

    // Settings and coroutine scope
    private val settingsRepository: SettingsRepository by lazy { SettingsRepository(this) }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // Android Auto's browse tree, search and id resolution.
    private val autoLibrary: AutoLibrary by lazy {
        AutoLibrary(
            context = this,
            savedStations = { settingsRepository.savedStations.first() },
            recentStations = { settingsRepository.recentStations.first() },
            hiddenRecentIds = { settingsRepository.hiddenRecentStationIds.first() },
            directory = { AppDirectory.instance }
        )
    }

    // Per-browser root-children limit from the root hints, and the last search answered,
    // so onGetSearchResult does not repeat the request onSearch just made.
    private val rootChildrenLimits = ConcurrentHashMap<MediaSession.ControllerInfo, Int>()
    private val lastSearch =
        ConcurrentHashMap<MediaSession.ControllerInfo, Pair<String, List<MediaItem>>>()

    // Current stream URL and HLS flag (may be a directory station or a debug override). Used
    // to tell whether a selection actually changed; what the player opens is currentEndpoint,
    // which differs when the URL is a playlist.
    private var currentStreamUrl: String = DEFAULT_STREAM_URL
    private var currentStreamIsHls: Boolean = false

    // What the player is actually pointed at for currentStreamUrl: one of candidates. Kept
    // for the life of the selection, so reconnects re-prepare it and never re-fetch the playlist.
    private var currentEndpoint: StreamEndpoint = StreamEndpoint(DEFAULT_STREAM_URL)

    // Every stream currentStreamUrl resolved to (a playlist's entries), tried in order until
    // one plays; a single entry for a plain stream URL.
    private var candidates: StreamCandidates = StreamCandidates.of(currentEndpoint)

    // The station URL whose failure was last checked for being an unnamed playlist, so a
    // station is probed at most once per selection.
    private var probedStreamUrl: String? = null

    // The most recent source anything asked to adopt. A playlist fetch suspends, so an
    // older request can finish after a newer one; it must not win.
    private var requestedStreamUrl: String = DEFAULT_STREAM_URL
    private var requestedStreamIsHls: Boolean = false

    // In-flight or finished playlist resolution, keyed by the URL it is for, so the
    // selection collector and onAddMediaItems resolving the same station share one fetch.
    private var endpointResolution: Pair<String, Deferred<List<StreamEndpoint>>>? = null

    private val playlistFetcher by lazy {
        StationPlaylistFetcher(StreamingHttpClientProvider.client, USER_AGENT)
    }

    // Follows a playlist station URL to its streams. A seam so tests can hold the fetch open.
    @VisibleForTesting
    internal var resolvePlaylist: suspend (String) -> List<StreamEndpoint> = { playlistFetcher.resolve(it) }

    // Reads a station URL that failed to play as audio as a playlist; see probeForPlaylist.
    @VisibleForTesting
    internal var probePlaylist: suspend (String) -> PlaylistResolution = { playlistFetcher.resolution(it) }

    // Display title for the current stream; null falls back to the bundled station name
    private var currentStationTitle: String? = null

    // ShoutKit's rejoin fade: silent while stopped, ramped up on every start
    private val volumeFader by lazy { VolumeFader(serviceScope) { player?.volume = it } }

    // Directory id of the current stream (null for the app's own stream), for track history
    private var currentStationId: String? = null

    // Cover art for the current track (iTunes Search), gated on the privacy setting
    private val albumArt by lazy {
        AlbumArtResolver(serviceScope, settingsRepository.fetchAlbumArtwork, AppAlbumArt::lookup) {
            publishResolvedMetadata()
            recordHeardArtwork()
        }
    }

    // The notification heart: null while the current stream cannot be saved (the app's own
    // stream), else whether the selected station is in My Stations.
    private var favoriteState: Boolean? = null

    // Whether a custom layout has ever been published, so a now-empty one is still sent
    // (to take a stale heart down) but an empty one is never the first.
    private var hasPublishedCustomLayout = false

    // The typed failure last published to controllers as session extras (see reportFailure)
    private var reportedFailure: StreamFailure? = null
    private var reportedFailureRetrying = false

    // Persisted Recently Heard history, recorded here so it accrues without any UI alive
    private val trackHistoryRepository: TrackHistoryRepository by lazy {
        TrackHistoryRepository(this)
    }

    // DVR time-shift buffer
    private val timeShift = TimeShiftController(REPLAY_BUFFER_SIZE, STREAM_BYTES_PER_SEC)
    private var playbackMode: PlaybackMode = PlaybackMode.Live

    private val audioBecomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY != intent?.action) return
            if (audioRoutePolicy.onBecomingNoisy(isPlaying = player?.isPlaying == true)) {
                player?.pause()
            }
        }
    }
    private val audioRouteRestoredReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                AudioManager.ACTION_HEADSET_PLUG -> {
                    val state = intent.getIntExtra("state", 0)
                    if (state == 1) resumeIfPausedByNoisy()
                }

                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(
                        BluetoothProfile.EXTRA_STATE,
                        BluetoothProfile.STATE_DISCONNECTED
                    )
                    if (state == BluetoothProfile.STATE_CONNECTED) resumeIfPausedByNoisy()
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        isRunning = true
        val context = this

        // Media3's own provider owns the channel, foreground promotion/demotion, and
        // POST_NOTIFICATIONS handling (media-session notifications are exempt by policy).
        // The seek-back-action override this used to need is gone: SEEKBACK_ENABLED is
        // false, and once it lands, updateCustomLayout()'s CommandButtons are picked up
        // automatically without any provider customization. createNotification() is
        // final, so the brand accent color — shared with Wear via NotificationAccentColor
        // — is applied in the addNotificationActions() hook instead, the one point the
        // provider hands back its NotificationCompat.Builder.
        setMediaNotificationProvider(
            object : DefaultMediaNotificationProvider(
                context,
                NotificationIdProvider { NOTIFICATION_ID },
                CHANNEL_ID,
                R.string.notification_channel_name
            ) {
                override fun addNotificationActions(
                    mediaSession: MediaSession,
                    mediaButtons: ImmutableList<CommandButton>,
                    builder: NotificationCompat.Builder,
                    actionFactory: MediaNotification.ActionFactory
                ): IntArray {
                    NotificationAccentColor.applyTo(builder)
                    return super.addNotificationActions(mediaSession, mediaButtons, builder, actionFactory)
                }
            }
        )

        // Load settings asynchronously
        serviceScope.launch {
            applyStreamSource(resolveStreamSource())

            // Restore sleep timer if it was active before process death. Re-armed for exactly
            // the time left, and the persisted deadline is left as it is.
            val firesAt = settingsRepository.sleepTimerFiresAt.first()
            if (firesAt > 0L) {
                val remainingMs = SleepTimerRestore.remainingMillis(
                    firesAtEpochMillis = firesAt,
                    nowEpochMillis = System.currentTimeMillis()
                )
                if (remainingMs != null) {
                    armSleepTimer(remainingMs)
                    Log.d(TAG, "Restored sleep timer: ${remainingMs / MS_PER_SECOND}s remaining")
                } else {
                    // Timer already expired — clear persisted value
                    settingsRepository.clearSleepTimer()
                }
            }
        }

        equalizerRestore = restoreEqualizer()

        albumArt.start()

        serviceScope.launch {
            settingsRepository.spatialAudioEnabled.distinctUntilChanged().collect { enabled ->
                spatialAudioEnabled = enabled
                player?.setAudioAttributes(SpatialAudio.audioAttributes(enabled), true)
            }
        }

        serviceScope.launch {
            settingsRepository.loopFinishedBroadcasts.collect { enabled ->
                loopFinishedBroadcasts = enabled
                applyRepeatMode()
            }
        }

        observeSkipAdBreaks()

        // Keep the notification heart in step with the selection and My Stations, whoever
        // changed them (the heart itself, the phone UI, a shortcut, Assistant).
        serviceScope.launch {
            combine(settingsRepository.selectedStation, settingsRepository.savedStations) {
                    selected,
                    saved
                ->
                if (FavoriteCurrentStation.isFavoritable(selected)) {
                    FavoriteCurrentStation.isSaved(selected, saved)
                } else {
                    null
                }
            }
                .distinctUntilChanged()
                .collect { state ->
                    favoriteState = state
                    updateCustomLayout()
                }
        }

        // Choosing the station that is already selected writes nothing new, so the collector
        // below never hears of it: tapping the paused current station in My Stations or on a
        // shelf, or opening its sir://station link, sat silent. Every selectStation call is
        // announced here, and a choice is always a request to hear the station.
        serviceScope.launch {
            SettingsRepository.stationSelections.collect { playSelection() }
        }

        // React to the user picking a different station while the service is alive
        serviceScope.launch {
            settingsRepository.selectedStation
                .drop(1)
                .collect {
                    // A selection change is always a deliberate user action — tapping a
                    // station, or "back to SIR" — so it starts playback rather than
                    // silently re-pointing a stopped player.
                    applyStreamSource(resolveStreamSource(), startPlayback = true)
                }
        }

        // Initialize wake locks to prevent device sleep during playback
        playbackLocks = PlaybackLocks(this)

        val bufferConfig = PlaybackBufferConfig.LIVE_RADIO
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                bufferConfig.minBufferMs,
                bufferConfig.maxBufferMs,
                bufferConfig.bufferForPlaybackMs,
                bufferConfig.bufferForPlaybackAfterRebufferMs
            )
            .setPrioritizeTimeOverSizeThresholds(bufferConfig.prioritizeTimeOverSizeThresholds)
            .build()

        // OkHttp client optimized for live audio streaming
        val okHttpClient = StreamingHttpClientProvider.client

        // OkHttp data source for better HTTP performance (HTTP/2, connection reuse)
        val httpDataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
            .setDefaultRequestProperties(
                buildMap {
                    put("Icy-MetaData", "1") // Request ICY metadata
                    put("User-Agent", USER_AGENT)
                }
            )

        // Bandwidth meter for adaptive streaming (though this stream is fixed bitrate)
        val bandwidthMeter = DefaultBandwidthMeter.Builder(context)
            .setResetOnNetworkTypeChange(true)
            .build()

        // Time-shift data source wraps OkHttp for DVR-style replay
        val timeShiftFactory = TimeShiftDataSource.Factory(httpDataSourceFactory, timeShift)

        // Rewind is currently disabled. Read directly in that mode so a paused
        // player backpressures the source instead of a background reader dropping
        // bytes when its replay buffer fills. Dropping bytes can misalign ICY
        // metadata boundaries and corrupt AAC decoding on resume.
        // HLS always reads directly because it consists of separate segment requests.
        val mediaSourceFactory = StreamMediaSourceFactory(
            progressive = DefaultMediaSourceFactory(context).setDataSourceFactory(
                if (SEEKBACK_ENABLED) timeShiftFactory else httpDataSourceFactory
            ),
            hls = HlsMediaSource.Factory(httpDataSourceFactory)
                .setPlaylistParserFactory(
                    AdSkippingHlsPlaylistParserFactory(
                        isEnabled = { skipAdBreaksEnabled },
                        onAllAdsPlaylist = ::onHlsAllAdsPlaylist
                    )
                )
        ).setLoadErrorHandlingPolicy(StreamLoadErrorHandlingPolicy())

        // Generate the audio session id ourselves so it's available immediately,
        // avoiding a race with renderer initialization (player.audioSessionId can
        // be C.AUDIO_SESSION_ID_UNSET right after prepare()).
        //
        // generateAudioSessionId() reports failure as AudioManager.ERROR, which is not a
        // usable session id. Fall back to UNSET so the player generates its own; the
        // equalizer then skips attaching rather than binding to an invalid session.
        val generatedAudioSessionId = audioManager.generateAudioSessionId()
            .takeIf { it != AudioManager.ERROR }
            ?: C.AUDIO_SESSION_ID_UNSET
        if (generatedAudioSessionId == C.AUDIO_SESSION_ID_UNSET) {
            Log.w(TAG, "generateAudioSessionId() failed; equalizer will be unavailable")
        }
        audioSessionId = generatedAudioSessionId

        // Create optimized ExoPlayer
        // The renderers factory tees decoded PCM to the Now Playing level meter (LiveAudioLevels).
        val exoPlayer = ExoPlayer.Builder(context, LiveAudioLevels.renderersFactory(context))
            .setLoadControl(loadControl)
            .setBandwidthMeter(bandwidthMeter)
            .setMediaSourceFactory(mediaSourceFactory)
            .setSeekBackIncrementMs(SEEK_BACK_INCREMENT.inWholeMilliseconds)
            .setAudioAttributes(
                SpatialAudio.audioAttributes(spatialAudioEnabled),
                true // Handle audio focus automatically
            )
            .setHandleAudioBecomingNoisy(false) // We handle this manually for more control
            .setWakeMode(C.WAKE_MODE_NETWORK) // Keep CPU and network active
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF // Live stream doesn't repeat
                playWhenReady = false // Don't auto-play on creation
                volume = 0f // The first start fades in like every later one (VolumeFader)
            }
        player = exoPlayer

        // Builder has no audio-session setter, so assign the pre-generated id on the player,
        // before the first prepare() so the renderer adopts it. Kept out of the apply block
        // above because lint does not carry this method's opt-in into that lambda.
        exoPlayer.setAudioSessionId(generatedAudioSessionId)

        exoPlayer.setMediaItem(buildMediaItem())

        // Create media library session before adding listeners (to avoid null pointer in callbacks)
        mediaSession = MediaLibrarySession.Builder(
            context,
            exoPlayer,
            object : MediaLibrarySession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo
                ): MediaSession.ConnectionResult {
                    // The service is exported for Android Auto; see ControllerPolicy.
                    if (!ControllerPolicy.isAllowed(
                            controllerPackage = controller.packageName,
                            ownPackage = context.packageName,
                            isTrusted = controller.isTrusted,
                            isSystemSurface = session.isMediaNotificationController(controller) ||
                                session.isAutomotiveController(controller) ||
                                session.isAutoCompanionController(controller)
                        )
                    ) {
                        Log.w(TAG, "Rejecting media controller ${controller.packageName}")
                        return MediaSession.ConnectionResult.reject()
                    }
                    // Allow play/pause/seek-back; disable other seeking for live radio
                    val availableCommands =
                        MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                            .remove(Player.COMMAND_SEEK_FORWARD)
                            .remove(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                            .remove(Player.COMMAND_SEEK_TO_MEDIA_ITEM)
                            .remove(Player.COMMAND_SEEK_TO_NEXT)
                            .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
                            .remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                            .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                            .build()
                    val availableSessionCommands =
                        MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                            .add(SessionCommand(ACTION_SEEK_BACK, android.os.Bundle.EMPTY))
                            .add(SessionCommand(ACTION_GO_LIVE, android.os.Bundle.EMPTY))
                            .add(SessionCommand(ACTION_TOGGLE_FAVORITE, android.os.Bundle.EMPTY))
                            .build()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                        .setAvailablePlayerCommands(availableCommands)
                        .setAvailableSessionCommands(availableSessionCommands)
                        .build()
                }

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: android.os.Bundle
                ): ListenableFuture<SessionResult> {
                    when (customCommand.customAction) {
                        ACTION_SEEK_BACK -> {
                            if (!SEEKBACK_ENABLED) {
                                return Futures.immediateFuture(
                                    SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                                )
                            }
                            if (!timeShift.seekBack(SEEK_BACK_INCREMENT)) {
                                return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
                            }
                            playbackMode = PlaybackMode.TimeShifted
                            flushPlayer()
                            updateCustomLayout()
                            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                        }

                        ACTION_GO_LIVE -> {
                            if (!SEEKBACK_ENABLED) {
                                return Futures.immediateFuture(
                                    SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                                )
                            }
                            timeShift.goLive()
                            playbackMode = PlaybackMode.Live
                            flushPlayer()
                            updateCustomLayout()
                            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                        }

                        // The heart: toggles the selected station in My Stations. The
                        // favourite-state collector redraws the button once the write lands.
                        ACTION_TOGGLE_FAVORITE -> return serviceScope.future {
                            when (settingsRepository.favoriteSelectedStation(toggle = true)) {
                                is FavoriteCurrentStation.Outcome.Added,
                                is FavoriteCurrentStation.Outcome.Removed,
                                is FavoriteCurrentStation.Outcome.AlreadySaved ->
                                    SessionResult(SessionResult.RESULT_SUCCESS)

                                FavoriteCurrentStation.Outcome.DefaultStream,
                                FavoriteCurrentStation.Outcome.NothingSelected ->
                                    SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                            }
                        }
                    }
                    return super.onCustomCommand(session, controller, customCommand, args)
                }

                // Android Auto browsing. The tree itself (Your Stations / Recently Played /
                // Top Stations, ids, caps) lives in AutoLibrary + AutoBrowseTree.
                override fun onGetLibraryRoot(
                    session: MediaLibrarySession,
                    browser: MediaSession.ControllerInfo,
                    params: MediaLibraryService.LibraryParams?
                ): ListenableFuture<LibraryResult<MediaItem>> {
                    // Auto announces how many root children it can show as tabs (4).
                    // Remembered per browser: onGetChildren's params are not the root hints.
                    params?.extras
                        ?.getInt(MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT, 0)
                        ?.takeIf { it > 0 }
                        ?.let { rootChildrenLimits[browser] = it }
                    val rootParams = MediaLibraryService.LibraryParams.Builder()
                        .setExtras(autoLibrary.rootExtras())
                        .setOffline(params?.isOffline ?: false)
                        .setSuggested(params?.isSuggested ?: false)
                        .setRecent(params?.isRecent ?: false)
                        .build()
                    return Futures.immediateFuture(LibraryResult.ofItem(autoLibrary.rootItem(), rootParams))
                }

                override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
                    rootChildrenLimits.remove(controller)
                    lastSearch.remove(controller)
                }

                override fun onGetChildren(
                    session: MediaLibrarySession,
                    browser: MediaSession.ControllerInfo,
                    parentId: String,
                    page: Int,
                    pageSize: Int,
                    params: MediaLibraryService.LibraryParams?
                ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = serviceScope.future {
                    val children = autoLibrary.children(parentId, rootChildrenLimits[browser])
                    if (children == null) {
                        LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                    } else {
                        LibraryResult.ofItemList(AutoBrowseTree.page(children, page, pageSize), params)
                    }
                }

                override fun onGetItem(
                    session: MediaLibrarySession,
                    browser: MediaSession.ControllerInfo,
                    mediaId: String
                ): ListenableFuture<LibraryResult<MediaItem>> = serviceScope.future {
                    autoLibrary.item(mediaId)?.let { LibraryResult.ofItem(it, null) }
                        ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                }

                // Search in the car (typed or "search for…" by voice). Media3 expects the
                // result count via notifySearchResultChanged, then asks for the items.
                override fun onSearch(
                    session: MediaLibrarySession,
                    browser: MediaSession.ControllerInfo,
                    query: String,
                    params: MediaLibraryService.LibraryParams?
                ): ListenableFuture<LibraryResult<Void>> {
                    serviceScope.launch {
                        val results = autoLibrary.search(query)
                        lastSearch[browser] = query to results
                        session.notifySearchResultChanged(browser, query, results.size, params)
                    }
                    return Futures.immediateFuture(LibraryResult.ofVoid())
                }

                override fun onGetSearchResult(
                    session: MediaLibrarySession,
                    browser: MediaSession.ControllerInfo,
                    query: String,
                    page: Int,
                    pageSize: Int,
                    params: MediaLibraryService.LibraryParams?
                ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = serviceScope.future {
                    val results = lastSearch[browser]?.takeIf { it.first == query }?.second
                        ?: autoLibrary.search(query)
                    LibraryResult.ofItemList(AutoBrowseTree.page(results, page, pageSize), params)
                }

                // Selecting a station in the car goes through the same persisted
                // selection as the phone UI, so both stay in sync, the choice survives
                // the service being restarted, and play reporting/recents see it.
                // Media3's default onSetMediaItems (playFromMediaId) lands here too.
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>
                ): ListenableFuture<MutableList<MediaItem>> = serviceScope.future {
                    timeToFirstAudio.noteTrigger(playTriggerOf(mediaSession, controller))
                    val requestedId = mediaItems.firstOrNull()?.mediaId
                    // Saved, recent, Top Stations, search hit, or a directory lookup.
                    val station = requestedId?.let { autoLibrary.resolveStation(it) }
                    if (station != null) {
                        settingsRepository.selectStation(station)
                    } else if (requestedId != null) {
                        // The SIR stream item, or an id we cannot resolve: the default stream.
                        settingsRepository.clearSelectedStation()
                    }
                    // Resolve rather than using the station directly, so the car honours
                    // the same precedence as the phone, and adopt the result here so the
                    // collector watching the selection no-ops instead of racing us.
                    mutableListOf(adoptStreamSource(resolveStreamSource()) ?: buildMediaItem())
                }

                // Voice search ("Play [station name]") arrives here rather than through
                // onAddMediaItems: Media3's legacy bridge translates
                // MediaSessionCompat.Callback#onPlayFromSearch into a single MediaItem
                // whose RequestMetadata carries the raw query, delivered through
                // onSetMediaItems rather than onAddMediaItems.
                override fun onSetMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                    startIndex: Int,
                    startPositionMs: Long
                ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                    val query = mediaItems.firstOrNull()?.requestMetadata?.searchQuery
                    if (query.isNullOrBlank()) {
                        return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
                    }
                    timeToFirstAudio.noteTrigger(PlayTrigger.VOICE)
                    return serviceScope.future {
                        resolveVoiceSearch(query)?.let { settingsRepository.selectStation(it) }
                        val item = adoptStreamSource(resolveStreamSource()) ?: buildMediaItem()
                        MediaSession.MediaItemsWithStartPosition(listOf(item), 0, C.TIME_UNSET)
                    }
                }
            }
        )
            .setId(MEDIA_SESSION_ID)
            .setSessionActivity(
                PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
            // Managed from the start, not only once a controller binds (onGetSession). A
            // headless start (a sir://play link, cold-start voice search) binds none, and
            // Media3 posts the media notification, and so promotes the service to the
            // foreground, only for sessions it manages. Without this the stream played from
            // a cached process, which Android froze (silencing it) and then killed.
            .also(::addSession)
        // No initial custom layout — updateCustomLayout() adds "Replay 30s"
        // once the buffer has enough data. Calling setCustomLayout with an
        // empty list crashes the legacy PlaybackStateCompat stub.

        // Now add listeners after mediaSession is created
        // Media3 already measures what a tap-to-audio trace would: join time and
        // rebuffering, reported when a playback session ends (a station switch, or the
        // player being released). Logged rather than wired to analytics so the `foss`
        // flavor gets the same numbers; `:benchmark` and logcat can both read them.
        exoPlayer.addAnalyticsListener(
            PlaybackStatsListener(false) { _, stats ->
                Log.i(
                    TAG_PLAYBACK_STATS,
                    "joinMs=${stats.getTotalJoinTimeMs()} " +
                        "playbackMs=${stats.getTotalPlayTimeMs()} " +
                        "rebuffers=${stats.totalRebufferCount} " +
                        "rebufferMs=${stats.getTotalRebufferTimeMs()} " +
                        "maxRebufferMs=${stats.maxRebufferTimeMs} " +
                        "fatalErrors=${stats.fatalErrorCount}"
                )
            }
        )

        // Time to first audio ends when the audio position first advances: Media3's audio
        // counterpart of a first rendered frame, after the sink has actually started playing out.
        exoPlayer.addAnalyticsListener(
            object : AnalyticsListener {
                override fun onAudioPositionAdvancing(
                    eventTime: AnalyticsListener.EventTime,
                    playoutStartSystemTimeMs: Long
                ) {
                    val sample = timeToFirstAudio.onAudioStarted { since ->
                        StreamingHttpClientProvider.connectionReuse.warmthSince(since, currentEndpoint.url)
                    } ?: return
                    Log.d(TAG_TTFA, sample.logLine())
                    TimeToFirstAudio.publish(sample)
                }
            }
        )

        player?.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        recovery.onReady()
                        candidates.onReady()
                        resetNetworkResume()
                        stallCeiling.clear()
                        reportFailure(null)
                        applyRepeatMode()
                        if (player?.playWhenReady == true) {
                            updateCustomLayout()
                        }
                    }

                    Player.STATE_ENDED -> {
                        stallCeiling.clear()
                        handleEnded()
                    }

                    // Arm the stall ceiling only when we actually want audio: a manual
                    // pause leaves the player briefly buffering on its way to a stop, and
                    // that is not a stall.
                    // A buffer with no reconnect of ours pending is the user retrying a
                    // failure we had given up on (or a new station), so the failure is over,
                    // and so is any wait for the network.
                    Player.STATE_BUFFERING -> {
                        armStallCeiling()
                        if (!reportedFailureRetrying) {
                            reportFailure(null)
                            resetNetworkResume()
                        }
                    }

                    // Idle only follows a stop we asked for or a re-prepare on its way to
                    // buffering. Clear here too: a user-initiated stop while a stall was
                    // armed must not let the delayed callback fire later and spend a
                    // reconnect attempt on playback nobody wants anymore.
                    Player.STATE_IDLE -> stallCeiling.clear()
                }
            }

            // The stall ceiling times each stream from its hand-off to the player. A new item
            // given to a player that is already buffering (a station picked in the car while
            // the last one hung) reports no new STATE_BUFFERING, so it would otherwise inherit
            // whatever was left of the previous stream's thirty seconds.
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED &&
                    player?.playbackState == Player.STATE_BUFFERING
                ) {
                    armStallCeiling()
                }
            }

            // Whether the item is finite (and so may loop) is only known once its timeline is.
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                applyRepeatMode()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) {
                    onPlayRequested(PlayTrigger.OTHER)
                    resyncSleepTimer()
                    cancelPausedRelease()
                    // Released after a long pause, failed while nobody was listening, or ended
                    // when a live stream's server closed the connection: a play from any route
                    // (Bluetooth, Auto, a plain play()) has to rejoin rather than sit silent.
                    val state = player?.playbackState
                    if (state == Player.STATE_IDLE || state == Player.STATE_ENDED) {
                        player?.rejoinLiveEdge()
                    } else if (state == Player.STATE_BUFFERING) {
                        // prepare() then play() never re-enters BUFFERING, so the stall
                        // ceiling would otherwise go unarmed for exactly this attempt.
                        armStallCeiling()
                    }
                } else {
                    timeToFirstAudio.onAbandoned()
                    // Pausing (or cancelling a connection attempt) dismisses a failure: the
                    // listener has acknowledged it, and the transport should offer Play
                    // again, not Retry. A reconnect waiting on its backoff is cancelled too,
                    // and so is a wait for the network: a paused stream never resumes itself.
                    cancelReconnect()
                    resetNetworkResume()
                    reportFailure(null)
                    schedulePausedRelease()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                QuickPlayWidgetUpdater.onPlaybackChanged(isPlaying)
                if (isPlaying) {
                    // Every transport route ends here — notification, in-app, Auto, Wear,
                    // Bluetooth — so this is the one place that sees all resumes.
                    audioRoutePolicy.onPlaybackStarted()
                    playbackLocks?.acquire()
                    if (adBreakMuter.isMuted) {
                        volumeFader.silence()
                    } else {
                        volumeFader.fadeIn()
                    }
                    if (SEEKBACK_ENABLED) scheduleSeekBackReveal()
                } else {
                    playbackLocks?.release()
                    volumeFader.silence()
                }
            }

            // Media3 gives the item's own metadata precedence over the stream's
            // (`ExoPlayerImpl.buildUpdatedMediaMetadata`), and every item here is titled
            // with its station, so a StreamTitle never shows up in `mediaMetadata`: track
            // titles come from the timed metadata itself. What is left to read here is the
            // station's own name (icy-name), which no item sets. Reading the title here as
            // well would read back the track this service published to the item.
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                onStreamMetadata(MediaMetadata.Builder().setStation(mediaMetadata.station).build())
            }

            override fun onMetadata(metadata: Metadata) {
                onTimedMetadata(metadata)
            }

            override fun onPlayerError(error: PlaybackException) {
                stallCeiling.clear()
                val failure = error.toStreamFailure()
                Log.e(TAG, "Player error (attempt ${recovery.attemptLabel}, $failure)", error)
                failOver(failure)
            }
        })

        // Now prepare the player. It is paused, so the paused-release clock starts too: a
        // listener who opens the app and never presses play doesn't hold a connection open.
        player?.prepare()
        schedulePausedRelease()

        // Initialize equalizer with the player's audio session
        initializeEqualizer()

        ContextCompat.registerReceiver(
            this,
            audioBecomingNoisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isNoisyReceiverRegistered = true
        ContextCompat.registerReceiver(
            this,
            audioRouteRestoredReceiver,
            IntentFilter().apply {
                addAction(AudioManager.ACTION_HEADSET_PLUG)
                // BLUETOOTH_CONNECT permission required on API 31+; skip action if not granted
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                    ContextCompat.checkSelfPermission(
                        this@RadioPlaybackService,
                        Manifest.permission.BLUETOOTH_CONNECT
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                }
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isRouteReceiverRegistered = true
    }

    @OptIn(UnstableApi::class)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                audioRoutePolicy.onPlaybackStateChangedByUser()
                cancelSleepTimer()
                resetAdBreakMute()
                player?.pause()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_PLAY -> {
                timeToFirstAudio.noteTrigger(
                    PlayTrigger.fromLabel(intent.getStringExtra(EXTRA_PLAY_TRIGGER)) ?: PlayTrigger.APP
                )
                // A stall ceiling give-up leaves the player idle, and a live stream that gave
                // up after its server closed the connection is ended; both must rejoin live.
                val state = player?.playbackState
                if (state == Player.STATE_IDLE || state == Player.STATE_ENDED) {
                    player?.rejoinLiveEdge()
                }
                player?.play()
            }

            ACTION_PAUSE -> {
                player?.pause()
            }

            // Cold-start voice search: SIR wasn't already the active media app, so this
            // arrived via the MEDIA_PLAY_FROM_SEARCH manifest intent-filter rather than
            // through the session (see onSetMediaItems for the already-playing case).
            ACTION_PLAY_FROM_SEARCH -> {
                timeToFirstAudio.noteTrigger(PlayTrigger.VOICE)
                val query = intent.getStringExtra(EXTRA_SEARCH_QUERY)
                serviceScope.launch {
                    // No match plays whatever is selected. A match that was already the
                    // selection changes nothing the selection collector would see, so
                    // playback is started here either way (see playSelection).
                    query?.takeIf { it.isNotBlank() }
                        ?.let { resolveVoiceSearch(it) }
                        ?.let { settingsRepository.selectStation(it) }
                    playSelection()
                }
            }

            // Automation (`sir://play[/{id}]`, via PlayStationActivity): select the linked
            // station if there is one, then play the selection — cold start or not.
            ACTION_PLAY_LINK -> {
                timeToFirstAudio.noteTrigger(PlayTrigger.DEEP_LINK)
                val stationId = intent.getStringExtra(EXTRA_STATION_ID)?.takeIf(StationDeepLink::isValidId)
                serviceScope.launch { playLink(stationId) }
            }

            ACTION_SEEK_BACK -> {
                if (SEEKBACK_ENABLED && timeShift.seekBack(SEEK_BACK_INCREMENT)) {
                    playbackMode = PlaybackMode.TimeShifted
                    flushPlayer()
                    updateCustomLayout()
                }
            }

            ACTION_GO_LIVE -> {
                if (SEEKBACK_ENABLED) {
                    timeShift.goLive()
                    playbackMode = PlaybackMode.Live
                    flushPlayer()
                    updateCustomLayout()
                }
            }

            ACTION_SET_SLEEP_TIMER -> {
                val minutes = intent.getIntExtra(EXTRA_SLEEP_TIMER_MINUTES, 0)
                setSleepTimer(minutes)
            }

            ACTION_SET_EQUALIZER -> {
                equalizerRestore?.cancel()
                val presetOrdinal = intent.getIntExtra(EXTRA_EQUALIZER_PRESET, 0)
                applyEqualizerPreset(EqualizerPreset.fromOrdinal(presetOrdinal))
            }

            ACTION_SET_EQUALIZER_BANDS -> {
                // Fired on every slider-drag tick, so this only ever applies live audio
                // feedback — persist = false. The UI persists once itself, directly via
                // SettingsRepository, when the drag gesture ends (see SettingsScreen's
                // onGainsSettled), rather than writing to DataStore on every tick here.
                val bands = intent.getFloatArrayExtra(EXTRA_EQUALIZER_BANDS)?.toList()
                if (bands != null) {
                    equalizerRestore?.cancel()
                    applyCustomEqualizerBands(bands, persist = false)
                }
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaSession

    override fun onDestroy() {
        // Cancel pending callbacks
        seekBackRevealRunnable?.let { sleepTimerHandler.removeCallbacks(it) }
        cancelAdBreakSafetyTimeout()
        // A running timer ends with the service; its deadline must not be restored later.
        if (sleepTimerRunnable != null) cancelSleepTimer()
        // Unregisters the network callback, if one is waiting.
        resetNetworkResume()
        // Reconnects, stall checks and the paused release all post here; none may outlive us.
        sleepTimerHandler.removeCallbacksAndMessages(null)

        // Release equalizer
        releaseEqualizer()

        // Clear replay buffer
        timeShift.reset()

        // Cancel coroutine scope
        serviceScope.cancel()
        QuickPlayWidgetUpdater.onPlaybackChanged(false)

        playbackLocks?.release()
        mediaSession?.release()
        mediaSession = null
        player?.release()
        player = null
        if (isNoisyReceiverRegistered) {
            unregisterReceiver(audioBecomingNoisyReceiver)
            isNoisyReceiverRegistered = false
        }
        if (isRouteReceiverRegistered) {
            unregisterReceiver(audioRouteRestoredReceiver)
            isRouteReceiverRegistered = false
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        isRunning = false
        super.onDestroy()
    }

    /**
     * Timed metadata from the stream: an ICY block's StreamTitle, or the ID3 title and
     * artist frames of an HLS stream. An entry with neither (an ID3 PRIV frame, an empty
     * StreamTitle) is ignored rather than read as "no track" ([TimedStreamMetadata]).
     */
    @OptIn(UnstableApi::class)
    private fun onTimedMetadata(metadata: Metadata) {
        if (BuildConfig.DEBUG) {
            for (i in 0 until metadata.length()) {
                val entry = metadata.get(i)
                Log.d(TAG, "Timed metadata frame: ${entry.javaClass.simpleName} -> $entry")
            }
        }
        val reported = MediaMetadata.Builder().populateFromMetadata(metadata).build()
        TimedStreamMetadata.read(reported.title, reported.artist, station = player?.mediaMetadata?.station)
            ?.let(::onStreamMetadata)
    }

    /**
     * Handles a metadata update (ICY tags) from the player.
     *
     * An update belongs to the stream that produced it: the player's current item, whose
     * media id is that station's URL (see [buildMediaItem]). It is dropped unless that is
     * still the station asked for. While a newly picked station's `.pls`/`.m3u` playlist
     * is fetched, the old stream keeps playing and can still announce a track, but
     * [currentStationId] and [currentStationTitle] already name the new station, so the
     * old stream's song was saved to Recently Heard under the new one.
     */
    @VisibleForTesting
    internal fun onStreamMetadata(mediaMetadata: MediaMetadata) = onStreamMetadata(
        RawStreamMetadata(
            title = mediaMetadata.title?.toString(),
            artist = mediaMetadata.artist?.toString(),
            station = mediaMetadata.station?.toString()
        )
    )

    private fun onStreamMetadata(raw: RawStreamMetadata) {
        val source = player?.currentMediaItem?.mediaId
        if (source != requestedStreamUrl) {
            val selected = LogRedaction.url(requestedStreamUrl)
            Log.d(TAG, "Dropped metadata from ${source?.let(LogRedaction::url)}; $selected is selected")
            return
        }
        Log.d(TAG, "Stream metadata: $raw")

        val stationName = currentStationTitle ?: getString(R.string.station_name)
        val previous = streamMetadata
        val adSignal = AdBreakDetector.classify(raw.title, raw.artist)
        if (adSignal == AdBreakSignal.START) {
            val adMuteChanged = adBreakMuter.onMetadata(adSignal, hasNewResolvedTrack = false)
            if (adMuteChanged) applyAdBreakMuteChange(reason = "ICY signal=$adSignal")
            return
        }
        val update = metadataResolver.resolve(
            previous = previous,
            raw = raw,
            stationName = stationName
        )
        streamMetadata = update.metadata
        val hasNewTrack = (update.metadata.trackTitle != null && update.metadata.trackTitle != previous.trackTitle) ||
            (update.metadata.artist != null && update.metadata.artist != previous.artist)
        val adMuteChanged = adBreakMuter.onMetadata(adSignal, hasNewTrack)
        if (adMuteChanged) {
            applyAdBreakMuteChange(reason = "ICY signal=$adSignal newTrack=$hasNewTrack")
        }
        val artCleared = albumArt.onTrackChanged(currentArtist, currentTrackTitle)
        if (!adMuteChanged && (update.notifyChanged || artCleared)) publishResolvedMetadata()
        recordHeardTrack(previous, update.metadata, stationName)
    }

    private fun observeSkipAdBreaks() {
        serviceScope.launch {
            settingsRepository.skipAdBreaks.collect { enabled ->
                skipAdBreaksEnabled = enabled
                if (!enabled) lastHlsAllAds = false
                if (adBreakMuter.setEnabled(enabled)) {
                    applyAdBreakMuteChange(reason = "setting toggled off")
                }
            }
        }
    }

    /**
     * An HLS playlist was read, and [allAds] says whether every segment in it is an ad. Judged
     * by what the player was given, not by the directory's HLS flag: a station added by URL or
     * imported never has the flag, and its `.m3u8` is played as HLS all the same.
     */
    @VisibleForTesting
    internal fun onHlsAllAdsPlaylist(allAds: Boolean) {
        sleepTimerHandler.post {
            if (!currentEndpoint.isHls || !skipAdBreaksEnabled || allAds == lastHlsAllAds) return@post
            lastHlsAllAds = allAds
            val signal = if (allAds) AdBreakSignal.START else AdBreakSignal.END
            if (adBreakMuter.onMetadata(signal, hasNewResolvedTrack = false)) {
                applyAdBreakMuteChange(reason = "HLS allAds=$allAds")
            }
        }
    }

    private fun applyAdBreakMuteChange(reason: String) {
        if (adBreakMuter.isMuted) {
            volumeFader.silence()
            scheduleAdBreakSafetyTimeout()
            Log.i(TAG, "Ad break detected — muting audio ($reason)")
        } else {
            cancelAdBreakSafetyTimeout()
            if (player?.isPlaying == true) volumeFader.fadeIn()
            Log.i(TAG, "Ad break ended — resuming audio ($reason)")
        }
        publishResolvedMetadata()
    }

    private fun scheduleAdBreakSafetyTimeout() {
        cancelAdBreakSafetyTimeout()
        val delayMs = adBreakMuter.remainingSafetyMs() ?: return
        val runnable = Runnable {
            adBreakSafetyRunnable = null
            if (adBreakMuter.onSafetyTimeoutCheck()) {
                applyAdBreakMuteChange(reason = "safety timeout")
            }
        }
        adBreakSafetyRunnable = runnable
        sleepTimerHandler.postDelayed(runnable, delayMs)
    }

    private fun cancelAdBreakSafetyTimeout() {
        adBreakSafetyRunnable?.let { sleepTimerHandler.removeCallbacks(it) }
        adBreakSafetyRunnable = null
    }

    private fun resetAdBreakMute() {
        lastHlsAllAds = false
        cancelAdBreakSafetyTimeout()
        if (adBreakMuter.reset() && player?.isPlaying == true) {
            volumeFader.fadeIn()
        }
    }

    /**
     * Appends a newly resolved track to the persisted Recently Heard history.
     *
     * Only a track the resolver actually moved to counts: a rejected or placeholder update
     * keeps the previous track in [next], and recording that would file the last station's
     * song under a station that has since been switched to. Consecutive repeats that do
     * get through (a service restart re-announcing the current track) are merged by
     * `HeardTracks.record`.
     */
    private fun recordHeardTrack(previous: StreamMetadata, next: StreamMetadata, stationName: String) {
        // As in ShoutKit, an artist alone is enough; the row reads "Unknown Track".
        if (next.trackTitle == null && next.artist == null) return
        if (next.trackTitle == previous.trackTitle && next.artist == previous.artist) return
        val track = HeardTrack(
            title = next.trackTitle.orEmpty(),
            artist = next.artist,
            stationId = currentStationId,
            stationName = stationName,
            timestampMillis = System.currentTimeMillis()
        )
        serviceScope.launch { trackHistoryRepository.record(track) }
    }

    /**
     * Attaches cover art to the Recently Heard entry for the current track. The lookup
     * finishes after the track was recorded, so this only updates that row — and leaves
     * history alone if it no longer matches (e.g. the station changed meanwhile).
     */
    private fun recordHeardArtwork() {
        val artworkUrl = albumArt.current?.artworkUrl ?: return
        val metadata = streamMetadata
        if (metadata.trackTitle == null && metadata.artist == null) return
        val title = metadata.trackTitle.orEmpty()
        val artist = metadata.artist
        val stationId = currentStationId
        serviceScope.launch {
            trackHistoryRepository.attachArtwork(title, artist, stationId, artworkUrl)
        }
    }

    /**
     * Pushes the resolver's deduped title/artist onto the current [MediaItem] so the
     * session-owned notification (and lock screen, Auto, Wear) show them instead of the
     * raw ICY tags, which repeat the stream's static placeholder text between tracks.
     */
    private fun publishResolvedMetadata() {
        val p = player ?: return
        val item = p.currentMediaItem ?: return
        val art = albumArt.current?.takeIf { currentTrackTitle != null }
        val resolved = item.mediaMetadata.buildUpon()
            .setTitle(currentTrackTitle ?: currentStation ?: getString(R.string.station_name))
            .setArtist(currentArtist ?: getString(R.string.stream_description))
            // A locale-independent, non-user-facing signal that this update carries a
            // real resolved ICY track rather than the station-name/generic-description
            // fallback — RadioViewModel uses it to decide what belongs in track
            // history. Comparing the *displayed* title/artist text against a
            // translated fallback string would break the moment either happened to
            // equal it, or the two ran under different configurations.
            //
            // Copy the existing extras rather than replacing them outright — this item
            // already carries EXTRA_STREAM_URL from buildMediaItem(), which the :cast
            // module reads for Chromecast handoff, and a bare Bundle() here would wipe it.
            //
            // Album art (when the lookup found some) is both the session artwork — so the
            // notification, lock screen and Auto show it — and an extra the phone UI reads.
            .setArtworkUri(art?.artworkUrl?.let(Uri::parse))
            .setExtras(
                (item.mediaMetadata.extras?.let { Bundle(it) } ?: Bundle()).apply {
                    putBoolean(EXTRA_HAS_RESOLVED_TRACK, currentTrackTitle != null)
                    putBoolean(EXTRA_HAS_RESOLVED_ARTIST, currentArtist != null)
                    putString(EXTRA_ALBUM_ART_URL, art?.artworkUrl)
                    putString(EXTRA_TRACK_VIEW_URL, art?.trackViewUrl)
                    putBoolean(EXTRA_AD_BREAK_MUTED, adBreakMuter.isMuted)
                }
            )
            .build()
        p.replaceMediaItem(p.currentMediaItemIndex, item.buildUpon().setMediaMetadata(resolved).build())
    }

    /**
     * A stream failed: before anything of this station has played, the next entry of its
     * playlist is tried first, without spending the reconnect budget ([StreamCandidates]). A
     * plain URL that the player could not read as audio is checked once for being a playlist
     * served without a playlist name ([probeForPlaylist]). Otherwise, and once every entry
     * failed, the reconnect budget decides, starting again from the first entry.
     */
    private fun failOver(failure: StreamFailure) {
        if (player?.playWhenReady == true) {
            candidates.next()?.let { next ->
                val failed = LogRedaction.url(currentEndpoint.url)
                Log.w(TAG, "Stream $failed failed ($failure); trying ${LogRedaction.url(next.url)}")
                pointPlayerAt(next, prepare = true)
                return
            }
            if (shouldProbeForPlaylist(failure)) {
                probeForPlaylist(failure)
                return
            }
        }
        // Every entry failed: the reconnect (or the listener's Retry) starts from the first.
        if (candidates.current != currentEndpoint) pointPlayerAt(candidates.current, prepare = false)
        recover(failure)
    }

    /** Gives the player [endpoint] in place of the current entry, keeping the station. */
    private fun pointPlayerAt(endpoint: StreamEndpoint, prepare: Boolean) {
        currentEndpoint = endpoint
        timeShift.reset()
        val p = player ?: return
        p.setMediaItem(buildMediaItem())
        if (prepare) p.prepare()
    }

    /**
     * A station URL with no playlist name that the player could not read as audio (a body it
     * does not recognise, or a Content-Type it refuses) may still be a playlist, such as
     * `/listen` served as `audio/x-scpls`, or HLS under a plain name. The browser extension
     * checks every such URL's Content-Type before playing; here that costs nothing until the
     * player has failed, and then it is checked once.
     */
    private fun shouldProbeForPlaylist(failure: StreamFailure): Boolean {
        val unreadable = failure == StreamFailure.Unplayable ||
            (failure is StreamFailure.StationUnavailable && failure.responseCode == null)
        return unreadable &&
            !candidates.hasPlayed &&
            candidates.endpoints.size == 1 &&
            probedStreamUrl != currentStreamUrl &&
            currentEndpoint == StreamEndpoint(currentStreamUrl) &&
            StreamEndpoints.classify(currentStreamUrl) == StreamUrlKind.DIRECT
    }

    /**
     * Reads the current station URL as a playlist. If it is one, its streams (or the URL
     * as HLS) are tried as if the station had named it; if not, [failure] goes to the
     * reconnect budget as usual. "Reconnecting…" shows meanwhile.
     */
    private fun probeForPlaylist(failure: StreamFailure) {
        val url = currentStreamUrl
        probedStreamUrl = url
        reportFailure(failure, retrying = true)
        serviceScope.launch {
            val resolution = probePlaylist(url)
            // A new station, an HLS toggle, or a pause while the check ran: it no longer matters.
            if (url != currentStreamUrl || currentStreamIsHls || player?.playWhenReady != true) return@launch
            when (resolution) {
                is PlaylistResolution.Streams, PlaylistResolution.Hls -> {
                    Log.w(TAG, "Stream ${LogRedaction.url(url)} is a playlist")
                    candidates = StreamCandidates(StreamEndpoints.fromResolution(url, resolution))
                    pointPlayerAt(candidates.current, prepare = true)
                }

                PlaylistResolution.NotPlaylist, is PlaylistResolution.Failed -> recover(failure)
            }
        }
    }

    /**
     * Spends the reconnect budget on [failure], or doesn't.
     *
     * Only playback someone asked for is recovered or reported. A cold launch prepares the
     * last station paused; offline, that prepare fails, and reporting it as "retrying" put
     * "Reconnecting…" and a Cancel button on a stream the listener had never started. Now
     * such a failure is ignored: the player sits idle and the next play rejoins afresh,
     * surfacing the failure then if it is still real.
     */
    private fun recover(failure: StreamFailure) {
        when (val decision = recovery.onFailure(failure, playbackWanted = player?.playWhenReady == true)) {
            RecoveryDecision.Ignore -> Log.d(TAG, "Not recovering $failure: playback not requested")

            is RecoveryDecision.Reconnect -> {
                reportFailure(failure, retrying = true)
                scheduleReconnect(decision.delayMs)
            }

            is RecoveryDecision.Fail -> {
                cancelReconnect()
                reportFailure(decision.failure)
                Log.e(TAG, "Gave up: ${decision.failure}")
                waitForNetwork(decision.failure)
            }
        }
    }

    /**
     * After giving up on [failure], waits for the network to come back if the failure could
     * be the connection and the listener still wants audio; see [NetworkResume]. Retry stays
     * on screen meanwhile.
     */
    private fun waitForNetwork(failure: StreamFailure) {
        networkResume.waitForNetwork(failure, playbackWanted = player?.playWhenReady == true)
    }

    private fun resetNetworkResume() {
        networkResume.reset()
    }

    /**
     * The network is back while the listener was still waiting to hear this station: rejoin
     * live with a fresh reconnect budget. Shown as "Reconnecting…", like the budget's own
     * attempts, so it doesn't count as the listener's Retry.
     *
     * The player is idle after an error or a stall, but ended if the budget's last try was a
     * live stream the server closed ([FinishedBroadcastPolicy.LIVE_END_FAILURE]); both rejoin.
     */
    private fun resumeAfterNetworkReturn() {
        val p = player ?: return
        if (!p.needsRejoin) return
        reportedFailure?.let { reportFailure(it, retrying = true) }
        p.rejoinLiveEdge()
    }

    /**
     * `STATE_ENDED`: either a live stream whose server closed the connection, or a finite
     * broadcast (an hourly newscast file) that genuinely finished.
     *
     * A live end arrives *without* an `onPlayerError`, so it is routed through the same
     * reconnect budget a player error uses. A finite end is not a failure at all: it stops,
     * paused at the start so play replays it — or, with "Loop finished broadcasts" on, plays
     * again (normally `REPEAT_MODE_ONE` means it never ends; this covers the setting being
     * switched on mid-item). See `docs/audioplayer-dependency-synergies.md` A2.
     */
    private fun handleEnded() {
        val p = player ?: return
        // Only when audio was wanted. A deliberate stop leaves the player idle rather than
        // ended, but a paused player must not be restarted by this either.
        if (!p.playWhenReady) return

        when (FinishedBroadcastPolicy.onEnded(isCurrentItemFinite(p), loopFinishedBroadcasts)) {
            EndOfStreamAction.REJOIN -> {
                // A station that hangs up right after every rejoin spends one budget, then
                // gives up and waits for the network like a network error.
                recovery.onLiveEnd()
                Log.w(TAG, "Live stream ended unexpectedly (attempt ${recovery.attemptLabel})")
                recover(FinishedBroadcastPolicy.LIVE_END_FAILURE)
            }

            EndOfStreamAction.LOOP -> p.seekToDefaultPosition()

            EndOfStreamAction.STOP -> {
                Log.d(TAG, "Broadcast finished")
                p.pause()
                p.seekToDefaultPosition()
            }
        }
    }

    /** Finite media (known duration, not live) may loop; a live stream never repeats. */
    private fun applyRepeatMode() {
        val p = player ?: return
        val mode = if (FinishedBroadcastPolicy.repeatsCurrentItem(isCurrentItemFinite(p), loopFinishedBroadcasts)) {
            Player.REPEAT_MODE_ONE
        } else {
            Player.REPEAT_MODE_OFF
        }
        if (p.repeatMode != mode) p.repeatMode = mode
    }

    private fun isCurrentItemFinite(p: Player): Boolean =
        !p.currentTimeline.isEmpty && FinishedBroadcastPolicy.isFinite(
            isLive = p.isCurrentMediaItemLive,
            isDynamic = p.isCurrentMediaItemDynamic,
            durationMs = p.duration.takeIf { it != C.TIME_UNSET }
        )

    /**
     * Fires [StallCeiling.timeoutDelayMs] after [StallCeiling.arm]. If [token] is stale —
     * the stall cleared, or a new one was armed, before this ran — it is a no-op. Also
     * bails if audio is no longer wanted: a pause while still `STATE_BUFFERING` doesn't
     * change [Player.getPlaybackState] and so wouldn't otherwise clear the ceiling.
     *
     * Thirty seconds stuck buffering is ShoutKit's give-up point: the stream is stopped and
     * reported as [StreamFailure.Stalled], which the transport offers to Retry. Stopping
     * releases the connection and, with it, ExoPlayer's wake and WiFi locks.
     */
    private fun onStallCeilingExpired(token: Int) {
        if (!stallCeiling.isCurrent(token)) return
        if (player?.playWhenReady != true) {
            stallCeiling.clear()
            return
        }
        Log.w(TAG, "Stream stalled past the ceiling (attempt ${recovery.attemptLabel})")
        cancelReconnect()
        player?.stop()
        failOver(StreamFailure.Stalled)
    }

    private fun scheduleReconnect(delayMs: Long) {
        cancelReconnect()
        val runnable = Runnable {
            reconnectRunnable = null
            reconnectIfWanted()
        }
        reconnectRunnable = runnable
        sleepTimerHandler.postDelayed(runnable, delayMs)
    }

    private fun cancelReconnect() {
        reconnectRunnable?.let { sleepTimerHandler.removeCallbacks(it) }
        reconnectRunnable = null
    }

    /**
     * A scheduled reconnect, skipped when the listener paused or cancelled in the meantime —
     * otherwise "Cancel connection" would be undone by the backoff a few seconds later.
     *
     * An ended player ignores `prepare()`, so it is stopped first; either way the reconnect
     * joins at the live edge rather than wherever the dropped connection left off. The item
     * (and the last track shown on it) is kept throughout.
     */
    private fun reconnectIfWanted() {
        val p = player ?: return
        if (!p.playWhenReady) return
        p.rejoinLiveEdge()
    }

    /** Starts (or continues) timing a pause; see [PausedRelease]. */
    private fun schedulePausedRelease() {
        pausedReleaseRunnable?.let { sleepTimerHandler.removeCallbacks(it) }
        val runnable = Runnable {
            pausedReleaseRunnable = null
            onPausedReleaseDue()
        }
        pausedReleaseRunnable = runnable
        sleepTimerHandler.postDelayed(runnable, pausedRelease.onPaused())
    }

    private fun cancelPausedRelease() {
        pausedRelease.onPlay()
        pausedReleaseRunnable?.let { sleepTimerHandler.removeCallbacks(it) }
        pausedReleaseRunnable = null
    }

    /**
     * Ten minutes paused: drop the connection and the decoder, keeping the item so the
     * notification, Auto and the app still show the station. With the player idle, Media3
     * lets the notification and foreground state go; the next play rejoins live from scratch
     * (see `onPlayWhenReadyChanged`), not from a buffer that is ten minutes stale.
     */
    private fun onPausedReleaseDue() {
        val p = player ?: return
        if (p.playWhenReady) return
        // Handler delays don't advance in deep sleep, so check the elapsed clock itself.
        if (!pausedRelease.isDue()) {
            if (pausedRelease.isArmed) schedulePausedRelease()
            return
        }
        pausedRelease.onReleased()
        cancelReconnect()
        stallCeiling.clear()
        if (p.playbackState != Player.STATE_IDLE) p.stop()
        timeShift.reset()
        playbackMode = PlaybackMode.Live
        Log.d(TAG, "Released the stream after ${PausedRelease.DEFAULT_TIMEOUT_MS / MS_PER_MINUTE} minutes paused")
    }

    /**
     * Publishes the typed failure (or its absence) to every controller as session extras,
     * where `RadioViewModel` turns it into ShoutKit's error copy. [retrying] says a reconnect
     * is scheduled or in flight, which the UI shows as "Reconnecting…".
     */
    private fun reportFailure(failure: StreamFailure?, retrying: Boolean = false) {
        val isRetrying = failure != null && retrying
        if (failure == reportedFailure && isRetrying == reportedFailureRetrying) return
        reportedFailure = failure
        reportedFailureRetrying = isRetrying
        mediaSession?.setSessionExtras(PlaybackFailureExtras.bundle(failure, isRetrying))
    }

    /** Arms [stallCeiling] and schedules its expiry check, if audio is still wanted. */
    private fun armStallCeiling() {
        if (player?.playWhenReady != true) return
        val token = stallCeiling.arm()
        sleepTimerHandler.postDelayed({ onStallCeilingExpired(token) }, stallCeiling.timeoutDelayMs)
    }

    /**
     * Force ExoPlayer to discard its internal decoded buffer and re-read from
     * the [timeShift] buffer at the current read cursor position.
     * Without this, ExoPlayer's 60s internal buffer would keep playing stale
     * audio after a seekBack or goLive cursor change.
     */
    private fun flushPlayer() {
        val p = player ?: return
        val wasPlaying = p.playWhenReady
        p.stop()
        p.prepare()
        if (wasPlaying) p.play()
    }

    private var seekBackRevealRunnable: Runnable? = null

    /** Post a delayed check to reveal "Replay 30s" once enough data is buffered. */
    private fun scheduleSeekBackReveal() {
        seekBackRevealRunnable?.let { sleepTimerHandler.removeCallbacks(it) }
        if (timeShift.canSeekBack(SEEK_BACK_INCREMENT)) {
            updateCustomLayout()
            return
        }
        val runnable = Runnable { updateCustomLayout() }
        seekBackRevealRunnable = runnable
        // Check shortly after 30s of buffering; add 2s margin for network jitter
        sleepTimerHandler.postDelayed(runnable, SEEK_BACK_INCREMENT.inWholeMilliseconds + SEEK_BACK_REVEAL_MARGIN_MS)
    }

    private fun updateCustomLayout() {
        val session = mediaSession ?: return
        val canSeek = timeShift.canSeekBack(SEEK_BACK_INCREMENT)

        val buttons = mutableListOf<CommandButton>()
        if (SEEKBACK_ENABLED && canSeek) {
            buttons += CommandButton.Builder(CommandButton.ICON_SKIP_BACK_30)
                .setDisplayName(getString(R.string.seek_back_30))
                .setSessionCommand(SessionCommand(ACTION_SEEK_BACK, android.os.Bundle.EMPTY))
                .build()
        }
        if (SEEKBACK_ENABLED && playbackMode is PlaybackMode.TimeShifted) {
            buttons += CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD)
                .setDisplayName(getString(R.string.go_live))
                .setSessionCommand(SessionCommand(ACTION_GO_LIVE, android.os.Bundle.EMPTY))
                .build()
        }
        // The heart, for a station that can be saved: filled when it is in My Stations,
        // and a tap toggles it. The app's own stream has no heart.
        favoriteState?.let { saved ->
            buttons += CommandButton.Builder(
                if (saved) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
            )
                .setDisplayName(getString(if (saved) R.string.remove_from_my_stations else R.string.add_to_my_stations))
                .setSessionCommand(SessionCommand(ACTION_TOGGLE_FAVORITE, android.os.Bundle.EMPTY))
                .build()
        }
        // No layout is published until there is a button to show; after that an empty
        // list is sent too, or a heart would outlive the station it belonged to. The
        // session's own notification manager picks up the change and refreshes the
        // notification.
        if (buttons.isNotEmpty() || hasPublishedCustomLayout) {
            session.setCustomLayout(ImmutableList.copyOf(buttons))
            hasPublishedCustomLayout = true
        }
    }

    private fun buildMediaItem(): MediaItem = MediaItem.Builder()
        .setUri(currentEndpoint.url)
        .setMimeType(if (currentEndpoint.isHls) MimeTypes.APPLICATION_M3U8 else null)
        .setMediaId(currentStreamUrl)
        .setLiveConfiguration(
            MediaItem.LiveConfiguration.Builder()
                .setMaxPlaybackSpeed(MAX_LIVE_PLAYBACK_SPEED) // Slight speedup to catch up if behind
                .setMinPlaybackSpeed(MIN_LIVE_PLAYBACK_SPEED) // Slight slowdown if too far ahead
                .build()
        )
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(currentStationTitle ?: getString(R.string.station_name))
                .setArtist(getString(R.string.stream_description))
                .setIsPlayable(true)
                // MediaItem.LocalConfiguration (the setUri above) never crosses the
                // MediaController boundary, by Media3 design — only mediaId and
                // mediaMetadata do. The :cast module needs the actual playable URL to
                // start a Chromecast session from a MediaController of its own (it
                // can't reach this service's private fields), so it rides along here.
                // It is the resolved endpoint, not a .pls/.m3u wrapper, and carries the HLS
                // MIME type when there is one, since a receiver can't follow either itself.
                .setExtras(
                    Bundle().apply {
                        putString(EXTRA_STREAM_URL, currentEndpoint.url)
                        putString(EXTRA_STATION_NAME, currentStationTitle ?: getString(R.string.station_name))
                        if (currentEndpoint.isHls) putString(EXTRA_STREAM_MIME_TYPE, MimeTypes.APPLICATION_M3U8)
                    }
                )
                .build()
        )
        .build()

    private fun resumeIfPausedByNoisy() {
        if (audioRoutePolicy.onRouteRestored()) player?.play()
    }

    // Sleep Timer methods
    private fun setSleepTimer(minutes: Int) {
        if (minutes <= 0) {
            cancelSleepTimer()
            Log.d(TAG, "Sleep timer disabled")
            return
        }

        val delayMs = minutes.toLong() * MS_PER_MINUTE
        armSleepTimer(delayMs)
        sleepTimerWrites.launch {
            settingsRepository.setSleepTimerFiresAt(System.currentTimeMillis() + delayMs)
        }
        Log.d(TAG, "Sleep timer set for $minutes minutes")
    }

    /** Schedules the stop [delayMs] from now, replacing any timer already running. */
    private fun armSleepTimer(delayMs: Long) {
        disarmSleepTimer()
        val runnable = Runnable {
            Log.d(TAG, "Sleep timer triggered - stopping playback")
            sleepTimerRunnable = null
            // The duration goes back to Off with the deadline: the timer button and the
            // Settings chips show it as the running timer.
            sleepTimerWrites.launch { settingsRepository.clearSleepTimer() }
            player?.pause()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        sleepTimerRunnable = runnable
        sleepTimerDeadlineMs = SystemClock.elapsedRealtime() + delayMs
        sleepTimerHandler.postDelayed(runnable, delayMs)
    }

    /**
     * Puts a running sleep timer back on its deadline when playback starts. Handler delays
     * don't advance in deep sleep, and a paused phone holds no wake lock, so a pause left the
     * stop pending for later than the countdown (read from the wall-clock deadline) said:
     * - a timer that ran out while paused would pause the next listen minutes after it
     *   began, with no timer showing. It is over instead; pressing play is a new decision.
     * - one still running would stop late by however long the phone slept.
     */
    private fun resyncSleepTimer() {
        val runnable = sleepTimerRunnable ?: return
        val remainingMs = sleepTimerDeadlineMs - SystemClock.elapsedRealtime()
        if (remainingMs <= 0L) {
            Log.d(TAG, "Sleep timer ran out while paused")
            cancelSleepTimer()
            return
        }
        sleepTimerHandler.removeCallbacks(runnable)
        sleepTimerHandler.postDelayed(runnable, remainingMs)
    }

    private fun disarmSleepTimer() {
        sleepTimerRunnable?.also {
            sleepTimerHandler.removeCallbacks(it)
            Log.d(TAG, "Sleep timer cancelled")
        }
        sleepTimerRunnable = null
    }

    private fun cancelSleepTimer() {
        disarmSleepTimer()
        sleepTimerWrites.launch { settingsRepository.clearSleepTimer() }
    }

    // Equalizer methods
    @OptIn(UnstableApi::class)
    private fun initializeEqualizer() {
        try {
            val sessionId = audioSessionId
            if (sessionId == C.AUDIO_SESSION_ID_UNSET) {
                Log.w(TAG, "Audio session ID not set, skipping equalizer init")
                return
            }

            equalizer = Equalizer(0, sessionId).apply {
                enabled = true
            }
            if (isUsingCustomEqualizerBands) {
                applyCustomEqualizerBands(currentCustomEqualizerBands, persist = false)
            } else {
                applyEqualizerPreset(currentEqualizerPreset, persist = false)
            }
            Log.d(TAG, "Equalizer initialized with session $audioSessionId")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize equalizer", e)
        }
    }

    /**
     * Applies the saved equalizer, whichever mode it was last left in. It is read after
     * [initializeEqualizer] has built the effect flat, so it has to be applied here. Its own
     * coroutine, so a station whose playlist is slow to load doesn't hold it up.
     */
    private fun restoreEqualizer(): Job = serviceScope.launch {
        if (settingsRepository.equalizerUseCustomBands.first()) {
            applyCustomEqualizerBands(settingsRepository.equalizerCustomBands.first(), persist = false)
        } else {
            applyEqualizerPreset(settingsRepository.equalizerPreset.first(), persist = false)
        }
    }

    private fun applyEqualizerPreset(preset: EqualizerPreset, persist: Boolean = true) {
        currentEqualizerPreset = preset
        isUsingCustomEqualizerBands = false
        val eq = equalizer ?: return

        try {
            val levels = EqualizerCurves.levelsFor(
                preset = preset,
                bandCount = eq.numberOfBands.toInt(),
                minLevel = eq.bandLevelRange[0],
                maxLevel = eq.bandLevelRange[1]
            )

            levels.forEachIndexed { band, level ->
                eq.setBandLevel(band.toShort(), level)
            }

            if (persist) {
                serviceScope.launch { settingsRepository.setEqualizerPreset(preset) }
            }

            Log.d(TAG, "Applied equalizer preset: ${preset.name}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to apply equalizer preset", e)
        }
    }

    /**
     * Resolves a voice-search query ("Play [station name]") to a station.
     *
     * Saved stations are checked first — an exact match is what the user almost
     * certainly meant, and it works with no network round trip — before falling back
     * to the top live directory result for stations the user hasn't saved.
     */
    private suspend fun resolveVoiceSearch(query: String): Station? {
        val saved = settingsRepository.savedStations.first()
        StationCollections.findByName(saved, query)?.let { return it }
        return AppDirectory.instance.search(query, limit = 1).getOrNull()?.firstOrNull()
    }

    /**
     * Plays an automation link: [stationId] (resolved like every other station link, see
     * [StationDeepLink.play]) or, when null, whatever is selected. An unknown station plays
     * nothing and says so.
     */
    private suspend fun playLink(stationId: String?) {
        if (stationId != null && !StationDeepLink.play(stationId, AppDirectory.instance, settingsRepository)) {
            Log.w(TAG, "Play link: no playable station $stationId")
            Toast.makeText(applicationContext, R.string.play_link_unknown_station, Toast.LENGTH_SHORT).show()
            return
        }
        playSelection()
    }

    /**
     * Points the player at the persisted selection and plays it.
     *
     * Not left to the selection collector: it skips its first value (on a cold start that
     * may already be the new station), and selecting the station that is already selected
     * emits nothing at all — the morning routine's case, where yesterday's newscast is still
     * the selection — so the player would sit prepared but paused. Whichever of this and the
     * collector runs second finds the stream current and no-ops.
     */
    private suspend fun playSelection() {
        applyStreamSource(resolveStreamSource(), startPlayback = true)
        val p = player ?: return
        if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED) p.rejoinLiveEdge()
        p.play()
    }

    /**
     * Applies a custom equalizer curve — one gain per UI slider, interpolated across
     * however many hardware bands the device actually has.
     */
    private fun applyCustomEqualizerBands(bands: List<Float>, persist: Boolean = true) {
        currentCustomEqualizerBands = bands
        isUsingCustomEqualizerBands = true
        val eq = equalizer ?: return

        try {
            val levels = EqualizerCurves.levelsForCustomBands(
                gains = bands,
                bandCount = eq.numberOfBands.toInt(),
                minLevel = eq.bandLevelRange[0],
                maxLevel = eq.bandLevelRange[1]
            )

            levels.forEachIndexed { band, level ->
                eq.setBandLevel(band.toShort(), level)
            }

            if (persist) {
                serviceScope.launch { settingsRepository.setEqualizerCustomBands(bands) }
            }

            Log.d(TAG, "Applied custom equalizer bands: $bands")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to apply custom equalizer bands", e)
        }
    }

    /**
     * Resolves the stream to play from the persisted settings. The debug override is
     * only consulted in debug builds so a release build can never be pointed at an
     * arbitrary URL by stale preferences.
     */
    private suspend fun resolveStreamSource(): StreamSource = StreamSourceResolver.resolve(
        debugOverrideUrl = if (BuildConfig.DEBUG) settingsRepository.customStreamUrl.first() else null,
        selectedStation = settingsRepository.selectedStation.first()
            ?.let {
                StreamSource(url = it.streamUrl, title = it.name, stationId = it.id, isHls = it.isHls)
            },
        qualityUrl = settingsRepository.streamQuality.first().url,
        defaultTitle = DEFAULT_STATION_NAME
    )

    /**
     * Adopts [source] as the current stream without touching the player, returning the
     * item the player should be given — or null when [source] is already current.
     *
     * Two paths point the player at a new stream: this service reacting to the persisted
     * selection, and Media3 setting whatever `onAddMediaItems` returns. Both now go
     * through here, so the bookkeeping happens exactly once and whichever runs second
     * sees an unchanged URL and no-ops. Previously they each built their own item — one
     * with the live configuration and one without — and whichever landed last won.
     *
     * A `.pls`/`.m3u` URL is resolved to the stream it names first, which suspends for a
     * fetch; direct and HLS URLs don't. If a newer source was requested meanwhile, this
     * one is dropped rather than overwriting it.
     */
    private suspend fun adoptStreamSource(source: StreamSource): MediaItem? {
        currentStationTitle = source.title
        currentStationId = source.stationId
        requestedStreamUrl = source.url
        requestedStreamIsHls = source.isHls
        val isCurrent = source.url == currentStreamUrl && source.isHls == currentStreamIsHls
        if (isCurrent) return null
        val endpoints = endpointsFor(source)
        val superseded = source.url != requestedStreamUrl || source.isHls != requestedStreamIsHls
        val alreadyCurrent = source.url == currentStreamUrl && source.isHls == currentStreamIsHls
        if (alreadyCurrent || superseded) return null
        currentStreamUrl = source.url
        currentStreamIsHls = source.isHls
        candidates = StreamCandidates(endpoints)
        currentEndpoint = candidates.current
        probedStreamUrl = null
        // Only the current station's resolution is worth keeping: picking another
        // station (or switching to HLS) and coming back is a new selection.
        if (endpointResolution?.first != source.url || source.isHls) endpointResolution = null
        timeShift.reset()
        playbackMode = PlaybackMode.Live
        // The track belongs to the stream it came from. The resolver keeps the previous track
        // through updates that carry none, which is right within one station and wrong across
        // two: a station that sends no titles went on showing the last one's song.
        streamMetadata = StreamMetadata()
        resetAdBreakMute()
        albumArt.onTrackChanged(artist = null, title = null)
        return buildMediaItem()
    }

    /**
     * The streams to try for [source], fetching its playlist when it is one. Concurrent
     * callers for the same URL share one fetch; failures fall back to the URL itself.
     */
    private suspend fun endpointsFor(source: StreamSource): List<StreamEndpoint> {
        StreamEndpoints.withoutFetch(source.url, source.isHls)?.let { return listOf(it) }
        val pending = endpointResolution?.takeIf { it.first == source.url }?.second
            ?: serviceScope.async { resolvePlaylist(source.url) }
                .also { endpointResolution = source.url to it }
        return pending.await()
    }

    /**
     * Points the player at [source], restarting playback only when the URL actually
     * changed so unrelated settings writes do not interrupt listening.
     *
     * [startPlayback] forces playback to begin even from a stopped player. Picking a
     * station is a request to hear it, but on a cold launch the player is prepared with
     * `playWhenReady = false`, so inferring intent from "were we already playing" meant
     * a tap selected the station and then sat silent.
     */
    private suspend fun applyStreamSource(source: StreamSource, startPlayback: Boolean = false) {
        val item = adoptStreamSource(source) ?: return
        // A new station starts with a clean slate; its own failures are reported afresh,
        // with the whole reconnect budget, and nothing scheduled for the old one survives.
        cancelReconnect()
        recovery.onRecovered()
        reportFailure(null)
        // Read after adopting: a playlist fetch may have suspended, and the old stream
        // keeps playing meanwhile.
        val wasPlaying = player?.isPlaying == true
        player?.stop()
        player?.setMediaItem(item)
        player?.prepare()
        if (wasPlaying || startPlayback) {
            // A station switch while playing keeps playWhenReady, so onPlayWhenReadyChanged
            // never hears of it. Picking a station in the app is the usual way here.
            onPlayRequested(PlayTrigger.APP)
            player?.play()
        } else {
            // Prepared but paused: a fresh pause as far as the release clock is concerned.
            cancelPausedRelease()
            schedulePausedRelease()
        }
        Log.d(TAG, "Stream source changed to ${source.title ?: LogRedaction.url(source.url)}")
    }

    /**
     * Starts a time-to-first-audio measurement. The origin is, in order: what an entry point
     * announced ([TimeToFirstAudio.noteTrigger]), the controller whose command this is, [fallback].
     */
    @OptIn(UnstableApi::class)
    private fun onPlayRequested(fallback: PlayTrigger) {
        val session = mediaSession
        val controllerTrigger = session?.controllerForCurrentRequest?.let { playTriggerOf(session, it) }
        timeToFirstAudio.onPlayRequested(controllerTrigger ?: fallback, DeviceConditions.networkCost(this))
    }

    @OptIn(UnstableApi::class)
    private fun playTriggerOf(session: MediaSession, controller: MediaSession.ControllerInfo): PlayTrigger = when {
        session.isMediaNotificationController(controller) -> PlayTrigger.NOTIFICATION

        session.isAutomotiveController(controller) || session.isAutoCompanionController(controller) ->
            PlayTrigger.AUTO

        // The app's own screens, and the Quick Settings tile once it has a controller.
        controller.packageName == packageName -> PlayTrigger.APP

        else -> PlayTrigger.MEDIA_SESSION
    }

    private fun releaseEqualizer() {
        try {
            equalizer?.release()
            equalizer = null
            Log.d(TAG, "Equalizer released")
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing equalizer", e)
        }
    }

    companion object {
        private const val TAG = "RadioPlaybackService"

        /**
         * Whether the service exists in this process. "What's playing?" checks it before
         * connecting a controller, because binding would create the service — and preparing
         * a stream — only to answer "nothing is playing".
         */
        @Volatile
        var isRunning: Boolean = false
            internal set

        /** Distinct tag so join/rebuffer numbers can be scraped without the rest of the log. */
        private const val TAG_PLAYBACK_STATS = "SirPlaybackStats"
        private const val TAG_TTFA = "SirTtfa"

        // Stream configuration
        private const val DEFAULT_STREAM_URL = StreamConfig.DEFAULT_STREAM_URL
        private const val DEFAULT_STATION_NAME = "SIR"

        // Media session & notification
        private const val MEDIA_SESSION_ID = "will_radio_session"
        private const val CHANNEL_ID = "radio_playback_channel"
        private const val NOTIFICATION_ID = 1001

        /** Whether DVR 30-second replay controls are surfaced to media controllers. */
        const val SEEKBACK_ENABLED = false

        private val SEEK_BACK_INCREMENT = 30.seconds

        /** Capacity in bytes of the DVR time-shift ring buffer (512 KB, ~64s at 64 kbps). */
        internal const val REPLAY_BUFFER_SIZE = 524_288
        private const val STREAM_BYTES_PER_SEC = 8_000 // 64kbps

        // Intent actions
        private const val ACTION_STOP = "com.cascadiacollections.sir.action.STOP"

        /** Service action / session command to start or resume playback. */
        const val ACTION_PLAY = "com.cascadiacollections.sir.action.PLAY"

        /** Service action / session command to pause playback. */
        const val ACTION_PAUSE = "com.cascadiacollections.sir.action.PAUSE"

        /** Service action / session command to seek back in the time-shift buffer. */
        const val ACTION_SEEK_BACK = "com.cascadiacollections.sir.action.SEEK_BACK"

        /** Service action / session command to return playback to the live edge. */
        const val ACTION_GO_LIVE = "com.cascadiacollections.sir.action.GO_LIVE"

        /** Service action / session command to configure the sleep timer using [EXTRA_SLEEP_TIMER_MINUTES]. */
        const val ACTION_SET_SLEEP_TIMER = "com.cascadiacollections.sir.action.SET_SLEEP_TIMER"

        /** Service action / session command to apply an [EqualizerPreset] via [EXTRA_EQUALIZER_PRESET]. */
        const val ACTION_SET_EQUALIZER = "com.cascadiacollections.sir.action.SET_EQUALIZER"

        /** Service action to play a station matching [EXTRA_SEARCH_QUERY] from Assistant search. */
        const val ACTION_PLAY_FROM_SEARCH = "com.cascadiacollections.sir.action.PLAY_FROM_SEARCH"

        /** Service action / session command to apply custom equalizer gains via [EXTRA_EQUALIZER_BANDS]. */
        const val ACTION_SET_EQUALIZER_BANDS = "com.cascadiacollections.sir.action.SET_EQUALIZER_BANDS"

        /** Play an automation link; carries [EXTRA_STATION_ID], or none to play the selection. */
        const val ACTION_PLAY_LINK = "com.cascadiacollections.sir.action.PLAY_LINK"

        /** Session command behind the notification heart: toggle the selection in My Stations. */
        const val ACTION_TOGGLE_FAVORITE = "com.cascadiacollections.sir.action.TOGGLE_FAVORITE"

        /** Integer extra specifying sleep timer duration in minutes (`0` cancels). */
        const val EXTRA_SLEEP_TIMER_MINUTES = "sleep_timer_minutes"

        /** Integer ordinal extra specifying an [EqualizerPreset]. */
        const val EXTRA_EQUALIZER_PRESET = "equalizer_preset"

        /** String extra carrying the spoken/typed station search query. */
        const val EXTRA_SEARCH_QUERY = "search_query"

        /** Float array extra carrying normalized custom equalizer band gains (`-1f..1f`). */
        const val EXTRA_EQUALIZER_BANDS = "equalizer_bands"

        /** String extra identifying the station UUID to start via [ACTION_PLAY_LINK]. */
        const val EXTRA_STATION_ID = "station_id"

        /** Optional on [ACTION_PLAY]: a [PlayTrigger.label] saying where the tap came from. */
        const val EXTRA_PLAY_TRIGGER = "play_trigger"

        /**
         * [MediaMetadata.extras] key: whether the current metadata update carries a
         * genuinely resolved ICY track, as opposed to the station-name/generic
         * fallback. See [publishResolvedMetadata].
         */
        const val EXTRA_HAS_RESOLVED_TRACK = "has_resolved_track"

        /**
         * [MediaMetadata.extras] key: whether the artist is a resolved ICY artist rather than
         * the generic stream description that otherwise fills the slot.
         */
        const val EXTRA_HAS_RESOLVED_ARTIST = "has_resolved_artist"

        /**
         * [MediaMetadata.extras] key: the station's display name. Once a track resolves the
         * title and artist belong to the song, so this is the only place the station is left —
         * "What's playing?" ([NowPlayingAnnounceActivity]) reads it.
         */
        const val EXTRA_STATION_NAME = "station_name"

        /**
         * [MediaMetadata.extras] key for the actual playable stream URL of the current
         * item. Public (unlike the fields it mirrors) because MediaItem's own URI
         * (`LocalConfiguration`) never crosses the MediaController boundary — this is
         * how a controller elsewhere in the process, such as the :cast module's own
         * MediaController, can learn the real URL to hand to a Chromecast session.
         */
        const val EXTRA_STREAM_URL = "stream_url"

        /**
         * [MediaMetadata.extras] key for the MIME type of [EXTRA_STREAM_URL], present only
         * when the player was told one explicitly (HLS). Absent means a progressive stream.
         */
        const val EXTRA_STREAM_MIME_TYPE = "stream_mime_type"

        /** [MediaMetadata.extras] key: the current track's album art URL, when one was found. */
        const val EXTRA_ALBUM_ART_URL = "album_art_url"

        /** [MediaMetadata.extras] key: the current track's Apple Music page, when one was found. */
        const val EXTRA_TRACK_VIEW_URL = "track_view_url"

        /** [MediaMetadata.extras] key: whether audio is currently muted for an announced ad break. */
        const val EXTRA_AD_BREAK_MUTED = "ad_break_muted"

        private val USER_AGENT = "SIR Android/${Build.VERSION.SDK_INT}"
        private const val MS_PER_MINUTE = 60_000
        private const val MS_PER_SECOND = 1_000

        /**
         * Where the sleep timer's deadline is persisted. Not the service's scope: the timer
         * firing, ACTION_STOP and onDestroy all end the service, whose scope is then cancelled
         * before (or while) the write runs, and a lost "cleared" left a deadline behind for
         * the next start to restore. One Main-dispatched scope keeps the writes in order.
         */
        private val sleepTimerWrites = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private const val SEEK_BACK_REVEAL_MARGIN_MS = 2_000L
        private const val MAX_LIVE_PLAYBACK_SPEED = 1.02f
        private const val MIN_LIVE_PLAYBACK_SPEED = 0.98f
    }
}
