package com.cascadiacollections.sir.wear

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import com.cascadiacollections.sir.core.playback.RecoveryDecision
import com.cascadiacollections.sir.core.playback.StreamFailure
import com.cascadiacollections.sir.core.playback.StreamRecovery
import io.mockk.mockk
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WearStreamRecoveryTest {

    private fun httpError(code: Int) = PlaybackException(
        "Source error",
        HttpDataSource.InvalidResponseCodeException(
            code,
            null,
            null,
            emptyMap(),
            DataSpec.Builder().setUri("https://example.com/stream").build(),
            ByteArray(0)
        ),
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
    )

    @Test
    fun `a 502 is transient and a 404 is not worth a retry`() {
        assertThat(httpError(502).toWearStreamFailure()).isEqualTo(StreamFailure.Transient)
        assertThat(httpError(404).toWearStreamFailure()).isEqualTo(StreamFailure.StationUnavailable(404))
    }

    @Test
    fun `a dead stream the listener asked for gets three reconnects, then stops`() {
        // The default SIR stream answering 502: previously five retries of up to 30 s,
        // each wrapping Media3's own retries.
        val recovery = StreamRecovery()
        val failure = httpError(502).toWearStreamFailure()

        val decisions = List(4) { recovery.onFailure(failure, playbackWanted = true) }

        assertThat(decisions).containsExactly(
            RecoveryDecision.Reconnect(2_000L),
            RecoveryDecision.Reconnect(4_000L),
            RecoveryDecision.Reconnect(8_000L),
            RecoveryDecision.Fail(StreamFailure.Transient)
        )
    }

    @Test
    fun `the paused prepare at service start is not retried`() {
        val recovery = StreamRecovery()

        assertThat(recovery.onFailure(httpError(502).toWearStreamFailure(), playbackWanted = false))
            .isEqualTo(RecoveryDecision.Ignore)
    }

    @Test
    fun `Media3 does not retry loads underneath the service`() {
        val policy = WearLoadErrorHandlingPolicy()
        val info = mockk<LoadErrorHandlingPolicy.LoadErrorInfo>(relaxed = true)

        assertThat(policy.getRetryDelayMsFor(info)).isEqualTo(C.TIME_UNSET)
        assertThat(policy.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA)).isEqualTo(0)
    }
}
