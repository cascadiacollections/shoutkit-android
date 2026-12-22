package com.cascadiacollections.sir.report

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Builds a GitHub "new issue" URL prefilled from a problem report.
 *
 * Browsers and the GitHub front end reject very long URLs, so [build] shortens the body
 * until the whole address fits in [MAX_URL_LENGTH], ending on a truncation marker rather
 * than cutting mid-escape.
 */
object GitHubIssueUrl {

    const val NEW_ISSUE = "https://github.com/cascadiacollections/shoutkit-android/issues/new"
    const val MAX_URL_LENGTH = 1_800
    private const val TEMPLATE = "bug_report.yml"
    private const val TRUNCATION_MARK = "\n\n[report truncated]"

    fun build(title: String, description: String, device: String, androidVersion: String, appVersion: String): String {
        val prefix = buildString {
            append(NEW_ISSUE)
            append("?template=").append(encode(TEMPLATE))
            append("&title=").append(encode(title))
            append("&device=").append(encode(device))
            append("&android-version=").append(encode(androidVersion))
            append("&app-version=").append(encode(appVersion))
            append("&description=")
        }
        val budget = (MAX_URL_LENGTH - prefix.length).coerceAtLeast(0)
        return prefix + encode(fit(description, budget))
    }

    internal fun fit(text: String, encodedBudget: Int): String {
        val markLength = encode(TRUNCATION_MARK).length
        return when {
            encode(text).length <= encodedBudget -> text
            encodedBudget <= 0 -> ""
            markLength >= encodedBudget -> takeFitting(text, encodedBudget)
            else -> takeFitting(text, encodedBudget - markLength) + TRUNCATION_MARK
        }
    }

    private fun takeFitting(text: String, encodedBudget: Int): String {
        if (encodedBudget <= 0) return ""
        var low = 0
        var high = text.length
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (encode(text.substring(0, mid)).length <= encodedBudget) {
                low = mid
            } else {
                high = mid - 1
            }
        }
        // Don't split a UTF-16 surrogate pair: URLEncoder turns a lone high surrogate into %3F.
        if (low in 1 until text.length && text[low - 1].isHighSurrogate() && text[low].isLowSurrogate()) {
            low--
        }
        return text.substring(0, low)
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
}
