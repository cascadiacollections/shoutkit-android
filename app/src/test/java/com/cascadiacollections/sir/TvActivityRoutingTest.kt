package com.cascadiacollections.sir

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How a TV is recognised, and what [MainActivity] hands over to [TvActivity]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TvActivityRoutingTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    @Config(qualifiers = "television")
    fun `a television is recognised`() {
        assertThat(TvActivity.isTelevision(context)).isTrue()
    }

    @Test
    fun `a phone is not a television`() {
        assertThat(TvActivity.isTelevision(context)).isFalse()
    }

    @Test
    fun `a station link is forwarded to the TV home intact`() {
        val link = Intent(Intent.ACTION_VIEW, Uri.parse("sir://station/96062a7b-0601-11e8-ae97-52543be04c81"))

        val forwarded = TvActivity.forward(context, link)

        assertThat(forwarded.component?.className).isEqualTo(TvActivity::class.java.name)
        assertThat(forwarded.action).isEqualTo(Intent.ACTION_VIEW)
        assertThat(StationDeepLink.stationId(forwarded)).isEqualTo("96062a7b-0601-11e8-ae97-52543be04c81")
    }

    @Test
    fun `a plain launch, or a recreated activity's missing intent, forwards nothing to play`() {
        val forwarded = TvActivity.forward(context, null)

        assertThat(forwarded.component?.className).isEqualTo(TvActivity::class.java.name)
        assertThat(forwarded.action).isNull()
        assertThat(StationDeepLink.stationId(forwarded)).isNull()
    }
}
