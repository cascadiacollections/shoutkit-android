package com.cascadiacollections.sir.report

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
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

    @Test
    fun `truncating around an emoji never splits a UTF-16 surrogate pair`() {
        val markEncodedLength = "%0A%0A%5Breport%20truncated%5D".length
        // "🎵" encodes to 12 chars (%F0%9F%8E%B5), whereas a lone high surrogate encodes to 3 (%3F).
        // With budget = markEncodedLength + 5, "abc🎵" has 3 + 12 = 15 > 5, while "abc\uD83C" has 3 + 3 = 6 > 5;
        // budget = markEncodedLength + 6 allows "abc\uD83C" (6) unless surrogate pairs are kept intact.
        val fitted = GitHubIssueUrl.fit("abc\uD83C\uDFB5" + "d".repeat(40), markEncodedLength + 6)
        assertThat(fitted).isEqualTo("abc\n\n[report truncated]")
        assertThat(fitted.any { it.isSurrogate() }).isFalse()

        // Exercise build() across consecutive prefix lengths so the boundary sweeps through "🎵".
        for (pad in 0..12) {
            val url = GitHubIssueUrl.build(
                title = "Problem report",
                description = "a".repeat(pad) + "\uD83C\uDFB5".repeat(200),
                device = "Google Pixel 9",
                androidVersion = "15 (API 35)",
                appVersion = "1.4.0 (513)"
            )
            assertThat(url.length).isLessThanOrEqualTo(GitHubIssueUrl.MAX_URL_LENGTH)
            assertThat(url).doesNotContain("%3F")
        }
    }
}
