package com.cascadiacollections.sir

import com.cascadiacollections.sir.core.model.Station
import com.cascadiacollections.sir.core.model.WatchStationSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Turns the phone's selection and recents into the watch payload and hands each distinct,
 * settled value to [publish] — the transport is the caller's (the Wearable Data Layer in
 * the Play flavor, see `WearStationPublisher`).
 *
 * Selecting a station writes the selection and the recents in one DataStore transaction,
 * but the two flows still emit separately; the debounce coalesces such a burst into one
 * write, and `distinctUntilChanged` drops writes that would not change what the watch
 * shows. A failed publish is dropped: the next change re-sends the whole state anyway.
 *
 * Stations hidden from the phone's Recently Played shelf ([hiddenRecentIds]) are left out
 * of the recents, so hiding one there takes it off the watch too.
 */
class WatchStationSyncer(
    private val selected: Flow<Station?>,
    private val recents: Flow<List<Station>>,
    private val hiddenRecentIds: Flow<Set<String>>,
    private val publish: suspend (String) -> Unit,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS
) {

    /** Launches observation of the selection, recents and hidden ids on [scope], pushing debounced payloads. */
    @OptIn(FlowPreview::class)
    fun start(scope: CoroutineScope): Job = scope.launch {
        combine(selected, recents, hiddenRecentIds) { last, recent, hidden ->
            WatchStationSync.payload(last, recent.filterNot { it.id in hidden })
        }
            .distinctUntilChanged()
            .debounce(debounceMs)
            .collect { payload ->
                try {
                    publish(WatchStationSync.encode(payload))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Sync is best effort; it must never take the app scope down.
                }
            }
    }

    companion object {
        /** Default debounce window in ms to coalesce simultaneous selection and recents updates. */
        const val DEFAULT_DEBOUNCE_MS: Long = 1_000L
    }
}
