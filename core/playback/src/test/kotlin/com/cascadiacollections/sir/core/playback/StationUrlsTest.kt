package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import org.junit.Test

/** The station address rule; the cases come from StationUrlRulesFuzzTest and shoutkit#331. */
class StationUrlsTest {

    private fun assertRefused(vararg urls: String) {
        for (url in urls) {
            assertThat(StationUrls.isStationUrl(url), url).isFalse()
            assertThat(StationUrls.isPlayableStreamUrl(url), url).isFalse()
        }
    }

    @Test
    fun `punycode that does not decode is refused and punycode that does is kept`() {
        // OkHttp took these as written; iOS, browsers and the extension refuse them.
        assertRefused("https://xn--a.example/live", "http://xn--/stream", "http://radio.xn--/stream")
        for (url in listOf(
            "https://xn--bcher-kva.example/live",
            "https://XN--BCHER-KVA.example/live",
            "https://bücher.example/live"
        )) {
            assertThat(StationUrls.isPlayableStreamUrl(url), url).isTrue()
        }
        // Decodes, but OkHttp cannot open it; iOS and the extension keep it (see DECISIONS.md).
        assertRefused("https://xn--l(-0fu/")
    }

    @Test
    fun `a percent escape in a host is refused, an IPv6 zone included`() {
        // OkHttp decodes these into another host (`a.example`, `xn--ik-rub`).
        assertRefused("http://%40", "http://%41.example/x", "http://İ%6B", "https://radio%40.example/live")
        // iOS keeps a zone; OkHttp cannot connect to one.
        assertRefused("http://[fe80::1%25en0]:8000/live")
        assertThat(StationUrls.isPlayableStreamUrl("http://[2001:db8::1]:8000/live")).isTrue()
    }

    @Test
    fun `a host IDNA maps to a delimiter is refused`() {
        assertRefused(
            "https://radio／example/live",
            "https://user＠radio.example/live",
            "https://radio℀example/live"
        )
    }

    @Test
    fun `invisible characters, white space and backslashes are refused anywhere`() {
        // OkHttp read `http://1.` + U+FEFF as `http://1./`; the add-station field refused it.
        assertRefused(
            "http://1.﻿",
            "http://1.﻿/live",
            "http://ice.example/​",
            "http://ice.example/a b",
            "http://ice.example\\x"
        )
    }

    @Test
    fun `an authority must be written out`() {
        // OkHttp reads both as the host after the colon.
        assertRefused("http:///stream", "http:ice.example", "ftp://ice.example/", "http://ice.example:99999/")
    }

    @Test
    fun `credentials are a station's to keep but never a playlist entry's, however encoded`() {
        val logins = listOf("http://:%90:@i", "https://user:pw%90@ice.example/live", "https://us%90er@ice.example/live")
        for (url in logins) {
            assertThat(StationUrls.isStationUrl(url), url).isTrue()
            assertThat(StationUrls.isPlayableStreamUrl(url), url).isFalse()
        }
        assertThat(StationUrls.isPlayableStreamUrl("http://:@ice.example/live")).isTrue()
    }

    @Test
    fun `the written host is the one typed`() {
        assertThat(StationUrls.writtenHost("https://u:p@bücher.example:8000/x")).isEqualTo("bücher.example")
        assertThat(StationUrls.writtenHost("http://[::1]:8000/x")).isEqualTo("[::1]")
        assertThat(StationUrls.writtenHost("https://xn--a.example/")).isNull()
        assertThat(StationUrls.isHttpsUrl("http://ice.example/a.png")).isFalse()
    }

    @Test
    fun `punycode decodes as RFC 3492 says`() {
        assertThat(Punycode.decode("bcher-kva")).isEqualTo("bücher")
        assertThat(Punycode.decode("a")).isEqualTo("\u0080")
        assertThat(Punycode.decode("ab-")).isEqualTo("ab")
        assertThat(Punycode.decode("99999999999")).isNull()
        assertThat(Punycode.decode("é-a")).isNull()
    }
}
