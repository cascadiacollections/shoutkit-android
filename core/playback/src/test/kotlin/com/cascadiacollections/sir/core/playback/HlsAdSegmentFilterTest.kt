package com.cascadiacollections.sir.core.playback

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.Test

class HlsAdSegmentFilterTest {

    @Test
    fun `master playlist passes through untouched`() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=128000
            low/prog.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=320000
            high/prog.m3u8
        """.trimIndent()

        val result = HlsAdSegmentFilter.filter(master)

        assertThat(result.playlist).isEqualTo(master)
        assertThat(result.skippedSegments).isEqualTo(0)
        assertThat(result.allSegmentsAreAds).isFalse()
    }

    @Test
    fun `playlist without ad markers passes through untouched`() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXT-X-MEDIA-SEQUENCE:100
            #EXTINF:4.0,
            music_100.aac
            #EXTINF:4.0,
            music_101.aac
        """.trimIndent()

        val result = HlsAdSegmentFilter.filter(playlist)

        assertThat(result.playlist).isEqualTo(playlist)
        assertThat(result.skippedSegments).isEqualTo(0)
        assertThat(result.allSegmentsAreAds).isFalse()
    }

    @Test
    fun `pre-roll CUE-OUT to CUE-IN segments are skipped and media sequence advances`() {
        val playlist = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:4
            #EXT-X-MEDIA-SEQUENCE:10
            #EXT-X-CUE-OUT:12.0
            #EXTINF:4.0,
            ad_0.aac
            #EXT-X-CUE-OUT-CONT:ElapsedTime=4.0,Duration=12.0
            #EXTINF:4.0,
            ad_1.aac
            #EXT-X-CUE-OUT-CONT:ElapsedTime=8.0,Duration=12.0
            #EXTINF:4.0,
            ad_2.aac
            #EXT-X-CUE-IN
            #EXT-X-DISCONTINUITY
            #EXTINF:4.0,
            music_0.aac
            #EXTINF:4.0,
            music_1.aac
        """.trimIndent()

        val result = HlsAdSegmentFilter.filter(playlist)

        assertThat(result.skippedSegments).isEqualTo(3)
        assertThat(result.allSegmentsAreAds).isFalse()
        assertThat(result.playlist).contains("#EXT-X-MEDIA-SEQUENCE:13")
        assertThat(result.playlist).doesNotContain("ad_0.aac")
        assertThat(result.playlist).doesNotContain("ad_1.aac")
        assertThat(result.playlist).doesNotContain("ad_2.aac")
        assertThat(result.playlist).doesNotContain("#EXT-X-CUE-OUT")
        assertThat(result.playlist).doesNotContain("#EXT-X-CUE-IN")
        assertThat(result.playlist).contains("music_0.aac")
        assertThat(result.playlist).contains("music_1.aac")
    }

    @Test
    fun `duration-only CUE-OUT closes automatically when duration is reached`() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXT-X-MEDIA-SEQUENCE:1
            #EXT-X-CUE-OUT:8.0
            #EXTINF:4.0,
            ad_1.aac
            #EXTINF:4.0,
            ad_2.aac
            #EXTINF:4.0,
            music_3.aac
        """.trimIndent()

        val result = HlsAdSegmentFilter.filter(playlist)

        assertThat(result.skippedSegments).isEqualTo(2)
        assertThat(result.playlist).contains("#EXT-X-MEDIA-SEQUENCE:3")
        assertThat(result.playlist).doesNotContain("ad_1.aac")
        assertThat(result.playlist).doesNotContain("ad_2.aac")
        assertThat(result.playlist).contains("music_3.aac")
    }

    @Test
    fun `continuation at start of live window skips only remaining ad time without CUE-IN`() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXT-X-MEDIA-SEQUENCE:12
            #EXT-X-CUE-OUT-CONT:ElapsedTime=8.0,Duration=12.0
            #EXTINF:4.0,
            ad_12.aac
            #EXTINF:4.0,
            music_13.aac
        """.trimIndent()

        val result = HlsAdSegmentFilter.filter(playlist)

        assertThat(result.skippedSegments).isEqualTo(1)
        assertThat(result.allSegmentsAreAds).isFalse()
        assertThat(result.playlist).contains("#EXT-X-MEDIA-SEQUENCE:13")
        assertThat(result.playlist).doesNotContain("ad_12.aac")
        assertThat(result.playlist).contains("music_13.aac")
    }

    @Test
    fun `continuation without usable timing still waits for CUE-IN`() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXT-X-CUE-OUT-CONT:ElapsedTime=invalid,Duration=12.0
            #EXTINF:4.0,
            ad_12.aac
            #EXT-X-CUE-IN
            #EXTINF:4.0,
            music_13.aac
        """.trimIndent()

        val result = HlsAdSegmentFilter.filter(playlist)

        assertThat(result.skippedSegments).isEqualTo(1)
        assertThat(result.playlist).doesNotContain("ad_12.aac")
        assertThat(result.playlist).contains("music_13.aac")
    }

    @Test
    fun `mid-playlist ad break is removed and discontinuity is inserted`() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXT-X-MEDIA-SEQUENCE:50
            #EXTINF:4.0,
            music_50.aac
            #EXT-OATCLS-SCTE35:/DAlAAAAAAAAAP/wFAUAAAABf+/+LRQrAP4BI9MIAAEBAQAAfxV6SQ==
            #EXT-X-CUE-OUT:DURATION=8
            #EXTINF:4.0,
            ad_51.aac
            #EXTINF:4.0,
            ad_52.aac
            #EXT-X-CUE-IN
            #EXTINF:4.0,
            music_53.aac
        """.trimIndent()

        val result = HlsAdSegmentFilter.filter(playlist)

        assertThat(result.skippedSegments).isEqualTo(2)
        assertThat(result.playlist).contains("#EXT-X-MEDIA-SEQUENCE:50")
        assertThat(result.playlist).doesNotContain("ad_51.aac")
        assertThat(result.playlist).doesNotContain("ad_52.aac")
        assertThat(result.playlist).doesNotContain("#EXT-OATCLS-SCTE35")
        assertThat(result.playlist).contains("music_50.aac\n#EXT-X-DISCONTINUITY\n#EXTINF:4.0,\nmusic_53.aac")
    }

    @Test
    fun `DATERANGE SCTE35-OUT and SCTE35-IN segments are skipped`() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXT-X-MEDIA-SEQUENCE:20
            #EXT-X-DATERANGE:ID="ad-1",START-DATE="2026-12-27T00:00:00Z",SCTE35-OUT=0xFC30
            #EXTINF:6.0,
            ad_20.aac
            #EXT-X-DATERANGE:ID="ad-1-end",START-DATE="2026-12-27T00:00:06Z",SCTE35-IN=0xFC30
            #EXTINF:6.0,
            music_21.aac
        """.trimIndent()

        val result = HlsAdSegmentFilter.filter(playlist)

        assertThat(result.skippedSegments).isEqualTo(1)
        assertThat(result.playlist).contains("#EXT-X-MEDIA-SEQUENCE:21")
        assertThat(result.playlist).doesNotContain("ad_20.aac")
        assertThat(result.playlist).contains("music_21.aac")
    }

    @Test
    fun `all-ad live playlist is returned untouched with allSegmentsAreAds flag`() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXT-X-MEDIA-SEQUENCE:90
            #EXT-X-CUE-OUT:12.0
            #EXTINF:4.0,
            ad_90.aac
            #EXTINF:4.0,
            ad_91.aac
        """.trimIndent()

        val result = HlsAdSegmentFilter.filter(playlist)

        assertThat(result.playlist).isEqualTo(playlist)
        assertThat(result.skippedSegments).isEqualTo(0)
        assertThat(result.allSegmentsAreAds).isTrue()
    }

    @Test
    fun `active KEY and MAP introduced during skipped leading segments are preserved`() {
        val playlist = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-TARGETDURATION:4
            #EXT-X-MEDIA-SEQUENCE:1
            #EXT-X-CUE-OUT:4.0
            #EXT-X-KEY:METHOD=AES-128,URI="https://example.invalid/key"
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:4.0,
            ad_1.m4s
            #EXT-X-CUE-IN
            #EXTINF:4.0,
            music_2.m4s
            #EXT-X-ENDLIST
        """.trimIndent()

        val result = HlsAdSegmentFilter.filter(playlist)

        assertThat(result.skippedSegments).isEqualTo(1)
        assertThat(result.playlist).contains("#EXT-X-MEDIA-SEQUENCE:2")
        assertThat(result.playlist).contains("#EXT-X-KEY:METHOD=AES-128,URI=\"https://example.invalid/key\"")
        assertThat(result.playlist).contains("#EXT-X-MAP:URI=\"init.mp4\"")
        assertThat(result.playlist).contains("music_2.m4s")
        assertThat(result.playlist).contains("#EXT-X-ENDLIST")
    }

    @Test
    fun `KEY and MAP declared on skipped mid-playlist segments apply to later content`() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXT-X-KEY:METHOD=AES-128,URI="key1"
            #EXT-X-MAP:URI="init1.mp4"
            #EXTINF:4.0,
            music_1.m4s
            #EXT-X-CUE-OUT:4.0
            #EXT-X-KEY:METHOD=AES-128,URI="key2"
            #EXT-X-MAP:URI="init2.mp4"
            #EXTINF:4.0,
            ad_2.m4s
            #EXT-X-CUE-IN
            #EXTINF:4.0,
            music_3.m4s
            #EXTINF:4.0,
            music_4.m4s
        """.trimIndent()

        val result = HlsAdSegmentFilter.filter(playlist)

        assertThat(result.playlist.lines().dropWhile { it != "music_1.m4s" }).isEqualTo(
            listOf(
                "music_1.m4s",
                "#EXT-X-DISCONTINUITY",
                "#EXT-X-KEY:METHOD=AES-128,URI=\"key2\"",
                "#EXT-X-MAP:URI=\"init2.mp4\"",
                "#EXTINF:4.0,",
                "music_3.m4s",
                "#EXTINF:4.0,",
                "music_4.m4s"
            )
        )
    }

    @Test
    fun `header tags after an ad marker stay in the playlist header`() {
        val playlist = """
            #EXTM3U
            #EXT-X-DATERANGE:ID="break-0",START-DATE="2027-01-02T10:00:00.000Z",SCTE35-OUT=0xFC301100
            #EXT-X-TARGETDURATION:4
            #EXT-X-MEDIA-SEQUENCE:100
            #EXT-X-CUE-OUT:4.0
            #EXTINF:4.0,
            ad_100.aac
            #EXT-X-CUE-IN
            #EXTINF:4.0,
            music_101.aac
        """.trimIndent()

        val result = HlsAdSegmentFilter.filter(playlist)

        assertThat(result.skippedSegments).isEqualTo(1)
        assertThat(result.playlist).isEqualTo(
            listOf(
                "#EXTM3U",
                "#EXT-X-TARGETDURATION:4",
                "#EXT-X-MEDIA-SEQUENCE:101",
                "#EXTINF:4.0,",
                "music_101.aac"
            ).joinToString("\n")
        )
    }

    @Test
    fun `segment tags after a leading ad marker stay with their segment`() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXT-X-CUE-OUT:4.0
            #EXT-X-GAP
            #EXT-X-PART:DURATION=4.0,URI="ad_100.part"
            #EXTINF:4.0,
            ad_100.aac
            #EXT-X-CUE-IN
            #EXTINF:4.0,
            music_101.aac
        """.trimIndent()

        val result = HlsAdSegmentFilter.filter(playlist)

        assertThat(result.playlist).doesNotContain("#EXT-X-GAP")
        assertThat(result.playlist).doesNotContain("ad_100")
    }
}
