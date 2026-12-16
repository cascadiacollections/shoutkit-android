package com.cascadiacollections.sir.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.cascadiacollections.sir.core.model.Station

/** The TV search row's state, and how to run a search. */
internal class TvSearchState(
    /** The answer to the last search submitted; [TvSearch.Idle] until the first. */
    val result: TvSearch,
    /** Runs a search for the given text. */
    val submit: (String) -> Unit,
    /** Runs the last search again if it failed (back in the foreground, or back online). */
    val retryFailed: () -> Unit = {}
)

/**
 * The Android TV home's station search: the query last submitted and [search]'s answer to it.
 *
 * Every submission runs, including the same text again. Keyed on the text alone, pressing
 * Search a second time was a no-op, so a search that failed (offline, a mirror down) could
 * only be retried by editing the query.
 */
@Composable
internal fun rememberTvSearchState(search: suspend (String) -> Result<List<Station>>): TvSearchState {
    var submitted by rememberSaveable { mutableStateOf("") }
    var submissions by rememberSaveable { mutableIntStateOf(0) }
    val currentSearch by rememberUpdatedState(search)
    val result by produceState<TvSearch>(TvSearch.Idle, submitted, submissions) {
        if (submitted.isBlank()) {
            value = TvSearch.Idle
            return@produceState
        }
        value = TvSearch.Loading
        value = currentSearch(submitted).fold(
            onSuccess = { TvSearch.Loaded(it) },
            onFailure = { TvSearch.Failed }
        )
    }
    val submit: (String) -> Unit = remember {
        { query ->
            submitted = query
            submissions += 1
        }
    }
    val retryFailed: () -> Unit = {
        if (result == TvSearch.Failed) submit(submitted)
    }
    return TvSearchState(result, submit, retryFailed)
}
