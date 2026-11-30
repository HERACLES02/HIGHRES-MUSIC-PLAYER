package com.localmusic.core

/**
 * Decides when one playback of a song counts as a play: once it has been listened to for half its length or
 * four minutes, whichever comes first (four minutes when the length is unknown). Each [begin] starts a playback
 * that can count once, so a replay or a repeat-one loop counts again but seeking back within one playback does not.
 *
 * Listened time for one observation is the smaller of how far the position moved and how much clock time
 * passed, capped at [MAX_STEP_MS]. A forward seek therefore earns no more than the time that really passed,
 * a backward seek earns nothing, and a late observation after a long gap cannot turn a jump into listening.
 */
class PlayCounter {
    private var neededMs = 0L
    private var heardMs = 0L
    private var counted = true
    private var lastPositionMs = 0L
    private var lastClockMs = 0L

    /** Starts a new playback of a song lasting [durationMs] (null or 0 when unknown) at [positionMs]. */
    fun begin(durationMs: Long?, positionMs: Long, nowMs: Long) {
        neededMs = thresholdMs(durationMs); heardMs = 0; counted = false
        lastPositionMs = positionMs; lastClockMs = nowMs
    }

    /** Feeds one observation; returns true exactly once per playback, when it first reaches the mark. */
    fun observe(positionMs: Long, nowMs: Long, playing: Boolean): Boolean {
        if (playing && !counted) heardMs += minOf(positionMs - lastPositionMs, nowMs - lastClockMs, MAX_STEP_MS).coerceAtLeast(0)
        lastPositionMs = positionMs; lastClockMs = nowMs
        if (counted || heardMs < neededMs) return false
        counted = true
        return true
    }

    companion object {
        const val MAX_MARK_MS = 240_000L
        /** The service observes every 250 ms while playing; anything longer between two observations is not trusted. */
        const val MAX_STEP_MS = 5_000L
        fun thresholdMs(durationMs: Long?): Long = durationMs?.takeIf { it > 0 }?.let { minOf(it / 2, MAX_MARK_MS) } ?: MAX_MARK_MS
    }
}
