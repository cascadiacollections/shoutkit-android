package com.cascadiacollections.sir.ui

import com.cascadiacollections.sir.core.directory.Tag
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.HeardTrack
import com.cascadiacollections.sir.core.persistence.TopTrack

/**
 * Deterministic sample data for Compose `@Preview` functions.
 *
 * Favicons and artwork URLs stay null so previews draw the generated monogram and
 * never touch the network.
 */
internal object PreviewFixtures {
    val kexp = Station(
        id = "kexp",
        name = "KEXP",
        url = "https://kexp.example/stream",
        tags = "indie,rock",
        bitrate = 128,
        codec = "MP3"
    )
    val npr = Station(
        id = "npr",
        name = "NPR News",
        url = "https://npr.example/stream",
        tags = "news",
        bitrate = 64,
        codec = "AAC"
    )
    val soma = Station(
        id = "soma",
        name = "SomaFM Groove Salad",
        url = "https://soma.example/stream",
        tags = "ambient,electronic",
        bitrate = 128,
        codec = "MP3"
    )
    val stations = listOf(kexp, npr, soma)
    val genres = listOf(Tag("jazz"), Tag("news"), Tag("indie"), Tag("electronic"), Tag("ambient"))
    val heardTracks = listOf(
        HeardTrack(
            title = "Sweet Home Alabama",
            artist = "Lynyrd Skynyrd",
            stationId = kexp.id,
            stationName = kexp.name,
            timestampMillis = 1_704_067_200_000L
        ),
        HeardTrack(
            title = "Midnight City",
            artist = "M83",
            stationId = soma.id,
            stationName = soma.name,
            timestampMillis = 1_704_070_800_000L
        )
    )
    val topTracks = listOf(
        TopTrack(
            title = "Sweet Home Alabama",
            artist = "Lynyrd Skynyrd",
            playCount = 4,
            lastHeardMillis = 1_704_067_200_000L
        ),
        TopTrack(
            title = "Midnight City",
            artist = "M83",
            playCount = 2,
            lastHeardMillis = 1_704_070_800_000L
        )
    )
}
