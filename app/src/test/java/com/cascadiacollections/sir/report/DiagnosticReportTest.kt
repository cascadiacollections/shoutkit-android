package com.cascadiacollections.sir.report

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import org.junit.Test

class DiagnosticReportTest {

    private val info = DiagnosticReport.DeviceInfo(
        versionName = "1.4.0",
        versionCode = 513,
        flavor = "foss",
        buildType = "debug",
        gitCommit = "abc1234",
        androidRelease = "15",
        sdkInt = 35,
        manufacturer = "Google",
        model = "Pixel 9"
    )

    @Test
    fun `the report includes version, device and the user description`() {
        val report = DiagnosticReport.build(info, "No audio", recentLogs = "ok")
        assertThat(report).contains("1.4.0 (513)")
        assertThat(report).contains("Android: 15 (API 35)")
        assertThat(report).contains("Google Pixel 9")
        assertThat(report).contains("No audio")
    }

    @Test
    fun `recent logs are redacted before they are included`() {
        val report = DiagnosticReport.build(
            info,
            userDescription = "crash",
            recentLogs = "opened https://radio.example/stream?token=SECRET"
        )
        assertThat(report).doesNotContain("SECRET")
        assertThat(report).contains("https://radio.example:443")
    }
}
