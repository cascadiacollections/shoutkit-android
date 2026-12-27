package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.Test

class SongTitleFilterTest {

    private fun accepts(title: String?, artist: String? = null, station: String? = "KEXP 90.3 FM") =
        SongTitleFilter.isLikelySongTitle(IcyTrack(title = title, artist = artist), station)

    @Test
    fun `an ordinary song passes`() {
        assertThat(accepts("Dreams", artist = "Fleetwood Mac")).isTrue()
    }

    @Test
    fun `a one-word title with no artist still passes`() {
        assertThat(accepts("September")).isTrue()
    }

    @Test
    fun `an unusual title is kept rather than guessed about`() {
        // The filter defaults to keeping everything; only positive junk signals reject.
        assertThat(accepts("¿Dónde Estás?", artist = "Café Tacvba")).isTrue()
    }

    @Test
    fun `a missing title is rejected`() {
        assertThat(accepts(null)).isFalse()
        assertThat(accepts("   ")).isFalse()
    }

    @Test
    fun `a URL is rejected`() {
        assertThat(accepts("https://kexp.org")).isFalse()
        assertThat(accepts("Listen at www.kexp.org")).isFalse()
    }

    @Test
    fun `a bare domain is rejected but a title containing a word with a dot is not`() {
        assertThat(accepts("kexp.org")).isFalse()
        assertThat(accepts("Mrs. Robinson", artist = "Simon & Garfunkel")).isTrue()
    }

    @Test
    fun `the station plugging itself is rejected regardless of punctuation`() {
        assertThat(accepts("KEXP903FM")).isFalse()
        assertThat(accepts("kexp 90.3 fm")).isFalse()
    }

    @Test
    fun `promotional copy is rejected in either half`() {
        assertThat(accepts("Download our app today")).isFalse()
        assertThat(accepts("Dreams", artist = "Brought to you by Acme")).isFalse()
    }

    @Test
    fun `promotional copy is still rejected next to punctuation`() {
        assertThat(accepts("Like us on Facebook!")).isFalse()
        assertThat(accepts("ON AIR: The Morning Show")).isFalse()
        assertThat(accepts("Stay tuned...")).isFalse()
    }

    @Test
    fun `a promo phrase inside a longer word is not promotional copy`() {
        // "on air" inside "Don Airey" and "Bon Air"; "call now" inside "Recall Nowhere".
        assertThat(accepts("Lost in Hollywood", artist = "Don Airey")).isTrue()
        assertThat(accepts("Bon Air", artist = "Example Band")).isTrue()
        assertThat(accepts("Recall Nowhere", artist = "Example Band")).isTrue()
    }

    @Test
    fun `a promo phrase touching a supplementary letter or digit is not a standalone word`() {
        // U+1D400 is MATHEMATICAL BOLD CAPITAL A, U+1D7CF is MATHEMATICAL BOLD DIGIT ONE.
        val boldA = "\uD835\uDC00"
        val bold1 = "\uD835\uDFCF"
        assertThat(accepts("Don ${boldA}irey")).isTrue()
        assertThat(accepts("On air$boldA")).isTrue()
        assertThat(accepts("${bold1}on air")).isTrue()
        assertThat(accepts("On air$bold1")).isTrue()
    }

    @Test
    fun `station comparison and bare id check respect supplementary letters and digits`() {
        val boldA = "\uD835\uDC00"
        val boldB = "\uD835\uDC01"
        val bold1 = "\uD835\uDFCF"
        val bold2 = "\uD835\uDFD0"
        // Station plugs made only of supplementary letters/digits still match the station.
        assertThat(accepts("$boldA$boldB", station = "$boldA $boldB")).isFalse()
        // Distinct supplementary letters or digits keep names apart instead of collapsing.
        assertThat(accepts("Radio $bold2", station = "Radio $bold1")).isTrue()
        assertThat(accepts("FM $boldB", station = "FM $boldA")).isTrue()
        // A bare single-word ID containing a supplementary digit is rejected without an artist.
        assertThat(accepts("SIR$bold1$bold2")).isFalse()
        assertThat(accepts("SIR$bold1$bold2", artist = "Phoenix")).isTrue()
    }

    @Test
    fun `a real song title that only resembles a plug is kept`() {
        assertThat(accepts("Not Like Us", artist = "Kendrick Lamar")).isTrue()
        assertThat(accepts("People Like Us", artist = "Kelly Clarkson")).isTrue()
    }

    @Test
    fun `a bare placeholder token is rejected`() {
        assertThat(accepts("Unknown")).isFalse()
        assertThat(accepts("offline")).isFalse()
        assertThat(accepts("SIR12345")).isFalse()
    }

    @Test
    fun `a numeric token with an artist is kept`() {
        // "1901" by Phoenix would be rejected as a bare ID with no artist, but the artist
        // makes it plainly a real track.
        assertThat(accepts("1901", artist = "Phoenix")).isTrue()
    }

    @Test
    fun `a null station name skips the station check rather than failing it`() {
        // Rejected only because it matches the station, so a null station must keep it.
        assertThat(accepts("KEXP Radio", station = "KEXP Radio")).isFalse()
        assertThat(accepts("KEXP Radio", station = null)).isTrue()
    }
}
