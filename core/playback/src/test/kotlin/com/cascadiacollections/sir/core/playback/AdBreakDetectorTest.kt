package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.Test

class AdBreakDetectorTest {

    @Test
    fun `real captured iHeart nested spot block cues are classified`() {
        val start = """StreamTitle=' - text="Spot Block Start" amgTrackId="9876543" length="00:00:00"';"""
        val end = """StreamTitle=' - text="Spot Block End" amgTrackId="9876543" length="00:00:00"';"""

        assertThat(AdBreakDetector.classify(start)).isEqualTo(AdBreakSignal.START)
        assertThat(AdBreakDetector.classify(end)).isEqualTo(AdBreakSignal.END)

        // Media3 IcyInfo.title unwraps StreamTitle='...' so the leading " - " arrives raw.
        val unwrappedStart = """ - text="Spot Block Start" amgTrackId="9876543" length="00:00:00""""
        val unwrappedEnd = """ - text="Spot Block End" amgTrackId="9876543" length="00:00:00""""
        assertThat(AdBreakDetector.classify(unwrappedStart)).isEqualTo(AdBreakSignal.START)
        assertThat(AdBreakDetector.classify(unwrappedEnd)).isEqualTo(AdBreakSignal.END)
    }

    @Test
    fun `AdsWizz and structured ad flags are classified`() {
        assertThat(AdBreakDetector.classify("""adw_ad="true" title="Sponsor Spot"""")).isEqualTo(AdBreakSignal.START)
        assertThat(AdBreakDetector.classify("""adw_ad="false" title="Back to Music"""")).isEqualTo(AdBreakSignal.END)
        assertThat(AdBreakDetector.classify("""isAd="true",title="Break"""")).isEqualTo(AdBreakSignal.START)
        assertThat(AdBreakDetector.classify("""isAd="false",title="Song"""")).isEqualTo(AdBreakSignal.END)
        assertThat(AdBreakDetector.classify("""type="ad" text="Capital One"""")).isEqualTo(AdBreakSignal.START)
        assertThat(AdBreakDetector.classify("""adId="abc123" title="Spot"""")).isEqualTo(AdBreakSignal.START)
    }

    @Test
    fun `plain-text ad placeholders and break phrases trigger START`() {
        assertThat(AdBreakDetector.classify("Advertisement")).isEqualTo(AdBreakSignal.START)
        assertThat(AdBreakDetector.classify("Commercial Break")).isEqualTo(AdBreakSignal.START)
        assertThat(AdBreakDetector.classify("Back after this message")).isEqualTo(AdBreakSignal.START)
        assertThat(AdBreakDetector.classify("Publicidad")).isEqualTo(AdBreakSignal.START)
        assertThat(AdBreakDetector.classify("Werbung")).isEqualTo(AdBreakSignal.START)
    }

    @Test
    fun `real songs and generic placeholders never false-positive`() {
        val nonAds = listOf(
            "Radiohead - Weird Fishes",
            "Daddy Yankee - Lo Que Pasó, Pasó",
            "Wisin & Yandel - Abusadora",
            "The Verve - Bitter Sweet Symphony",
            "Advertisement - Band Name",
            "Unknown",
            "Live",
            "Stream",
            "Bad Guy",
            "Addicted",
            ""
        )
        nonAds.forEach { raw ->
            assertThat(AdBreakDetector.classify(raw), raw).isEqualTo(AdBreakSignal.NONE)
        }
    }

    @Test
    fun `plain text with a resolved artist is not treated as an ad placeholder`() {
        assertThat(AdBreakDetector.classify("Advertisement", rawArtist = "The Band")).isEqualTo(AdBreakSignal.NONE)
    }
}
