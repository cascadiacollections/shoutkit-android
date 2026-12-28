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
        redacted = QUOTED_AUTHORIZATION.replace(redacted) { match ->
            "${match.groupValues[1]}$REDACTED"
        }
        redacted = AUTHORIZATION_HEADER.replace(redacted) { match ->
            "${match.groupValues[1]}$REDACTED"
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
    private const val KEY_PREFIX = """(?:[A-Za-z0-9.]++[_-]){0,4}"""
    private const val CREDENTIAL_KEYS =
        "token|access_token|refresh_token|id_token|password|passwd|secret|" +
            "api[_-]?key|auth|session|sid|credential"
    private const val QUOTED_VALUE = """(?:"(?:\\.|[^"\\\r\n])*"|'(?:\\.|[^'\\\r\n])*')"""

    private val BEARER = Regex("""(?i)\bBearer[ \t]+(?:$QUOTED_VALUE|[^\s"']+)""")
    private val QUOTED_AUTHORIZATION = Regex(
        """(?i)((["'])${KEY_PREFIX}Authorization\2[ \t]*[:=][ \t]*)(?:$QUOTED_VALUE|[^\s,}\]]+)"""
    )
    private val AUTHORIZATION_HEADER = Regex(
        """(?i)(\b${KEY_PREFIX}Authorization[ \t]*[:=][ \t]*)\S[^\r\n]*"""
    )
    private val QUOTED_CREDENTIAL_ASSIGNMENT = Regex(
        """(?i)((["'])$KEY_PREFIX(?:$CREDENTIAL_KEYS)\2[ \t]*[:=][ \t]*)(?:$QUOTED_VALUE|[^\s,}\]]+)"""
    )
    private val CREDENTIAL_ASSIGNMENT = Regex(
        """(?i)\b($KEY_PREFIX(?:$CREDENTIAL_KEYS))([ \t]*[:=][ \t]*)(?:$QUOTED_VALUE|\S+)"""
    )
}
