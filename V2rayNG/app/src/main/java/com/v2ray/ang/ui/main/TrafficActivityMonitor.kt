package com.v2ray.ang.ui.main

import com.v2ray.ang.dto.OutboundTrafficStat

/**
 * Tracks real downlink activity between HealthyGuard's idle checks.
 *
 * The core traffic query resets its counters, so each sample is accumulated here until the guard
 * consumes it. A stall is reported once after observed download activity goes quiet; new traffic
 * rearms the detector.
 */
internal class TrafficActivityMonitor(
    private val stallTimeoutMs: Long = DEFAULT_STALL_TIMEOUT_MS,
) {
    private var pendingDownBytes = 0L
    private var lastDownlinkAtMs: Long? = null
    private var stallReported = false

    @Synchronized
    fun onTrafficSample(downBytes: Long, nowMs: Long): Boolean {
        if (downBytes > 0L) {
            pendingDownBytes = (pendingDownBytes + downBytes).coerceAtLeast(0L)
            lastDownlinkAtMs = nowMs
            stallReported = false
            return false
        }

        val lastActivity = lastDownlinkAtMs ?: return false
        if (!stallReported && nowMs - lastActivity >= stallTimeoutMs) {
            stallReported = true
            return true
        }
        return false
    }

    @Synchronized
    fun consumeRecentDownBytes(): Long {
        val result = pendingDownBytes
        pendingDownBytes = 0L
        return result
    }

    @Synchronized
    fun reset() {
        pendingDownBytes = 0L
        lastDownlinkAtMs = null
        stallReported = false
    }

    companion object {
        const val DEFAULT_STALL_TIMEOUT_MS = 45_000L
    }
}

/**
 * Policy groups use generated proxy-* member tags and balancer tags. Custom profiles may use
 * arbitrary outbound names, so fall back to all non-direct outbounds when no proxy tag is present.
 */
private fun proxyTrafficStats(stats: Iterable<OutboundTrafficStat>): Sequence<OutboundTrafficStat> {
    val snapshot = stats.toList()
    val proxyMembers = snapshot.filter {
        it.tag == "proxy" || it.tag.startsWith("proxy-")
    }
    val balancers = snapshot.filter {
        it.tag == "balancer" || it.tag.startsWith("balancer-")
    }
    val selected = when {
        proxyMembers.isNotEmpty() -> proxyMembers
        balancers.isNotEmpty() -> balancers
        else -> snapshot.filter {
            it.tag != "direct" && it.tag != "block" && it.tag != "dns-out"
        }
    }
    return selected.asSequence()
}

internal fun sumProxyDownlinkBytes(stats: Iterable<OutboundTrafficStat>): Long =
    proxyTrafficStats(stats)
        .filter { it.direction.equals("downlink", ignoreCase = true) }
        .sumOf { it.value.coerceAtLeast(0L) }

internal fun sumProxyUplinkBytes(stats: Iterable<OutboundTrafficStat>): Long =
    proxyTrafficStats(stats)
        .filter { it.direction.equals("uplink", ignoreCase = true) }
        .sumOf { it.value.coerceAtLeast(0L) }
