package com.cascadiacollections.sir.report

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.startsWith
import org.junit.Test

class GitHubIssueUrlTest {

    @Test
    fun `the issue URL points at this repository and encodes the report fields`() {
        val url = GitHubIssueUrl.build(
            title = "Problem report",
            description = "Playback stopped",
            device = "Google Pixel 9",
            androidVersion = "15 (API 35)",
            appVersion = "1.4.0 (513)"
        )
        assertThat(url).startsWith(GitHubIssueUrl.NEW_ISSUE)
        assertThat(url).contains("template=bug_report.yml")
        assertThat(url).contains("Playback%20stopped")
        assertThat(url).contains("Google%20Pixel%209")
        assertThat(url).contains("1.4.0")
    }

    @Test
    fun `a long body is truncated so the URL stays within the length limit`() {
        val url = GitHubIssueUrl.build(
            title = "Problem report",
            description = "x".repeat(8_000),
            device = "Google Pixel 9",
            androidVersion = "15 (API 35)",
            appVersion = "1.4.0 (513)"
        )
        assertThat(url.length).isLessThanOrEqualTo(GitHubIssueUrl.MAX_URL_LENGTH)
        assertThat(url).contains("truncated")
    }
}
