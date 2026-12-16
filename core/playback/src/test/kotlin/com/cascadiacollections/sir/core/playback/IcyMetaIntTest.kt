package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

/** `icy-metaint` is 1 to 15 plain ASCII digits, as the browser extension and iOS read it. */
class IcyMetaIntTest {

    @Test
    fun `plain ASCII digits are the interval`() {
        assertThat(IcyMetaInt.parse("16000")).isEqualTo(16_000)
        assertThat(IcyMetaInt.parse("8192")).isEqualTo(8192)
        assertThat(IcyMetaInt.parse("016")).isEqualTo(16)
        assertThat(IcyMetaInt.parse("1")).isEqualTo(1)
    }

    @Test
    fun `signs, hex, exponents, decimals and other scripts' digits are refused`() {
        // Integer.parseInt, which Media3 uses, takes the first and the last two of these.
        for (value in listOf("+16", "0x10", "1.6e1", "16.0", "-16", "1e3", " 16", "16 ", "", "١٦", "１６")) {
            assertThat(IcyMetaInt.parse(value), value).isNull()
        }
    }

    @Test
    fun `zero, more than 15 digits, and more than an Int are refused`() {
        assertThat(IcyMetaInt.parse("0")).isNull()
        assertThat(IcyMetaInt.parse("0000")).isNull()
        assertThat(IcyMetaInt.parse("1234567890123456")).isNull()
        assertThat(IcyMetaInt.parse("2147483648")).isNull()
        assertThat(IcyMetaInt.parse("2147483647")).isEqualTo(Int.MAX_VALUE)
    }

    @Test
    fun `the header filter keeps a valid interval`() {
        assertThat(headersAfterFilter("16000")).containsExactly("16000")
    }

    @Test
    fun `the header filter drops a refused interval, so nothing is cut from the audio`() {
        assertThat(headersAfterFilter("+16")).isEmpty()
        assertThat(headersAfterFilter("١٦")).isEmpty()
    }

    @Test
    fun `the header filter drops intervals that disagree`() {
        assertThat(headersAfterFilter("16000", "8192")).isEmpty()
        assertThat(headersAfterFilter("16000", "16000")).containsExactly("16000", "16000")
    }

    @Test
    fun `a response without the header is passed through`() {
        assertThat(headersAfterFilter()).isEmpty()
    }

    private fun headersAfterFilter(vararg values: String): List<String> {
        val server = Interceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                // As OkHttp reads them off the wire: any bytes, non-ASCII included.
                .headers(
                    Headers.Builder()
                        .apply { values.forEach { value -> addUnsafeNonAscii(IcyMetaInt.HEADER, value) } }
                        .build()
                )
                .body("".toResponseBody())
                .build()
        }
        val client = OkHttpClient.Builder().addInterceptor(IcyMetaInt.HeaderFilter).addInterceptor(server).build()
        return client.newCall(Request.Builder().url("http://radio.example/stream").build()).execute().use {
            it.headers(IcyMetaInt.HEADER)
        }
    }
}
