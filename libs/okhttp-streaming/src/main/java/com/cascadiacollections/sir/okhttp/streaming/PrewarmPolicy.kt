package com.cascadiacollections.sir.okhttp.streaming

/** What the active network costs the listener, as far as a warm-up is concerned. */
enum class NetworkCost {
    /** Wi-Fi, Ethernet or anything else that reports `NET_CAPABILITY_NOT_METERED`. */
    UNMETERED,

    /** Mobile data, a hotspot, or a Wi-Fi network the user marked as metered. */
    METERED,

    /** No active network, or one without internet. */
    NONE;

    companion object {
        /**
         * Classifies the active network. `ConnectivityManager.isActiveNetworkMetered` reports
         * `true` when there is no network at all, so connectivity is checked first (the same
         * gotcha `RadioViewModel.checkMeteredNetwork` works around): no network is [NONE], never
         * [METERED].
         *
         * @param hasInternet Whether there is an active network with `NET_CAPABILITY_INTERNET`.
         * @param notMetered Whether that network has `NET_CAPABILITY_NOT_METERED`.
         */
        fun of(hasInternet: Boolean, notMetered: Boolean): NetworkCost = when {
            !hasInternet -> NONE
            notMetered -> UNMETERED
            else -> METERED
        }
    }
}

/** Data Saver as it applies to this app (`ConnectivityManager.getRestrictBackgroundStatus`). */
enum class DataSaver {
    /** `RESTRICT_BACKGROUND_STATUS_DISABLED`: Data Saver is off. */
    DISABLED,

    /** `RESTRICT_BACKGROUND_STATUS_WHITELISTED`: on, but the user exempted this app. */
    WHITELISTED,

    /** `RESTRICT_BACKGROUND_STATUS_ENABLED`: on, and this app's background data is restricted. */
    ENABLED
}

/** Why a warm-up is being asked for, which decides how much it may cost. */
enum class WarmupReason {
    /**
     * A guess that the listener will play one of these stations soon (app start, a resumed
     * process). Nobody asked for audio yet, so it must cost nothing the listener would notice:
     * no metered data, nothing under Data Saver, nothing in battery saver.
     */
    SPECULATIVE,

    /**
     * The listener has just asked for a station (pressed play, chose it in the car, opened its
     * link). The stream connects next either way, so warming its host only moves that cost a few
     * hundred milliseconds earlier: it may run on metered networks, under Data Saver and in
     * battery saver. It still needs a network.
     */
    USER_INTENT
}

/** The device state a [PrewarmPolicy] decides on. */
data class PrewarmConditions(val network: NetworkCost, val dataSaver: DataSaver, val powerSave: Boolean)

/** The outcome of a [PrewarmPolicy], with the reason a warm-up was skipped. */
enum class PrewarmDecision {
    ALLOW,
    SKIP_NO_NETWORK,
    SKIP_POWER_SAVE,
    SKIP_DATA_SAVER,
    SKIP_METERED;

    /** Whether the warm-up may go ahead. */
    val allowed: Boolean get() = this == ALLOW
}

/**
 * Decides whether a connection warm-up may run. A pure function of its inputs, so every
 * combination is covered by JVM tests; the Android reads live in the app
 * (`DeviceConditions.prewarmConditions`).
 */
fun interface PrewarmPolicy {
    fun decide(reason: WarmupReason, conditions: PrewarmConditions): PrewarmDecision

    companion object {
        /**
         * - No network: always skipped; there is nothing to warm.
         * - [WarmupReason.SPECULATIVE]: skipped in battery saver, when Data Saver restricts
         *   this app (foreground or not: the app cannot tell at process start whether a
         *   listener is looking), and on any metered network. Data Saver only ever bites on
         *   metered networks, but a status of `ENABLED` is a clear "spend less", so it is
         *   honoured on Wi-Fi too.
         * - [WarmupReason.USER_INTENT]: allowed on any network: the stream it precedes is about
         *   to use the same connection.
         */
        val Default: PrewarmPolicy = PrewarmPolicy { reason, conditions ->
            when {
                conditions.network == NetworkCost.NONE -> PrewarmDecision.SKIP_NO_NETWORK
                reason == WarmupReason.USER_INTENT -> PrewarmDecision.ALLOW
                conditions.powerSave -> PrewarmDecision.SKIP_POWER_SAVE
                conditions.dataSaver == DataSaver.ENABLED -> PrewarmDecision.SKIP_DATA_SAVER
                conditions.network == NetworkCost.METERED -> PrewarmDecision.SKIP_METERED
                else -> PrewarmDecision.ALLOW
            }
        }
    }
}
