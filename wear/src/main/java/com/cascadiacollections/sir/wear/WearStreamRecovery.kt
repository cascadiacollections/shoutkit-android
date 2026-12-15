package com.cascadiacollections.sir.wear

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.cascadiacollections.sir.core.playback.ReconnectBudget
import com.cascadiacollections.sir.core.playback.StreamErrorKind
import com.cascadiacollections.sir.core.playback.StreamFailure
import com.cascadiacollections.sir.core.playback.StreamFailureClassifier

/**
 * The watch's mapping from a Media3 error to `:core:playback`'s [StreamFailure], so the
 * watch spends the phone's reconnect budget (`StreamRecovery`) on the same failures.
 * A shorter copy of the phone's `PlaybackFailureMapping`: the watch only needs to tell
 * a dead request (a 4xx, an unplayable stream) from one worth another try.
 */
@OptIn(UnstableApi::class)
internal fun PlaybackException.toWearStreamFailure(): StreamFailure {
    val kind = when (errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> StreamErrorKind.NO_NETWORK

        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> StreamErrorKind.BAD_HTTP_STATUS

        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> StreamErrorKind.NOT_FOUND

        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE -> StreamErrorKind.BAD_CONTENT_TYPE

        PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
        -> StreamErrorKind.UNPLAYABLE

        else -> StreamErrorKind.IO
    }
    return StreamFailureClassifier.classify(kind, httpResponseCode())
}

@OptIn(UnstableApi::class)
private fun PlaybackException.httpResponseCode(): Int? = generateSequence(cause) { it.cause }
    .take(MAX_CAUSE_DEPTH)
    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
    .firstOrNull()
    ?.responseCode

private const val MAX_CAUSE_DEPTH = 8

/**
 * Hands every load failure straight to the player, as the phone does. Media3's default
 * policy retried each load several times inside every one of the service's own retries,
 * so a dead stream cost the product of the two.
 */
@OptIn(UnstableApi::class)
internal class WearLoadErrorHandlingPolicy :
    DefaultLoadErrorHandlingPolicy(ReconnectBudget.LOAD_RETRIES_PER_CONNECTION) {

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long = C.TIME_UNSET
}
