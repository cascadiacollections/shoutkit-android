package com.cascadiacollections.sir

import android.app.SearchManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * [MainActivity] acts on the intent that launched it once. A recreated activity (rotation,
 * dark mode, a language change, or a restore after process death) is handed that same
 * intent again, with saved state, and must not replay it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityRecreateTest {

    private val app get() = RuntimeEnvironment.getApplication()

    @Before
    fun drainStartedServices() {
        shadowOf(app).clearStartedServices()
    }

    @Test
    fun `a play shortcut starts playback on launch`() {
        Robolectric.buildActivity(MainActivity::class.java, shortcutPlay()).create()

        assertThat(shadowOf(app).nextStartedService?.action).isEqualTo(RadioPlaybackService.ACTION_PLAY)
    }

    @Test
    fun `a recreated activity does not replay its play shortcut`() {
        // The listener paused since; turning the phone must not start the stream again.
        Robolectric.buildActivity(MainActivity::class.java, shortcutPlay()).create(Bundle())

        assertThat(shadowOf(app).nextStartedService).isNull()
    }

    @Test
    fun `a recreated activity does not replay its voice search`() {
        val search = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .setClass(app, MainActivity::class.java)
            .putExtra(SearchManager.QUERY, "jazz")

        Robolectric.buildActivity(MainActivity::class.java, search).create(Bundle())

        assertThat(shadowOf(app).nextStartedService).isNull()
    }

    @Test
    fun `a station link selects the station on launch`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java, stationLink()).create().get()

        assertThat(activity.pendingStationId.value).isEqualTo(STATION_ID)
    }

    @Test
    fun `a recreated activity does not replay its station link`() {
        // The listener has picked another station since; the old link must not switch back.
        val activity = Robolectric.buildActivity(MainActivity::class.java, stationLink()).create(Bundle()).get()

        assertThat(activity.pendingStationId.value).isNull()
    }

    private fun shortcutPlay() =
        Intent("com.cascadiacollections.sir.SHORTCUT_PLAY").setClass(app, MainActivity::class.java)

    private fun stationLink() = Intent(Intent.ACTION_VIEW, Uri.parse("sir://station/$STATION_ID"))
        .setClass(app, MainActivity::class.java)

    private companion object {
        const val STATION_ID = "a5314180-7573-4b46-aafc-51ed2d5b9e71"
    }
}
