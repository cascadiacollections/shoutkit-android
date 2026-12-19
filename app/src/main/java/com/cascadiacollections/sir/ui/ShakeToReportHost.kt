package com.cascadiacollections.sir.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.SensorManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.cascadiacollections.sir.BuildConfig
import com.cascadiacollections.sir.core.persistence.SettingsRepository
import com.cascadiacollections.sir.report.DiagnosticReport
import com.cascadiacollections.sir.report.GitHubIssueUrl
import com.cascadiacollections.sir.report.RecentAppLogs
import com.cascadiacollections.sir.report.ReportShare
import com.cascadiacollections.sir.report.ShakeSensorController
import com.cascadiacollections.sir.report.ShakeToReportDefaults
import com.cascadiacollections.sir.report.WindowScreenshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns shake detection, screenshot capture and the report sheet for the phone UI.
 *
 * The accelerometer is registered only while the activity is resumed and the setting is
 * on. A shake or Settings request is ignored while the sheet is already showing.
 */
@Composable
internal fun ShakeToReportHost(
    settingsRepository: SettingsRepository,
    reportRequests: Int,
    onReportRequest: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val defaultEnabled = remember {
        ShakeToReportDefaults.enabledByDefault(
            debug = BuildConfig.DEBUG,
            versionName = BuildConfig.VERSION_NAME,
            buildType = BuildConfig.BUILD_TYPE
        )
    }
    val shakeEnabledFlow = remember(settingsRepository, defaultEnabled) {
        settingsRepository.shakeToReportEnabled(defaultEnabled)
    }
    val shakeEnabled by shakeEnabledFlow.collectAsState(initial = defaultEnabled)

    var sheetVisible by remember { mutableStateOf(false) }
    var capturing by remember { mutableStateOf(false) }
    var screenshot by remember { mutableStateOf<Bitmap?>(null) }
    var deviceInfo by remember { mutableStateOf<DiagnosticReport.DeviceInfo?>(null) }
    var recentLogs by remember { mutableStateOf("") }
    val sheetVisibleState = rememberUpdatedState(sheetVisible)
    val capturingState = rememberUpdatedState(capturing)

    fun currentInfo(): DiagnosticReport.DeviceInfo = DiagnosticReport.DeviceInfo(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        flavor = BuildConfig.FLAVOR,
        buildType = BuildConfig.BUILD_TYPE,
        gitCommit = BuildConfig.GIT_COMMIT,
        androidRelease = Build.VERSION.RELEASE.orEmpty(),
        sdkInt = Build.VERSION.SDK_INT,
        manufacturer = Build.MANUFACTURER.orEmpty(),
        model = Build.MODEL.orEmpty()
    )

    fun requestReport() {
        val host = activity ?: return
        if (sheetVisibleState.value || capturingState.value) return
        capturing = true
        scope.launch {
            val shot = WindowScreenshot.capture(host)
            val logs = withContext(Dispatchers.IO) { RecentAppLogs.read() }
            screenshot = shot
            recentLogs = logs
            deviceInfo = currentInfo()
            capturing = false
            sheetVisible = true
        }
    }

    val requestReportState = rememberUpdatedState(newValue = { requestReport() })
    val onReportRequestState = rememberUpdatedState(onReportRequest)

    LaunchedEffect(reportRequests) {
        if (reportRequests > 0) {
            requestReportState.value.invoke()
            onReportRequestState.value.invoke()
        }
    }

    LaunchedEffect(shakeEnabled, lifecycleOwner, activity) {
        val host = activity ?: return@LaunchedEffect
        if (!shakeEnabled) return@LaunchedEffect
        val sensorManager = host.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val controller = ShakeSensorController(
            sensorManager = sensorManager,
            onShake = { requestReportState.value.invoke() }
        )
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            controller.start()
            try {
                awaitCancellation()
            } finally {
                controller.stop()
            }
        }
    }

    val info = deviceInfo
    if (sheetVisible && info != null) {
        val summary = DiagnosticReport.build(info, userDescription = "", recentLogs = recentLogs)
        ReportProblemSheet(
            screenshot = screenshot,
            diagnosticSummary = summary,
            onDismiss = {
                sheetVisible = false
                screenshot = null
            },
            onShare = { description, includeScreenshot ->
                val report = DiagnosticReport.build(info, description, recentLogs)
                ReportShare.share(context, report, screenshot.takeIf { includeScreenshot })
            },
            onOpenGitHubIssue = { description ->
                val report = DiagnosticReport.build(info, description, recentLogs)
                val url = GitHubIssueUrl.build(
                    title = "Problem report",
                    description = report,
                    device = DiagnosticReport.deviceLabel(info),
                    androidVersion = DiagnosticReport.androidVersionLabel(info),
                    appVersion = DiagnosticReport.appVersionLabel(info)
                )
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                } catch (_: ActivityNotFoundException) {
                    // No browser installed.
                }
            }
        )
    }
}
