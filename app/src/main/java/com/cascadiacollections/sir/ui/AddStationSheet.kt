package com.cascadiacollections.sir.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.cascadiacollections.sir.R
import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.persistence.PlaylistCodec

/**
 * Bottom sheet for adding a station that isn't in the directory, by its stream URL.
 *
 * The URL may be a direct stream or a playlist (`.pls`, `.m3u`, `.xspf`, `.asx`; playback resolves those),
 * and may omit `https://`. The name is optional; [PlaylistCodec.stationForUrl] falls back
 * to the stream's host. [onAdd] receives the station to save; whether it was a duplicate
 * is the caller's to report.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddStationSheet(onDismiss: () -> Unit, onAdd: (Station) -> Unit, modifier: Modifier = Modifier) {
    var url by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }

    val station = PlaylistCodec.stationForUrl(url, name)
    // Not an error while the field is still empty: nothing has been typed to be wrong.
    val showUrlError = url.isNotBlank() && station == null

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(stringResource(R.string.add_station), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text(stringResource(R.string.station_url_label)) },
                singleLine = true,
                isError = showUrlError,
                supportingText = {
                    Text(
                        stringResource(
                            if (showUrlError) R.string.add_station_url_invalid else R.string.add_station_url_hint
                        )
                    )
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(AddStationSheetTestTags.URL_FIELD)
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.add_station_name_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(AddStationSheetTestTags.NAME_FIELD)
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag(AddStationSheetTestTags.CANCEL_BUTTON)
                ) { Text(stringResource(R.string.cancel)) }
                TextButton(
                    onClick = { station?.let(onAdd) },
                    enabled = station != null,
                    modifier = Modifier.testTag(AddStationSheetTestTags.ADD_BUTTON)
                ) { Text(stringResource(R.string.add)) }
            }
        }
    }
}
