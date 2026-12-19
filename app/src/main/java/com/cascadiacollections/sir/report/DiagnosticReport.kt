package com.cascadiacollections.sir.report

/**
 * Builds the plain-text diagnostic payload shown in the report sheet and shared by the user.
 *
 * Nothing here is sent anywhere on its own. Stream URLs and credentials are stripped from
 * [recentLogs] before they are included.
 */
object DiagnosticReport {

    data class DeviceInfo(
        val versionName: String,
        val versionCode: Int,
        val flavor: String,
        val buildType: String,
        val gitCommit: String,
        val androidRelease: String,
        val sdkInt: Int,
        val manufacturer: String,
        val model: String
    )

    fun build(info: DeviceInfo, userDescription: String, recentLogs: String): String {
        val description = userDescription.trim().ifEmpty { "(no description)" }
        val logs = DiagnosticLogRedactor.redact(recentLogs).trim().ifEmpty { "(no recent app logs)" }
        return buildString {
            appendLine("ShoutKit problem report")
            appendLine("App: ${info.versionName} (${info.versionCode}) ${info.flavor}${info.buildType}")
            appendLine("Git: ${info.gitCommit}")
            appendLine("Android: ${info.androidRelease} (API ${info.sdkInt})")
            appendLine("Device: ${info.manufacturer} ${info.model}")
            appendLine()
            appendLine("What went wrong:")
            appendLine(description)
            appendLine()
            appendLine("Recent app logs (redacted):")
            append(logs)
        }
    }

    fun appVersionLabel(info: DeviceInfo): String = "${info.versionName} (${info.versionCode})"

    fun deviceLabel(info: DeviceInfo): String = "${info.manufacturer} ${info.model}".trim()

    fun androidVersionLabel(info: DeviceInfo): String = "${info.androidRelease} (API ${info.sdkInt})"
}
