package com.cascadiacollections.sir.core.playback

import android.media.AudioManager
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import java.time.Duration
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The expiry check [ServiceNetworkResume] posts on the service's handler. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServiceNetworkResumeTest {

    private class FakeWatch : NetworkWatch {
        var listener: NetworkWatch.Listener? = null

        override fun validatedDefaultNetwork(): Long? = null

        override fun register(listener: NetworkWatch.Listener) {
            this.listener = listener
        }

        override fun unregister() {
            listener = null
        }
    }

    private val looper = shadowOf(Looper.getMainLooper())
    private val handler = Handler(Looper.getMainLooper())
    private val watch = FakeWatch()
    private var now = 0L
    private var resumed = 0
    private val resume = ServiceNetworkResume(
        handler = handler,
        watch = watch,
        otherAudioActive = { false },
        onResume = { resumed++ },
        clock = { now }
    )

    @Test
    fun `stops waiting when the window ends`() {
        assertThat(resume.waitForNetwork(StreamFailure.NoNetwork, playbackWanted = true)).isTrue()

        advance(NetworkResume.WINDOW_MS - 1)
        assertThat(resume.isWaiting).isTrue()
        advance(1)

        assertThat(resume.isWaiting).isFalse()
        assertThat(watch.listener == null).isTrue()
        assertThat(hasPendingTasks()).isFalse()
    }

    @Test
    fun `an expiry check that fires early (deep sleep) waits out the rest`() {
        resume.waitForNetwork(StreamFailure.NoNetwork, playbackWanted = true)

        // The handler's clock ran the whole window, the monotonic clock only half of it.
        now += NetworkResume.WINDOW_MS / 2
        looper.idleFor(Duration.ofMillis(NetworkResume.WINDOW_MS))
        assertThat(resume.isWaiting).isTrue()

        now += NetworkResume.WINDOW_MS / 2
        looper.idleFor(Duration.ofMillis(NetworkResume.WINDOW_MS / 2))
        assertThat(resume.isWaiting).isFalse()
    }

    @Test
    fun `a resume or a reset cancels the expiry check`() {
        resume.waitForNetwork(StreamFailure.NoNetwork, playbackWanted = true)
        watch.listener?.onValidated(WIFI)
        assertThat(resumed).isEqualTo(1)
        assertThat(hasPendingTasks()).isFalse()

        resume.waitForNetwork(StreamFailure.NoNetwork, playbackWanted = true)
        resume.reset()
        assertThat(hasPendingTasks()).isFalse()
        assertThat(watch.listener == null).isTrue()
    }

    @Test
    fun `nothing is posted when it does not wait`() {
        assertThat(resume.waitForNetwork(StreamFailure.Unplayable, playbackWanted = true)).isFalse()
        assertThat(resume.waitForNetwork(StreamFailure.NoNetwork, playbackWanted = false)).isFalse()

        assertThat(hasPendingTasks()).isFalse()
        assertThat(watch.listener == null).isTrue()
    }

    @Test
    fun `other audio means a call or another app's music`() {
        val audioManager = RuntimeEnvironment.getApplication().getSystemService(AudioManager::class.java)
        assertThat(audioManager.isOtherAudioActive()).isFalse()

        audioManager.mode = AudioManager.MODE_IN_CALL
        assertThat(audioManager.isOtherAudioActive()).isTrue()

        audioManager.mode = AudioManager.MODE_NORMAL
        shadowOf(audioManager).setIsMusicActive(true)
        assertThat(audioManager.isOtherAudioActive()).isTrue()
    }

    @Test
    fun `the service wiring holds a default-network callback only while waiting`() {
        val context = RuntimeEnvironment.getApplication()
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val wired = ServiceNetworkResume.create(context, handler, onResume = { resumed++ })

        wired.waitForNetwork(StreamFailure.NoNetwork, playbackWanted = true)
        assertThat(shadowOf(connectivity).networkCallbacks.size).isEqualTo(1)

        wired.reset()
        assertThat(shadowOf(connectivity).networkCallbacks.isEmpty()).isTrue()
        assertThat(hasPendingTasks()).isFalse()
    }

    private fun advance(ms: Long) {
        now += ms
        looper.idleFor(Duration.ofMillis(ms))
    }

    // Robolectric reports Duration.ZERO when nothing is scheduled on the looper.
    private fun hasPendingTasks(): Boolean = looper.nextScheduledTaskTime != Duration.ZERO

    private companion object {
        const val WIFI = 100L
    }
}
