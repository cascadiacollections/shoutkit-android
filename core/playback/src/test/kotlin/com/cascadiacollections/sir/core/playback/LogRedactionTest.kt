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

    @Test
    fun `a quote in a URL does not end it`() {
        // OkHttp writes `'` in a path and `"` in a host as they are.
        assertThat(LogRedaction.urlsIn("--> GET http://ice.example/a'SECRET http/1.1"))
            .isEqualTo("--> GET http://ice.example:80 http/1.1")
        assertThat(LogRedaction.urlsIn("--> GET http://\"ice/SECRET http/1.1")).doesNotContain("SECRET")
        assertThat(LogRedaction.urlsIn("x_http://ice.example/SECRET")).isEqualTo("x_http://ice.example:80")
    }

    @Test
    fun `the logger never sees a fragment`() {
        var seen: okhttp3.HttpUrl? = null
        val client = okhttp3.OkHttpClient.Builder()
            .addInterceptor(LogRedaction.DropFragment)
            .addInterceptor { chain ->
                seen = chain.request().url
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(204)
                    .message("No Content")
                    .build()
            }
            .build()

        val request = okhttp3.Request.Builder().url("http://ice.example/live#a b?token=SECRET").build()
        client.newCall(request).execute().close()

        assertThat(seen.toString()).isEqualTo("http://ice.example/live")
    }
}
