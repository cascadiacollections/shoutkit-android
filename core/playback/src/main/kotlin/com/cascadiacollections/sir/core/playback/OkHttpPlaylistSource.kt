package com.cascadiacollections.sir.core.playback

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer

/**
 * [PlaylistSource] over the streaming OkHttp client, so a playlist shares the stream's
 * connection pool and DNS cache (the stream host is usually the playlist host).
 *
 * The response is judged before its body is read: an HTTP error or an HTML page is
 * unreachable, and a media Content-Type that is not a playlist type is the stream itself. The
 * body is then read up to [maxBytes] and no further, checked against Content-Length first; if
 * its first bytes are binary, it is a stream mislabelled as a playlist. [timeoutMs][fetch]
 * bounds the whole call, so a server that answers a `.pls` path with endless audio cannot
 * hold it open.
 */
class OkHttpPlaylistSource(
    private val client: OkHttpClient,
    private val userAgent: String,
    private val maxBytes: Int = StreamPlaylists.MAX_BYTES
) : PlaylistSource {

    override fun fetch(url: String, timeoutMs: Long): PlaylistResponse {
        val request = try {
            Request.Builder().url(url).header("User-Agent", userAgent).build()
        } catch (_: IllegalArgumentException) {
            // Request.Builder.url() rejects anything that isn't an http(s) URL.
            return PlaylistResponse.Unreachable
        }
        val call = client.newCall(request)
        call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        return try {
            call.execute().use(::read)
        } catch (_: IOException) {
            PlaylistResponse.Unreachable
        } catch (_: SecurityException) {
            // A network security policy refusal (cleartext on the watch, say).
            PlaylistResponse.Unreachable
        }
    }

    private fun read(response: Response): PlaylistResponse {
        val contentType = response.header("Content-Type")
        val typed = StreamPlaylists.formatFromContentType(contentType) != null
        return when {
            !response.isSuccessful -> PlaylistResponse.Unreachable
            !typed && StreamPlaylists.isMediaContentType(contentType) -> PlaylistResponse.Media
            !typed && StreamPlaylists.isHtmlContentType(contentType) -> PlaylistResponse.Unreachable
            response.body.contentLength() > maxBytes -> PlaylistResponse.TooLarge
            else -> readBody(response)
        }
    }

    /** At most [maxBytes] of the body; reading stops at the first sign it is not a playlist. */
    private fun readBody(response: Response): PlaylistResponse {
        val body = response.body
        val source = body.source()
        val buffer = Buffer()
        var verdict: PlaylistResponse? = null
        var sniffed = 0L
        while (verdict == null && source.read(buffer, maxBytes + 1L - buffer.size) != -1L) {
            val sniffEnd = minOf(buffer.size, BINARY_SNIFF_BYTES)
            val binary = buffer.hasBinaryIn(sniffed, sniffEnd)
            sniffed = sniffEnd
            verdict = when {
                binary -> PlaylistResponse.Media
                buffer.size > maxBytes -> PlaylistResponse.TooLarge
                else -> null
            }
        }
        return verdict ?: PlaylistResponse.Body(
            buffer.readString(body.contentType()?.charset() ?: Charsets.UTF_8),
            response.request.url.toString()
        )
    }

    /** A NUL in the first bytes: audio, not text. */
    private fun Buffer.hasBinaryIn(from: Long, until: Long): Boolean = (from until until).any { this[it] == 0.toByte() }

    private companion object {
        const val BINARY_SNIFF_BYTES = 512L
    }
}
