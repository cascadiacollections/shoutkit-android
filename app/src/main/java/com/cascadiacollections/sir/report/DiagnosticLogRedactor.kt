package com.cascadiacollections.sir.report

import com.cascadiacollections.sir.core.playback.LogRedaction

/**
 * Strips stream addresses and credentials from diagnostic text before it is shown or shared.
 *
 * [LogRedaction.urlsIn] already reduces http(s) URLs to scheme, host and port. This then
 * blanks bearer tokens and common `key=value` secrets — including JSON and quoted-key forms —
 * that can appear in log lines even after the URL path is gone.
 */
object DiagnosticLogRedactor {

    fun redact(text: String): String {
        var redacted = LogRedaction.urlsIn(text)
        redacted = BEARER.replace(redacted, "Bearer $REDACTED")
        redacted = QUOTED_HEADER_SECRET.replace(redacted) { match ->
            "${match.groupValues[1]}$REDACTED"
        }
        redacted = HEADER_SECRET.replace(redacted) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}$REDACTED"
        }
        redacted = QUOTED_CREDENTIAL_ASSIGNMENT.replace(redacted) { match ->
            "${match.groupValues[1]}$REDACTED"
        }
        redacted = CREDENTIAL_ASSIGNMENT.replace(redacted) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}$REDACTED"
        }
        return redacted
    }

    private const val REDACTED = "<redacted>"
    private const val HEADER_SECRET_KEYS = "Authorization|Set-Cookie|Cookie"
    private const val CREDENTIAL_KEYS =
        "token|access[_-]?token|refresh[_-]?token|id[_-]?token|password|passwd|secret|" +
            "api[_-]?key|auth|session|sid|credential"
    private const val QUOTED_VALUE = """(?:"(?:\\.|[^"\\\r\n])*"|'(?:\\.|[^'\\\r\n])*')"""

    private val BEARER = Regex("""(?i)\bBearer[ \t]+[^\s"']+""")
    private val QUOTED_HEADER_SECRET = Regex(
        """(?i)((["'])(?:$HEADER_SECRET_KEYS)\2[ \t]*[:=][ \t]*)(?:$QUOTED_VALUE|[^\s,}\]]+)"""
    )
    private val HEADER_SECRET = Regex("""(?i)\b($HEADER_SECRET_KEYS)([ \t]*[:=][ \t]*)\S[^\r\n]*""")
    private val QUOTED_CREDENTIAL_ASSIGNMENT = Regex(
        """(?i)((["'])(?:$CREDENTIAL_KEYS)\2[ \t]*[:=][ \t]*)(?:$QUOTED_VALUE|[^\s,}\]]+)"""
    )
    private val CREDENTIAL_ASSIGNMENT = Regex(
        """(?i)\b($CREDENTIAL_KEYS)([ \t]*[:=][ \t]*)(?:$QUOTED_VALUE|\S+)"""
    )
}
