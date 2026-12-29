package com.cascadiacollections.sir.wear

import android.os.Looper
import androidx.media3.session.MediaController
import assertk.assertThat
import assertk.assertions.isFalse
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Verifies [WearActivity] cancels or releases an in-flight [MediaController] future when
 * its composition is disposed before the connection listener runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WearActivityMediaControllerTest {

    @Test
    fun `onDestroy cancels an in-flight MediaController future`() {
        mockkConstructor(MediaController.Builder::class)
        try {
            val future = SettableFuture.create<MediaController>()
            every { anyConstructed<MediaController.Builder>().buildAsync() } returns future

            val activityController = Robolectric.buildActivity(WearActivity::class.java).setup()
            shadowOf(Looper.getMainLooper()).idle()
            assertThat(future.isCancelled).isFalse()

            activityController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()

            assertThat(future.isCancelled).isTrue()
        } finally {
            unmockkConstructor(MediaController.Builder::class)
        }
    }

    @Test
    fun `onDestroy releases a MediaController completed before its listener ran`() {
        mockkConstructor(MediaController.Builder::class)
        try {
            val future = SettableFuture.create<MediaController>()
            val ctrl = mockk<MediaController>(relaxed = true)
            every { anyConstructed<MediaController.Builder>().buildAsync() } returns future

            val activityController = Robolectric.buildActivity(WearActivity::class.java).setup()
            shadowOf(Looper.getMainLooper()).idle()

            future.set(ctrl)
            activityController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()

            verify(atLeast = 1) { ctrl.release() }
            verify(exactly = 0) { ctrl.addListener(any()) }
        } finally {
            unmockkConstructor(MediaController.Builder::class)
        }
    }
}
