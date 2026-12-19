package com.cascadiacollections.sir.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cascadiacollections.sir.R

/**
 * Problem-report sheet opened by a shake or by Settings → Report a Problem.
 *
 * Nothing is sent until the user picks Share or Open GitHub Issue. The screenshot is
 * optional and stays on the device unless that share includes it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReportProblemSheet(
    screenshot: Bitmap?,
    diagnosticSummary: String,
    onDismiss: () -> Unit,
    onShare: (description: String, includeScreenshot: Boolean) -> Unit,
    onOpenGitHubIssue: (description: String) -> Unit,
    modifier: Modifier = Modifier
) {
    var description by rememberSaveable { mutableStateOf("") }
    var includeScreenshot by rememberSaveable { mutableStateOf(screenshot != null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = stringResource(R.string.report_problem_title),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.report_problem_privacy),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text(stringResource(R.string.report_problem_description_label)) },
                placeholder = { Text(stringResource(R.string.report_problem_description_hint)) },
                minLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
            if (screenshot != null) {
                Spacer(Modifier.height(16.dp))
                Image(
                    bitmap = screenshot.asImageBitmap(),
                    contentDescription = stringResource(R.string.report_problem_screenshot_preview),
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = SCREENSHOT_PREVIEW_MAX_HEIGHT)
                )
                SettingsSwitchItem(
                    title = stringResource(R.string.report_problem_include_screenshot),
                    summary = stringResource(R.string.report_problem_include_screenshot_summary),
                    checked = includeScreenshot,
                    onCheckedChange = { includeScreenshot = it }
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.report_problem_shared_heading),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = diagnosticSummary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
                TextButton(onClick = { onOpenGitHubIssue(description) }) {
                    Text(stringResource(R.string.report_problem_open_github))
                }
                Button(onClick = { onShare(description, includeScreenshot && screenshot != null) }) {
                    Text(stringResource(R.string.report_problem_share))
                }
            }
        }
    }
}

private val SCREENSHOT_PREVIEW_MAX_HEIGHT = 180.dp
