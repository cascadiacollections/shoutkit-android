package com.cascadiacollections.sir.report

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

/**
 * Writes a problem report into the app cache and opens the system share sheet.
 *
 * Files live under `cache/reports/` and are replaced on the next share, so leftover
 * screenshots do not accumulate. The share itself is always a user action.
 */
object ReportShare {

    fun share(context: Context, reportText: String, screenshot: Bitmap?) {
        val directory = reportsDir(context)
        directory.listFiles()?.forEach { it.delete() }

        val reportFile = File(directory, REPORT_FILE_NAME)
        reportFile.writeText(reportText)
        val reportUri = fileUri(context, reportFile)

        val screenshotUri = screenshot?.let { bitmap ->
            val file = File(directory, SCREENSHOT_FILE_NAME)
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)
            }
            fileUri(context, file)
        }

        val send = if (screenshotUri != null) {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_TEXT, reportText)
                putExtra(Intent.EXTRA_SUBJECT, SHARE_SUBJECT)
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(reportUri, screenshotUri))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, reportText)
                putExtra(Intent.EXTRA_SUBJECT, SHARE_SUBJECT)
                putExtra(Intent.EXTRA_STREAM, reportUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        context.startActivity(Intent.createChooser(send, null))
    }

    fun clearCachedReports(context: Context) {
        reportsDir(context).listFiles()?.forEach { it.delete() }
    }

    private fun reportsDir(context: Context): File = File(context.cacheDir, REPORTS_DIR).apply { mkdirs() }

    private fun fileUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    private const val REPORTS_DIR = "reports"
    private const val REPORT_FILE_NAME = "shoutkit-report.txt"
    private const val SCREENSHOT_FILE_NAME = "shoutkit-screenshot.png"
    private const val SHARE_SUBJECT = "ShoutKit problem report"
    private const val PNG_QUALITY = 100
}
