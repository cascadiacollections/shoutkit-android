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
    fun remainingMinutes(firesAtEpochMillis: Long, nowEpochMillis: Long): Int? {
        if (firesAtEpochMillis <= 0L) return null
        val remainingMillis = firesAtEpochMillis - nowEpochMillis
        if (remainingMillis <= 0L) return null
        return (remainingMillis / 60_000L).toInt().coerceAtLeast(1)
    }
}
