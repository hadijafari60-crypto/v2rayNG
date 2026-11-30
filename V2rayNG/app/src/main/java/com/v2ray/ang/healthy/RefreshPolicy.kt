package com.v2ray.ang.healthy

/** When the Healthy group counts as out of date, and when the automatic refresh looks again. */
internal object RefreshPolicy {
    const val INTERVAL_MS = 60 * 60_000L
    const val MIN_WAIT_MS = 60_000L

    /** A group that was never refreshed (or not within the interval) is stale. */
    fun isStale(lastRefreshAt: Long, now: Long): Boolean =
        lastRefreshAt <= 0L || now - lastRefreshAt >= INTERVAL_MS

    /** How long the automatic refresh loop sleeps before it checks again. */
    fun nextCheckDelay(lastRefreshAt: Long, now: Long): Long =
        if (lastRefreshAt <= 0L) MIN_WAIT_MS
        else (lastRefreshAt + INTERVAL_MS - now).coerceAtLeast(MIN_WAIT_MS)
}
