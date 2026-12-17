package com.cascadiacollections.sir

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import com.cascadiacollections.sir.okhttp.streaming.ConnectionWarmth
import com.cascadiacollections.sir.okhttp.streaming.NetworkCost
import org.junit.Test

class TimeToFirstAudioTest {

    private var now = 10_000L
    private val ttfa = TimeToFirstAudio(nowMs = { now })

    @Test
    fun `measures from the play request to the first audio`() {
        ttfa.onPlayRequested(PlayTrigger.APP, NetworkCost.UNMETERED)
        now += 812

        val sample = ttfa.onAudioStarted { ConnectionWarmth.REUSED }

        assertThat(sample).isEqualTo(
            TimeToFirstAudio.Sample(812, PlayTrigger.APP, NetworkCost.UNMETERED, ConnectionWarmth.REUSED)
        )
        assertThat(sample?.bucket).isEqualTo("500-1000ms")
    }

    @Test
    fun `asks for the connection made since the request started`() {
        ttfa.onPlayRequested(PlayTrigger.APP, NetworkCost.METERED)
        val start = now
        now += 1_500
        var askedSince = -1L

        val sample = ttfa.onAudioStarted { since ->
            askedSince = since
            ConnectionWarmth.NEW
        }

        assertThat(askedSince).isEqualTo(start)
        assertThat(sample?.warmth).isEqualTo(ConnectionWarmth.NEW)
        assertThat(sample?.network).isEqualTo(NetworkCost.METERED)
    }

    @Test
    fun `audio with no request waiting is not a sample`() {
        assertThat(ttfa.onAudioStarted { ConnectionWarmth.NONE }).isNull()
    }

    @Test
    fun `one request makes one sample`() {
        ttfa.onPlayRequested(PlayTrigger.APP, NetworkCost.UNMETERED)
        now += 100
        ttfa.onAudioStarted { ConnectionWarmth.NONE }
        now += 100

        assertThat(ttfa.onAudioStarted { ConnectionWarmth.NONE }).isNull()
    }

    @Test
    fun `a second request while waiting keeps the first start and origin`() {
        ttfa.onPlayRequested(PlayTrigger.NOTIFICATION, NetworkCost.UNMETERED)
        now += 300
        ttfa.onPlayRequested(PlayTrigger.APP, NetworkCost.METERED)
        now += 200

        val sample = ttfa.onAudioStarted { ConnectionWarmth.NEW }

        assertThat(sample?.millis).isEqualTo(500L)
        assertThat(sample?.trigger).isEqualTo(PlayTrigger.NOTIFICATION)
        assertThat(sample?.network).isEqualTo(NetworkCost.UNMETERED)
    }

    @Test
    fun `a pause before audio abandons the measurement`() {
        ttfa.onPlayRequested(PlayTrigger.APP, NetworkCost.UNMETERED)
        now += 2_000
        ttfa.onAbandoned()
        assertThat(ttfa.isPending).isFalse()
        now += 5_000

        assertThat(ttfa.onAudioStarted { ConnectionWarmth.NEW }).isNull()
    }

    @Test
    fun `a wait longer than the limit is not a start-up time`() {
        ttfa.onPlayRequested(PlayTrigger.APP, NetworkCost.UNMETERED)
        now += TimeToFirstAudio.MAX_WAIT_MS + 1

        assertThat(ttfa.onAudioStarted { ConnectionWarmth.NEW }).isNull()
        assertThat(ttfa.isPending).isFalse()
    }

    @Test
    fun `an announced origin labels the next request`() {
        ttfa.noteTrigger(PlayTrigger.WIDGET)
        now += 50
        ttfa.onPlayRequested(PlayTrigger.OTHER, NetworkCost.UNMETERED)
        assertThat(ttfa.isPending).isTrue()
        now += 400

        assertThat(ttfa.onAudioStarted { ConnectionWarmth.REUSED }?.trigger).isEqualTo(PlayTrigger.WIDGET)
    }

    @Test
    fun `an announced origin goes stale and is used only once`() {
        ttfa.noteTrigger(PlayTrigger.DEEP_LINK)
        now += TimeToFirstAudio.TRIGGER_TTL_MS + 1
        ttfa.onPlayRequested(PlayTrigger.APP, NetworkCost.UNMETERED)
        now += 100
        assertThat(ttfa.onAudioStarted { ConnectionWarmth.NONE }?.trigger).isEqualTo(PlayTrigger.APP)

        ttfa.noteTrigger(PlayTrigger.VOICE)
        ttfa.onPlayRequested(PlayTrigger.OTHER, NetworkCost.UNMETERED)
        ttfa.onAudioStarted { ConnectionWarmth.NONE }
        ttfa.onPlayRequested(PlayTrigger.OTHER, NetworkCost.UNMETERED)
        assertThat(ttfa.onAudioStarted { ConnectionWarmth.NONE }?.trigger).isEqualTo(PlayTrigger.OTHER)
    }

    @Test
    fun `buckets cover every duration`() {
        val buckets = listOf(0L, 249, 250, 499, 500, 999, 1_000, 1_999, 2_000, 3_999, 4_000, 7_999, 8_000, 60_000)
            .map(TimeToFirstAudio::bucketOf)

        assertThat(buckets).isEqualTo(
            listOf(
                "<250ms", "<250ms", "250-500ms", "250-500ms", "500-1000ms", "500-1000ms",
                "1000-2000ms", "1000-2000ms", "2000-4000ms", "2000-4000ms", "4000-8000ms",
                "4000-8000ms", ">=8000ms", ">=8000ms"
            )
        )
    }

    @Test
    fun `the log line carries no URL or station, only bucketable values`() {
        val line = TimeToFirstAudio.Sample(1_234, PlayTrigger.AUTO, NetworkCost.METERED, ConnectionWarmth.NEW)
            .logLine()

        assertThat(line).isEqualTo(
            "ttfa ms=1234 bucket=1000-2000ms trigger=auto network=metered connection=new"
        )
    }

    @Test
    fun `trigger labels round-trip and unknown labels are ignored`() {
        PlayTrigger.entries.forEach { assertThat(PlayTrigger.fromLabel(it.label)).isEqualTo(it) }
        assertThat(PlayTrigger.fromLabel("https://evil.example/")).isNull()
        assertThat(PlayTrigger.fromLabel(null)).isNull()
    }
}
