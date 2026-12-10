package com.cascadiacollections.sir.core.playback

import androidx.annotation.StringRes

/**
 * Available sleep timer durations, in minutes. ShoutKit offers 15/30/45/60; 90 is kept for
 * existing users. Persisted by [minutes], never by ordinal, so inserting an entry is safe.
 */
enum class SleepTimerDuration(val minutes: Int, @StringRes val labelRes: Int) {
    /** Sleep timer disabled. */
    OFF(0, R.string.sleep_timer_duration_off),

    /** 15-minute sleep timer. */
    FIFTEEN(15, R.string.sleep_timer_duration_15m),

    /** 30-minute sleep timer. */
    THIRTY(30, R.string.sleep_timer_duration_30m),

    /** 45-minute sleep timer. */
    FORTY_FIVE(45, R.string.sleep_timer_duration_45m),

    /** 60-minute sleep timer. */
    SIXTY(60, R.string.sleep_timer_duration_1h),

    /** 90-minute sleep timer. */
    NINETY(90, R.string.sleep_timer_duration_1h30m);

    /** Whether a countdown duration is selected (greater than zero minutes). */
    val isActive: Boolean get() = minutes > 0

    companion object {
        /** Returns the matching duration for [minutes], or [OFF] if unrecognized. */
        fun fromMinutes(minutes: Int): SleepTimerDuration = entries.find {
            it.minutes == minutes
        } ?: OFF
    }
}

/**
 * Resolves how a persisted sleep timer deadline should be restored after a process
 * restart. Extracted from the playback service so the "is it still relevant, and how
 * much is left" decision is testable without a running service.
 */
object SleepTimerRestore {

    /**
     * @return the number of whole minutes still to run, or `null` when the persisted
     *   deadline has already passed (or was never set) and should be cleared.
     */
    fun remainingMinutes(firesAtEpochMillis: Long, nowEpochMillis: Long): Int? =
        remainingMillis(firesAtEpochMillis, nowEpochMillis)?.let { (it / 60_000L).toInt().coerceAtLeast(1) }

    /**
     * Minutes to show on a countdown with [remainingMillis] left, rounded up: a 15-minute
     * timer read a few milliseconds after it was set must still say 15, not 14, and
     * 1 min 59 s left says 2. Never less than 1 while time remains.
     */
    fun displayMinutes(remainingMillis: Long): Int {
        val millis = remainingMillis.coerceAtLeast(1L)
        return ((millis + MS_PER_MINUTE - 1L) / MS_PER_MINUTE).toInt()
    }

    private const val MS_PER_MINUTE = 60_000L

    /**
     * @return the exact time still to run, or `null` when the persisted deadline has already
     *   passed (or was never set). The timer is re-armed with this, not whole minutes, so a
     *   restore neither fires early (10 min 30 s left became 10 min) nor moves the deadline.
     */
    fun remainingMillis(firesAtEpochMillis: Long, nowEpochMillis: Long): Long? {
        if (firesAtEpochMillis <= 0L) return null
        return (firesAtEpochMillis - nowEpochMillis).takeIf { it > 0L }
    }
}
