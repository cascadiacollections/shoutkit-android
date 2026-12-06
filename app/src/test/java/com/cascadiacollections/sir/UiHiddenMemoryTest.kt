package com.cascadiacollections.sir

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.os.Looper
import androidx.media3.common.Player
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isSameInstanceAs
import assertk.assertions.isTrue
import coil3.ImageLoader
import coil3.asImage
import coil3.memory.MemoryCache
import com.cascadiacollections.sir.ui.theme.AppImageLoader
import io.mockk.mockk
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/**
 * The real [SirApp] wiring: with playback's service running, the UI leaving the screen gives
 * back the artwork cache and leaves the service, its session and its player alone.
 *
 * `onTrimMemory` is never called here, as it is not on a device while the service is in the
 * foreground: activity lifecycle alone has to do it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = SirApp::class)
class UiHiddenMemoryTest {

    private lateinit var serviceController: ServiceController<RadioPlaybackService>

    // Held for the test's life, as Coil's singleton holds the app's: AppImageLoader itself only
    // keeps a weak reference.
    private val loader: ImageLoader = AppImageLoader.create(RuntimeEnvironment.getApplication())
    private val cache: MemoryCache = checkNotNull(loader.memoryCache)

    @Before
    fun setUp() {
        serviceController = Robolectric.buildService(RadioPlaybackService::class.java).create()
    }

    @After
    fun tearDown() {
        serviceController.destroy()
    }

    private fun player(): Player = checkNotNull(serviceController.get().onGetSession(mockk(relaxed = true))).player

    private fun browseArtwork(prefix: String) = repeat(30) {
        cache[MemoryCache.Key("$prefix-$it")] =
            MemoryCache.Value(Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).asImage())
    }

    @Test
    fun `leaving the app releases artwork and does not touch playback`() {
        val player = player()
        serviceController.get().onStartCommand(
            Intent(RuntimeEnvironment.getApplication(), RadioPlaybackService::class.java)
                .setAction(RadioPlaybackService.ACTION_PLAY),
            0,
            1
        )
        shadowOf(Looper.getMainLooper()).idle()
        val playWhenReady = player.playWhenReady
        val mediaItem = player.currentMediaItem
        assertThat(mediaItem).isNotNull()

        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        repeat(5) { round ->
            browseArtwork("round-$round")

            activity.pause().stop()
            shadowOf(Looper.getMainLooper()).idle()

            assertThat(cache.keys).isEmpty()
            assertThat(RadioPlaybackService.isRunning).isTrue()
            assertThat(player()).isSameInstanceAs(player)
            assertThat(player.playWhenReady).isEqualTo(playWhenReady)
            assertThat(player.currentMediaItem).isEqualTo(mediaItem)

            // Robolectric's restart() runs onRestart and onStart, as the platform does.
            activity.restart().resume()
        }
        activity.pause().stop().destroy()
    }

    @Test
    fun `a rotation keeps the artwork`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        browseArtwork("rotation")
        val cached = cache.keys.size

        activity.configurationChange()

        assertThat(cache.keys.size).isEqualTo(cached)
        activity.pause().stop().destroy()
    }
}
