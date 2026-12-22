package com.cascadiacollections.sir.report

import com.cascadiacollections.sir.core.playback.LogRedaction

/**
 * Strips stream addresses and credentials from diagnostic text before it is shown or shared.
 *
 * [LogRedaction.urlsIn] already reduces http(s) URLs to scheme, host and port. This then
 * blanks bearer tokens and common `key=value` secrets that can appear in log lines even
 * after the URL path is gone.
 */
object DiagnosticLogRedactor {

    fun redact(text: String): String {
        var redacted = LogRedaction.urlsIn(text)
        redacted = BEARER.replace(redacted, "Bearer $REDACTED")
        redacted = AUTHORIZATION_HEADER.replace(redacted, "Authorization: $REDACTED")
        redacted = CREDENTIAL_ASSIGNMENT.replace(redacted) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}$REDACTED"
        }
        return redacted
    }

    private const val REDACTED = "<redacted>"

    private val BEARER = Regex("""(?i)\bBearer[ \t]+\S+""")
    private val AUTHORIZATION_HEADER = Regex("""(?i)\bAuthorization[ \t]*[:=][ \t]*\S[^\r\n]*""")
    private val CREDENTIAL_ASSIGNMENT = Regex(
        """(?i)\b(token|access_token|refresh_token|id_token|password|passwd|secret|""" +
            """api[_-]?key|auth|session|sid|credential)([ \t]*[:=][ \t]*)(?:"[^"\r\n]*"|'[^'\r\n]*'|\S+)"""
    )
}
