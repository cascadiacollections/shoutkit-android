package com.cascadiacollections.sir.report

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import org.junit.Test

class DiagnosticLogRedactorTest {

    @Test
    fun `stream URLs lose path query and credentials`() {
        val line = "GET https://cdn.example/live/a.mp3?token=SECRET&sid=1"
        val redacted = DiagnosticLogRedactor.redact(line)
        assertThat(redacted).contains("https://cdn.example:443")
        assertThat(redacted).doesNotContain("SECRET")
        assertThat(redacted).doesNotContain("/live/a.mp3")
    }

    @Test
    fun `bearer tokens and password assignments are stripped`() {
        val text = "Authorization: Bearer abc.DEF-123 password=hunter2 api_key=xyz"
        val redacted = DiagnosticLogRedactor.redact(text)
        assertThat(redacted).doesNotContain("abc.DEF-123")
        assertThat(redacted).doesNotContain("hunter2")
        assertThat(redacted).doesNotContain("xyz")
        assertThat(redacted).contains("<redacted>")
    }

    @Test
    fun `ordinary diagnostic text is kept`() {
        val text = "RadioPlaybackService stream stalled after 30s"
        assertThat(DiagnosticLogRedactor.redact(text)).contains("stream stalled")
    }
}
