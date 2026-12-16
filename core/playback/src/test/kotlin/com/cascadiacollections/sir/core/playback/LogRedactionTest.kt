package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import org.junit.Test

/** Log lines name a stream by scheme, host and port: never its path, query or credentials. */
class LogRedactionTest {

    @Test
    fun `a stream URL keeps only its scheme, host and port`() {
        assertThat(LogRedaction.url("https://cdn.example/live/a.mp3?token=SECRET&sid=1"))
            .isEqualTo("https://cdn.example:443")
        assertThat(LogRedaction.url("http://radio.example:8000/stream;listen.pls?t=SECRET"))
            .isEqualTo("http://radio.example:8000")
        assertThat(LogRedaction.url("http://user:pass@radio.example/x")).isEqualTo("http://radio.example:80")
        assertThat(LogRedaction.url("http://[::1]:8765/x?token=SECRET")).isEqualTo("http://[::1]:8765")
    }

    @Test
    fun `something that is not an http URL is not echoed`() {
        assertThat(LogRedaction.url("file:///sdcard/token=SECRET")).isEqualTo("<url>")
        assertThat(LogRedaction.url("token=SECRET")).isEqualTo("<url>")
    }

    @Test
    fun `every URL in a library's log line is reduced`() {
        val line = "--> GET https://a.example/x.m3u?token=ONE http/1.1 Location: http://b.example:81/y?k=TWO"
        val redacted = LogRedaction.urlsIn(line)
        assertThat(redacted).isEqualTo("--> GET https://a.example:443 http/1.1 Location: http://b.example:81")
        assertThat(redacted).doesNotContain("ONE")
        assertThat(redacted).doesNotContain("TWO")
    }
}
