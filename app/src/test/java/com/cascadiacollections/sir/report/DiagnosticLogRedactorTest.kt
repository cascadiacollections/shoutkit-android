package com.cascadiacollections.sir.report

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import java.util.Base64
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

    @Test
    fun `multi-token authorization headers and quoted secrets with spaces are redacted`() {
        val digest =
            "Authorization: Digest username=\"alice\", realm=\"radio\", nonce=\"n123\", response=\"deadbeef\"\n" +
                "D/RadioPlaybackService: stream stalled"
        val redactedDigest = DiagnosticLogRedactor.redact(digest)
        assertThat(redactedDigest).doesNotContain("alice")
        assertThat(redactedDigest).doesNotContain("n123")
        assertThat(redactedDigest).doesNotContain("deadbeef")
        assertThat(redactedDigest).contains("D/RadioPlaybackService: stream stalled")

        val quoted = "D/Radio: password=\"my secret pass\" secret='top secret token' ok=true"
        val redactedQuoted = DiagnosticLogRedactor.redact(quoted)
        assertThat(redactedQuoted).doesNotContain("my secret pass")
        assertThat(redactedQuoted).doesNotContain("secret pass")
        assertThat(redactedQuoted).doesNotContain("top secret token")
        assertThat(redactedQuoted).doesNotContain("secret token")
        assertThat(redactedQuoted).contains("ok=true")
    }

    @Test
    fun `empty credential markers at end of line do not redact the following log line`() {
        val text = listOf(
            "D/Http: Authorization:",
            "D/Player: playing station KEXP",
            "D/Radio: token=",
            "D/Player: buffer healthy",
            "D/Radio: Bearer",
            "D/Player: reconnect succeeded"
        ).joinToString("\n")
        val redacted = DiagnosticLogRedactor.redact(text)
        assertThat(redacted).contains("D/Player: playing station KEXP")
        assertThat(redacted).contains("D/Player: buffer healthy")
        assertThat(redacted).contains("D/Player: reconnect succeeded")
    }

    @Test
    fun `json and quoted-key secrets and authorization headers are redacted`() {
        // Encoded at runtime so secret scanners don't flag a literal Basic auth header.
        val basicCredentials = Base64.getEncoder().encodeToString("user:pass".toByteArray())
        val json = """{"access_token": "eyJ.secret.jwt", "password": "my \"escaped\" pass", """ +
            """"Authorization": "Basic $basicCredentials", "sid": 987654, "station": "KEXP"}"""
        val redactedJson = DiagnosticLogRedactor.redact(json)
        assertThat(redactedJson).doesNotContain("eyJ.secret.jwt")
        assertThat(redactedJson).doesNotContain("escaped")
        assertThat(redactedJson).doesNotContain(basicCredentials)
        assertThat(redactedJson).doesNotContain("987654")
        assertThat(redactedJson).contains("\"station\": \"KEXP\"")

        val singleQuoted = "{'api_key': 'sk-live-98765', 'Authorization': 'Bearer tok.123', 'ok': true}"
        val redactedSingle = DiagnosticLogRedactor.redact(singleQuoted)
        assertThat(redactedSingle).doesNotContain("sk-live-98765")
        assertThat(redactedSingle).doesNotContain("tok.123")
        assertThat(redactedSingle).contains("'ok': true")

        val emptyQuoted = "\"token\":\nD/Player: stream healthy"
        assertThat(DiagnosticLogRedactor.redact(emptyQuoted)).contains("D/Player: stream healthy")
    }

    @Test
    fun `cookie headers and camelCase or hyphenated token keys are redacted`() {
        val headers = listOf(
            "D/OkHttp: Cookie: PHPSESSID=secret123; cf_clearance=clear-tok",
            "D/OkHttp: Set-Cookie: __Host-id=eyJ.cookie; Path=/; HttpOnly",
            "D/OkHttp: Set-Cookie:",
            "D/Player: playing station KEXP"
        ).joinToString("\n")
        val redactedHeaders = DiagnosticLogRedactor.redact(headers)
        assertThat(redactedHeaders).doesNotContain("secret123")
        assertThat(redactedHeaders).doesNotContain("clear-tok")
        assertThat(redactedHeaders).doesNotContain("eyJ.cookie")
        assertThat(redactedHeaders).contains("D/Player: playing station KEXP")

        val json = """{"Cookie": "JSESSIONID=deadbeef; a=b", "Set-Cookie": "id=topsecret; HttpOnly", """ +
            """"accessToken": "acc.1", "refreshToken": "ref.2", "idToken": "idt.3", "station": "KEXP"}"""
        val redactedJson = DiagnosticLogRedactor.redact(json)
        assertThat(redactedJson).doesNotContain("deadbeef")
        assertThat(redactedJson).doesNotContain("topsecret")
        assertThat(redactedJson).doesNotContain("acc.1")
        assertThat(redactedJson).doesNotContain("ref.2")
        assertThat(redactedJson).doesNotContain("idt.3")
        assertThat(redactedJson).contains("\"station\": \"KEXP\"")

        val unquoted = "accessToken=acc.4 refresh-token=ref.5 id-token=idt.6 ok=true"
        val redactedUnquoted = DiagnosticLogRedactor.redact(unquoted)
        assertThat(redactedUnquoted).doesNotContain("acc.4")
        assertThat(redactedUnquoted).doesNotContain("ref.5")
        assertThat(redactedUnquoted).doesNotContain("idt.6")
        assertThat(redactedUnquoted).contains("ok=true")
    }
}
