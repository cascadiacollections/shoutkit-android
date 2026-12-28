package com.cascadiacollections.sir.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.MediaStyleNotificationHelper
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.playback.IcyMetaInt
import com.cascadiacollections.sir.core.playback.LogRedaction
import com.cascadiacollections.sir.core.playback.OkHttpPlaylistSource
import com.cascadiacollections.sir.core.playback.PlaylistResolver
import com.cascadiacollections.sir.core.playback.ServiceNetworkResume
import com.cascadiacollections.sir.core.playback.StreamCandidates
import com.cascadiacollections.sir.core.playback.StreamConfig
import com.cascadiacollections.sir.core.playback.StreamEndpoint
import com.cascadiacollections.sir.core.playback.StreamEndpoints
import com.cascadiacollections.sir.core.playback.StreamMetadata
import com.cascadiacollections.sir.core.playback.StreamMetadataResolver
import com.cascadiacollections.sir.core.playback.StreamUrlKind
import com.cascadiacollections.sir.core.playback.TimedStreamMetadata
import com.cascadiacollections.sir.notificationcolors.NotificationAccentColor
import com.cascadiacollections.sir.okhttp.streaming.StreamingHttpClientFactory
import com.cascadiacollections.sir.wear.sync.WatchStationStore
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json

private const val TAG = "WearPlaybackService"
private const val STREAM_URL = StreamConfig.DEFAULT_STREAM_URL
private const val SESSION_ID = "sir_wear_session"
private const val CHANNEL_ID = "wear_radio_playback"
private const val NOTIFICATION_ID = 2001
private val USER_AGENT = "SIR Wear/${Build.VERSION.SDK_INT}"

/**
 * Standalone playback on the watch. Plays the SIR stream by default; [ACTION_PLAY_STATION]
 * switches to any station (the Recent Stations list), [ACTION_PLAY_LAST] to the station
 * last played on the phone (the "Play last" complication and tile), and [ACTION_STOP]
 * stops and leaves the foreground.
 *
 * There is one playback notification, Media3's media notification under [NOTIFICATION_ID],
 * and Media3 moves the service in and out of the foreground with it, as on the phone. A start
 * through `startForegroundService` still has to call `startForeground` at once, before Media3
 * has built its notification; [enterForeground] does that under the same ID, so it never adds
 * a second one.
 */
class WearPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())

    // The phone's reconnect budget (2 s, 4 s and 8 s), then up to ten minutes waiting for the
    // network to come back. Set in onCreate.
    private var recovery: WearPlaybackRecovery? = null

    private val scope = MainScope()

    // Turns a station URL that is a playlist (.pls, .m3u, .xspf, .asx) into its streams, as on
    // the phone. Set in onCreate, on the streaming client.
    private var playlistResolver: PlaylistResolver? = null

    // The playlist fetch for the station being started, cancelled by another station or Stop.
    private var resolveJob: Job? = null

    // The streams of the station on the player, tried in order until one plays.
    private var candidates: StreamCandidates = StreamCandidates.of(StreamEndpoint(STREAM_URL))
    private var currentStation: Station? = null

    // The track the stream on the player last announced, as published to its item. Reset
    // with every item the service sets, since a fresh item carries no track.
    private val metadataResolver = StreamMetadataResolver(
        staticTitles = StreamConfig.DEFAULT_STREAM_STATIC_TITLES,
        staticArtists = StreamConfig.DEFAULT_STREAM_STATIC_ARTISTS
    )
    private var streamMetadata = StreamMetadata()

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()

        createNotificationChannel()
        // Media3's provider, under this service's ID and channel: the one notification.
        setMediaNotificationProvider(
            object : DefaultMediaNotificationProvider(
                this,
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

        // Media3 reads icy-metaint leniently; drop a header the other clients would refuse.
        val okHttpClient = StreamingHttpClientFactory.newBuilder().addInterceptor(IcyMetaInt.HeaderFilter).build()
        playlistResolver = PlaylistResolver(OkHttpPlaylistSource(okHttpClient, USER_AGENT))

        val httpDataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
            .setDefaultRequestProperties(
                mapOf(
                    "Icy-MetaData" to "1",
                    "User-Agent" to USER_AGENT
                )
            )

        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(httpDataSourceFactory)
            .setLoadErrorHandlingPolicy(WearLoadErrorHandlingPolicy())

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            // Headphones disconnecting pause playback, as on the phone. That also ends a wait
            // for the network, so a stream heard in headphones never resumes on the speaker.
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                val playbackRecovery = WearPlaybackRecovery(this, handler, ::tryNextStream) { onResume ->
                    // Recheck: the watch's network is usually the phone's Bluetooth proxy,
                    // which stays validated while the phone has no signal (NetworkResume).
                    ServiceNetworkResume.create(
                        context = this@WearPlaybackService,
                        handler = handler,
                        onResume = onResume,
                        recheckOnGiveUp = true,
                        logTag = TAG
                    )
                }
                recovery = playbackRecovery
                addListener(playbackRecovery)
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) candidates.onReady()
                    }

                    // Tracks come from the timed metadata, never from onMediaMetadataChanged,
                    // which reports the item's own title: the station, then the track this
                    // service published (TimedStreamMetadata).
                    override fun onMetadata(metadata: Metadata) = onTimedMetadata(metadata)
                })
                setMediaItem(mediaItemFor(defaultStation()))
                prepare()
            }

        // Managed from the start, not only once a controller binds: Media3 posts its
        // notification, and keeps the service in the foreground while playing, only for
        // sessions the service manages.
        mediaSession = MediaSession.Builder(this, player)
            .setId(SESSION_ID)
            .build()
            .also(::addSession)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopPlayback()
                return START_NOT_STICKY
            }

            ACTION_PLAY_STATION -> {
                enterForeground()
                val station = intent.getStringExtra(EXTRA_STATION)?.let(::decodeStation)
                play(station?.takeIf { it.isPlayable } ?: defaultStation())
            }

            ACTION_PLAY_LAST -> {
                enterForeground()
                play(WatchStationStore.from(this).load().last?.takeIf { it.isPlayable } ?: defaultStation())
            }

            // Started by startForegroundService() to resume: honour that contract again,
            // since a previous Stop may have left the foreground.
            null -> enterForeground()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        // Unregisters the network callback, if one is waiting.
        recovery?.reset()
        scope.cancel()
        handler.removeCallbacksAndMessages(null)
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    private fun defaultStation(): Station = WearStations.default(getString(R.string.station_name), STREAM_URL)

    private fun mediaItemFor(station: Station): MediaItem =
        WearStations.mediaItem(station, getString(R.string.stream_description))

    private fun play(station: Station) {
        val player = mediaSession?.player ?: return
        recovery?.reset()
        resolveJob?.cancel()
        val url = station.streamUrl
        val resolver = playlistResolver
        when {
            isLoadedStream(player, station) -> {
                // Idle after a failure, or ended after a live stream closed: stop first so
                // prepare() isn't ignored, and rebuild the media source for the same item.
                val item = player.currentMediaItem
                if (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) {
                    if (player.playbackState != Player.STATE_IDLE) player.stop()
                    if (item != null) player.setMediaItem(item, true) else player.seekToDefaultPosition()
                }
                player.prepare()
                player.play()
            }

            // The current stream keeps playing while the playlist loads, as on the phone.
            resolver != null && StreamEndpoints.classify(url, station.isHls) == StreamUrlKind.PLAYLIST -> {
                resolveJob = scope.launch {
                    val resolution = runInterruptible(Dispatchers.IO) { resolver.resolve(url) }
                    start(station, StreamEndpoints.fromResolution(url, resolution))
                }
            }

            else -> start(station, listOf(StreamEndpoint(url, station.isHls)))
        }
    }

    private fun isLoadedStream(player: Player, station: Station): Boolean {
        val item = player.currentMediaItem
        if (item == null || item.mediaId != WearStations.mediaId(station)) return false
        val loaded = currentStation
        return if (loaded != null) {
            loaded.streamUrl == station.streamUrl && loaded.isHls == station.isHls
        } else {
            val config = item.localConfiguration
            config != null &&
                config.uri.toString() == station.streamUrl &&
                (config.mimeType == MimeTypes.APPLICATION_M3U8) == station.isHls
        }
    }

    private fun start(station: Station, endpoints: List<StreamEndpoint>) {
        val player = mediaSession?.player ?: return
        currentStation = station
        candidates = StreamCandidates(endpoints)
        setItem(player, WearStations.mediaItem(station, getString(R.string.stream_description), candidates.current))
        player.prepare()
        player.play()
    }

    /** Puts [item] on [player]. A fresh item shows no track, so the last one is forgotten. */
    private fun setItem(player: Player, item: MediaItem) {
        streamMetadata = StreamMetadata()
        player.setMediaItem(item)
    }

    /**
     * The stream announced something: an ICY `StreamTitle`, or HLS ID3 frames. A real track
     * (split into artist and title, placeholders and station plugs dropped, as on the phone)
     * is published to the current item, which is how the watch app, the media notification
     * and the tile see it.
     */
    @VisibleForTesting
    @OptIn(UnstableApi::class)
    internal fun onTimedMetadata(metadata: Metadata) {
        val player = mediaSession?.player
        val item = player?.currentMediaItem
        val reported = MediaMetadata.Builder().populateFromMetadata(metadata).build()
        val raw = TimedStreamMetadata.read(reported.title, reported.artist)
        if (player == null || item == null || raw == null) return
        val stationName = (item.mediaMetadata.station ?: item.mediaMetadata.title)?.toString()
        val update = metadataResolver.resolve(streamMetadata, raw, stationName)
        streamMetadata = update.metadata
        if (update.notifyChanged) {
            Log.d(TAG, "Track: ${update.metadata.artist} - ${update.metadata.trackTitle}")
            val published = WearStations.withTrack(item, update.metadata, getString(R.string.stream_description))
            player.replaceMediaItem(player.currentMediaItemIndex, published)
        }
    }

    /**
     * The entry on the player failed before anything of this station played: tries the
     * playlist's next one. When every entry failed, puts the first back for the reconnect and
     * returns false, leaving the failure to the reconnect budget.
     */
    private fun tryNextStream(): Boolean {
        val player = mediaSession?.player
        val station = currentStation
        if (player == null || station == null) return false
        val description = getString(R.string.stream_description)
        val next = candidates.next()
        if (next != null) {
            Log.w(TAG, "Stream failed; trying ${LogRedaction.url(next.url)}")
            setItem(player, WearStations.mediaItem(station, description, next))
            player.prepare()
        } else {
            val first = WearStations.mediaItem(station, description, candidates.current)
            if (player.currentMediaItem?.localConfiguration?.uri != first.localConfiguration?.uri) {
                setItem(player, first)
            }
        }
        return next != null
    }

    private fun stopPlayback() {
        resolveJob?.cancel()
        recovery?.reset()
        mediaSession?.player?.pause()
        mediaSession?.player?.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * Honours `startForegroundService`'s contract. Under Media3's notification ID, and with
     * Media3's notification once it has posted one, so this neither adds a notification nor
     * swaps Media3's for the placeholder (Media3's own start intent lands here too).
     */
    private fun enterForeground() {
        if (mediaSession == null) return
        startForeground(NOTIFICATION_ID, postedNotification() ?: buildPlaceholderNotification())
    }

    private fun postedNotification(): Notification? = getSystemService(NotificationManager::class.java)
        ?.activeNotifications
        ?.firstOrNull { it.id == NOTIFICATION_ID && it.tag == null }
        ?.notification

    /** Stands in for the moment between a start and Media3's first notification. */
    @OptIn(UnstableApi::class)
    private fun buildPlaceholderNotification() = run {
        val session = requireNotNull(mediaSession)
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, WearActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.station_name))
            .setContentText(getString(R.string.stream_description))
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setStyle(MediaStyleNotificationHelper.MediaStyle(session))
        NotificationAccentColor.applyTo(builder)
        builder.build()
    }

    companion object {
        const val ACTION_PLAY_STATION = "com.cascadiacollections.sir.wear.action.PLAY_STATION"
        const val ACTION_PLAY_LAST = "com.cascadiacollections.sir.wear.action.PLAY_LAST"
        const val ACTION_STOP = "com.cascadiacollections.sir.wear.action.STOP"
        const val EXTRA_STATION = "com.cascadiacollections.sir.wear.extra.STATION"

        private val json = Json { ignoreUnknownKeys = true }

        fun playStationIntent(context: Context, station: Station): Intent =
            Intent(context, WearPlaybackService::class.java)
                .setAction(ACTION_PLAY_STATION)
                .putExtra(EXTRA_STATION, json.encodeToString(Station.serializer(), station))

        fun playLastIntent(context: Context): Intent =
            Intent(context, WearPlaybackService::class.java).setAction(ACTION_PLAY_LAST)

        fun stopIntent(context: Context): Intent =
            Intent(context, WearPlaybackService::class.java).setAction(ACTION_STOP)

        internal fun decodeStation(raw: String): Station? =
            runCatching { json.decodeFromString(Station.serializer(), raw) }.getOrNull()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }
}
