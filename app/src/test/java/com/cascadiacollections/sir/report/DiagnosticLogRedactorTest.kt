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
    fun `quoted bearer tokens without authorization header are redacted`() {
        val text = "D/Radio: Bearer \"eyJ.secret.jwt\"\n" +
            "D/Radio: Bearer 'top secret token' ok=true\n" +
            "D/Radio: Bearer \"my \\\"escaped\\\" secret\" done=true\n" +
            "{\"msg\": \"Bearer plain.tok\", \"station\": \"KEXP\"}"
        val redacted = DiagnosticLogRedactor.redact(text)
        assertThat(redacted).doesNotContain("eyJ.secret.jwt")
        assertThat(redacted).doesNotContain("top secret token")
        assertThat(redacted).doesNotContain("escaped")
        assertThat(redacted).doesNotContain("plain.tok")
        assertThat(redacted).contains("ok=true")
        assertThat(redacted).contains("done=true")
        assertThat(redacted).contains("{\"msg\": \"Bearer <redacted>\", \"station\": \"KEXP\"}")
    }

    @Test
    fun `prefixed quoted-key headers and json credentials are redacted`() {
        val basicCredentials = Base64.getEncoder().encodeToString("user:pass".toByteArray())
        val json = """{"Proxy-Authorization": "Basic $basicCredentials", "X-API-Key": "sk-live-98765", """ +
            """"x-auth-token": "tok.secret.456", "client_secret": "shh-top-secret", """ +
            """"author": "Alice", "station": "KEXP"}"""
        val redacted = DiagnosticLogRedactor.redact(json)
        assertThat(redacted).doesNotContain(basicCredentials)
        assertThat(redacted).doesNotContain("sk-live-98765")
        assertThat(redacted).doesNotContain("tok.secret.456")
        assertThat(redacted).doesNotContain("shh-top-secret")
        assertThat(redacted).contains("\"author\": \"Alice\"")
        assertThat(redacted).contains("\"station\": \"KEXP\"")

        val unquoted = "client_secret=shh-unquoted x_auth_token=tok.unquoted.789 author=Alice"
        val redactedUnquoted = DiagnosticLogRedactor.redact(unquoted)
        assertThat(redactedUnquoted).doesNotContain("shh-unquoted")
        assertThat(redactedUnquoted).doesNotContain("tok.unquoted.789")
        assertThat(redactedUnquoted).contains("author=Alice")
    }
}
