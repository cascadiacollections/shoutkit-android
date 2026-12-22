package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isTrue
import java.io.IOException
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Test

/** [OkHttpPlaylistSource] judges a response before reading it, and reads no more than the cap. */
class OkHttpPlaylistSourceTest {

    private fun source(respond: (Request) -> Response) = OkHttpPlaylistSource(
        OkHttpClient.Builder().addInterceptor(Interceptor { respond(it.request()) }).build(),
        userAgent = "test"
    )

    private fun response(request: Request, body: ResponseBody, code: Int = 200, contentType: String? = null) =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("status $code")
            .apply { if (contentType != null) header("Content-Type", contentType) }
            .body(body)
            .build()

    private fun text(request: Request, text: String, type: String? = "audio/x-scpls", code: Int = 200) =
        response(request, text.toResponseBody(type?.toMediaType()), code, type)

    @Test
    fun `a playlist body comes back with its final URL`() {
        val moved = Request.Builder().url("https://cdn.example/listen.pls").build()
        val result = source { text(moved, "[playlist]\nFile1=https://a.example/s") }.fetch(URL, TIMEOUT)
        assertThat(result)
            .isEqualTo(PlaylistResponse.Body("[playlist]\nFile1=https://a.example/s", moved.url.toString()))
    }

    @Test
    fun `audio is the stream itself and is not read`() {
        val endless = EndlessSource()
        val body = endless.body("audio/mpeg")
        assertThat(source { response(it, body, contentType = "audio/mpeg") }.fetch(URL, TIMEOUT))
            .isEqualTo(PlaylistResponse.Media)
        assertThat(endless.served).isEqualTo(0L)
        assertThat(endless.closed).isTrue()
    }

    @Test
    fun `binary first bytes are a mislabelled stream`() {
        val endless = EndlessSource()
        assertThat(source { response(it, endless.body("application/octet-stream")) }.fetch(URL, TIMEOUT))
            .isEqualTo(PlaylistResponse.Media)
        assertThat(endless.served).isLessThanOrEqualTo(StreamPlaylists.MAX_BYTES + 1L)
    }

    @Test
    fun `binary bytes arriving in a later chunk within the sniff window are still detected as media`() {
        val chunked = ChunkedPrefixEndlessSource(prefix = "OggS".encodeToByteArray())
        assertThat(source { response(it, chunked.body("application/octet-stream")) }.fetch(URL, TIMEOUT))
            .isEqualTo(PlaylistResponse.Media)
        assertThat(chunked.served).isLessThanOrEqualTo(StreamPlaylists.MAX_BYTES.toLong())
        assertThat(chunked.closed).isTrue()
    }

    @Test
    fun `an endless text body stops at the cap`() {
        val endless = EndlessSource(fill = 'x'.code.toByte())
        assertThat(source { response(it, endless.body("audio/x-mpegurl")) }.fetch(URL, TIMEOUT))
            .isEqualTo(PlaylistResponse.TooLarge)
        assertThat(endless.served).isLessThanOrEqualTo(StreamPlaylists.MAX_BYTES + CHUNK)
        assertThat(endless.closed).isTrue()
    }

    @Test
    fun `a declared Content-Length over the cap is refused without reading`() {
        val endless = EndlessSource(fill = 'x'.code.toByte())
        val body = endless.body("audio/x-scpls", contentLength = StreamPlaylists.MAX_BYTES + 1L)
        assertThat(source { response(it, body) }.fetch(URL, TIMEOUT)).isEqualTo(PlaylistResponse.TooLarge)
        assertThat(endless.served).isEqualTo(0L)
    }

    @Test
    fun `errors, pages and refusals are unreachable`() {
        assertThat(source { text(it, "File1=https://a.example/s", code = 404) }.fetch(URL, TIMEOUT))
            .isEqualTo(PlaylistResponse.Unreachable)
        assertThat(source { text(it, "<html>Login</html>", type = "text/html") }.fetch(URL, TIMEOUT))
            .isEqualTo(PlaylistResponse.Unreachable)
        assertThat(source { throw IOException("reset") }.fetch(URL, TIMEOUT)).isEqualTo(PlaylistResponse.Unreachable)
        assertThat(source { throw SecurityException("cleartext") }.fetch(URL, TIMEOUT))
            .isEqualTo(PlaylistResponse.Unreachable)
        assertThat(source { error("never") }.fetch("mms://a.example/x.asx", TIMEOUT))
            .isEqualTo(PlaylistResponse.Unreachable)
    }

    @Test
    fun `a playlist type wins over an html-looking body`() {
        val asx = "<ASX><ENTRY><REF HREF=\"https://a.example/s\"/></ENTRY></ASX>"
        assertThat(source { text(it, asx, type = "video/x-ms-asf") }.fetch(URL, TIMEOUT))
            .isEqualTo(PlaylistResponse.Body(asx, URL))
    }

    /** Serves [fill] bytes forever, counting how many were asked for. */
    private class EndlessSource(private val fill: Byte = 0) : Source {
        var served = 0L
        var closed = false

        fun body(type: String, contentLength: Long = -1L) = object : ResponseBody() {
            override fun contentType() = type.toMediaType()
            override fun contentLength() = contentLength
            override fun source(): BufferedSource = this@EndlessSource.buffer()
        }

        override fun read(sink: Buffer, byteCount: Long): Long {
            val n = minOf(byteCount, CHUNK)
            sink.write(ByteArray(n.toInt()) { fill })
            served += n
            return n
        }

        override fun timeout(): Timeout = Timeout.NONE

        override fun close() {
            closed = true
        }
    }

    /** Serves [prefix] in the first read, then [fill] bytes forever (like a chunked Ogg/ID3 stream). */
    private class ChunkedPrefixEndlessSource(private val prefix: ByteArray, private val fill: Byte = 0) : Source {
        var served = 0L
        var closed = false
        private var sentPrefix = false

        fun body(type: String, contentLength: Long = -1L) = object : ResponseBody() {
            override fun contentType() = type.toMediaType()
            override fun contentLength() = contentLength
            override fun source(): BufferedSource = this@ChunkedPrefixEndlessSource.buffer()
        }

        override fun read(sink: Buffer, byteCount: Long): Long {
            if (!sentPrefix) {
                sentPrefix = true
                sink.write(prefix)
                served += prefix.size
                return prefix.size.toLong()
            }
            val n = minOf(byteCount, CHUNK)
            sink.write(ByteArray(n.toInt()) { fill })
            served += n
            return n
        }

        override fun timeout(): Timeout = Timeout.NONE

        override fun close() {
            closed = true
        }
    }

    private companion object {
        const val URL = "https://radio.example/listen.pls"
        const val TIMEOUT = 1_000L
        const val CHUNK = 8192L
    }
}
