package com.cascadiacollections.sir

import android.content.Intent
import android.os.Looper
import androidx.media3.session.MediaController
import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
import com.google.common.util.concurrent.SettableFuture
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import io.mockk.verify
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Tests for [RadioTileService] quick settings tile behavior.
 *
 * The tile connects to MediaController in onStartListening() which requires
 * a running MediaSession. Tests here exercise the null/disconnected paths
 * and controller future lifecycle without requiring full Media3 infrastructure.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioTileServiceTest {

    @Test
    fun `service can be instantiated`() {
        val service = RadioTileService()
        assertThat(service).isNotNull()
    }

    @Test
    fun `onStopListening with null controller does not crash`() {
        val service = RadioTileService()
        // controller is null by default — onStopListening should be safe
        service.onStopListening()
    }

    @Test
    fun `onStopListening can be called multiple times`() {
        val service = RadioTileService()
        service.onStopListening()
        service.onStopListening()
    }

    @Test
    fun `onStopListening cancels an in-flight MediaController future`() {
        mockkConstructor(MediaController.Builder::class)
        try {
            val future = SettableFuture.create<MediaController>()
            every { anyConstructed<MediaController.Builder>().buildAsync() } returns future

            val service = Robolectric.buildService(RadioTileService::class.java)
                .create()
                .get()

            service.onStartListening()
            assertThat(future.isCancelled).isFalse()

            service.onStopListening()
            shadowOf(Looper.getMainLooper()).idle()
            assertThat(future.isCancelled).isTrue()
        } finally {
            unmockkConstructor(MediaController.Builder::class)
        }
    }

    @Test
    fun `onStopListening releases a MediaController completed before its listener ran`() {
        mockkConstructor(MediaController.Builder::class)
        try {
            val future = SettableFuture.create<MediaController>()
            val ctrl = mockk<MediaController>(relaxed = true)
            every { anyConstructed<MediaController.Builder>().buildAsync() } returns future

            val service = Robolectric.buildService(RadioTileService::class.java)
                .create()
                .get()

            service.onStartListening()
            future.set(ctrl)
            service.onStopListening()
            shadowOf(Looper.getMainLooper()).idle()

            verify(atLeast = 1) { ctrl.release() }
            verify(exactly = 0) { ctrl.addListener(any()) }
        } finally {
            unmockkConstructor(MediaController.Builder::class)
        }
    }

    @Test
    fun `repeated onStartListening cancels the prior in-flight MediaController future`() {
        mockkConstructor(MediaController.Builder::class)
        try {
            val firstFuture = SettableFuture.create<MediaController>()
            val secondFuture = SettableFuture.create<MediaController>()
            every {
                anyConstructed<MediaController.Builder>().buildAsync()
            } returnsMany listOf(firstFuture, secondFuture)

            val service = Robolectric.buildService(RadioTileService::class.java)
                .create()
                .get()

            service.onStartListening()
            service.onStartListening()
            shadowOf(Looper.getMainLooper()).idle()

            assertThat(firstFuture.isCancelled).isTrue()
            assertThat(secondFuture.isCancelled).isFalse()

            service.onStopListening()
            shadowOf(Looper.getMainLooper()).idle()
            assertThat(secondFuture.isCancelled).isTrue()
        } finally {
            unmockkConstructor(MediaController.Builder::class)
        }
    }

    @Test
    fun `onClick with null controller starts foreground service`() {
        val controller = Robolectric.buildService(RadioTileService::class.java)
            .create()
            .get()

        // onClick with null controller (no session connected) should
        // start the service with ACTION_PLAY
        controller.onClick()

        val shadow = shadowOf(RuntimeEnvironment.getApplication())
        val startedService = shadow.nextStartedService
        assertThat(startedService, name = "Service should have been started").isNotNull()
    }

    @Test
    fun `onClick with null controller sends ACTION_PLAY intent`() {
        val controller = Robolectric.buildService(RadioTileService::class.java)
            .create()
            .get()

        controller.onClick()

        val shadow = shadowOf(RuntimeEnvironment.getApplication())
        // The ACTION_PLAY start is the only intent sent
        val intents = mutableListOf<Intent>()
        var intent = shadow.nextStartedService
        while (intent != null) {
            intents.add(intent)
            intent = shadow.nextStartedService
        }

        val actionPlayIntent = intents.find { it.action == RadioPlaybackService.ACTION_PLAY }
        assertThat(actionPlayIntent, name = "Should send ACTION_PLAY intent").isNotNull()
    }
}
