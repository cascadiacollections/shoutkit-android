package com.cascadiacollections.sir

import android.content.ComponentName
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.CancellationException

private const val TAG = "RadioTileService"

/**
 * Quick Settings tile allowing one-tap play/pause control of [RadioPlaybackService] and
 * displaying the active station name in its subtitle on Android 10+.
 */
class RadioTileService : TileService() {

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    override fun onStartListening() {
        super.onStartListening()
        releaseController()
        val token = SessionToken(this, ComponentName(this, RadioPlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            if (controllerFuture !== future) {
                if (future.isDone && !future.isCancelled) {
                    val _ = runCatching { future.get().release() }
                }
                return@addListener
            }
            try {
                val ctrl = future.get()
                controller = ctrl
                ctrl.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) = syncTile()
                    override fun onPlaybackStateChanged(state: Int) = syncTile()
                    override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = syncTile()
                })
                syncTile()
            } catch (_: CancellationException) {
                // Stopped listening before connection completed.
            } catch (e: Exception) {
                Log.e(TAG, "Tile failed to connect to media session", e)
                syncTile()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStopListening() {
        super.onStopListening()
        releaseController()
    }

    private fun releaseController() {
        val future = controllerFuture
        controllerFuture = null
        val ctrl = controller
        controller = null
        if (ctrl != null) {
            ctrl.release()
        } else if (future != null) {
            MediaController.releaseFuture(future)
        }
    }

    override fun onClick() {
        super.onClick()
        controller?.takeIf { it.isConnected }?.let { ctrl ->
            if (ctrl.isPlaying) ctrl.pause() else ctrl.play()
        } ?: run {
            // ACTION_PLAY starts playback, which is what puts the service in the
            // foreground; a bare start alongside it only added a startForeground()
            // deadline nothing was obliged to meet.
            ContextCompat.startForegroundService(
                this,
                android.content.Intent(this, RadioPlaybackService::class.java).apply {
                    action = RadioPlaybackService.ACTION_PLAY
                    putExtra(RadioPlaybackService.EXTRA_PLAY_TRIGGER, PlayTrigger.TILE.label)
                }
            )
        }
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val playing = controller?.isPlaying == true
        tile.state = if (playing) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(if (playing) R.string.pause else R.string.play)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Reflect the station actually playing, which is not always SIR's own
            // stream now that a directory station can be selected.
            tile.subtitle = controller?.mediaMetadata?.title?.toString()
                ?.takeIf { it.isNotBlank() }
                ?: getString(R.string.station_name)
        }
        tile.updateTile()
    }
}
