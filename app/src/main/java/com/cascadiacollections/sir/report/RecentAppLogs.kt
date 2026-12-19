package com.cascadiacollections.sir.report

import android.os.Process as AndroidProcess
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Reads this process's recent logcat lines. From Android 4.1 an app can only see its own
 * logs, so this needs no permission and no root. Failure returns an empty string rather
 * than throwing: a report without logs is still useful.
 */
object RecentAppLogs {

    fun read(maxLines: Int = DEFAULT_MAX_LINES): String {
        val pid = AndroidProcess.myPid().toString()
        val command = listOf("logcat", "-d", "-t", maxLines.toString(), "--pid", pid)
        var process: Process? = null
        return try {
            process = ProcessBuilder(command).redirectErrorStream(true).start()
            val output = process.inputStream.use { stream ->
                BufferedReader(InputStreamReader(stream)).readText()
            }
            process.waitFor()
            output
        } catch (_: Exception) {
            ""
        } finally {
            process?.destroy()
        }
    }

    private const val DEFAULT_MAX_LINES = 200
}
