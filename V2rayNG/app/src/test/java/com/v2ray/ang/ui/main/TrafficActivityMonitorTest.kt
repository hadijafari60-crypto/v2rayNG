package com.v2ray.ang.ui.main

import com.v2ray.ang.dto.OutboundTrafficStat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrafficActivityMonitorTest {


    @Test
    fun sumsOnlyProxyDownlinkAndIgnoresDirectOrUploadTraffic() {
        val stats = listOf(
            OutboundTrafficStat("proxy", "downlink", 120L),
            OutboundTrafficStat("proxy", "uplink", 900L),
            OutboundTrafficStat("direct", "downlink", 5_000L),
            OutboundTrafficStat("block", "downlink", 300L),
            OutboundTrafficStat("proxy", "downlink", -10L),
        )

        assertEquals(120L, sumProxyDownlinkBytes(stats))
    }

    @Test
    fun accumulatesDownlinkBytesUntilTheGuardConsumesThem() {
        val monitor = TrafficActivityMonitor()

        assertFalse(monitor.onTrafficSample(120L, 1_000L))
        assertFalse(monitor.onTrafficSample(80L, 2_000L))

        assertEquals(200L, monitor.consumeRecentDownBytes())
        assertEquals(0L, monitor.consumeRecentDownBytes())
    }

    @Test
    fun reportsOneStallAfterObservedDownloadBecomesQuiet() {
        val monitor = TrafficActivityMonitor(stallTimeoutMs = 45_000L)

        assertFalse(monitor.onTrafficSample(1_024L, 10_000L))
        assertFalse(monitor.onTrafficSample(0L, 54_999L))
        assertTrue(monitor.onTrafficSample(0L, 55_000L))
        assertFalse(monitor.onTrafficSample(0L, 90_000L))
    }

    @Test
    fun newDownloadActivityRearmsStallDetection() {
        val monitor = TrafficActivityMonitor(stallTimeoutMs = 45_000L)

        monitor.onTrafficSample(1L, 1_000L)
        assertTrue(monitor.onTrafficSample(0L, 46_000L))

        assertFalse(monitor.onTrafficSample(10L, 50_000L))
        assertFalse(monitor.onTrafficSample(0L, 94_999L))
        assertTrue(monitor.onTrafficSample(0L, 95_000L))
    }

    @Test
    fun resetClearsPendingBytesAndPreviousActivity() {
        val monitor = TrafficActivityMonitor()
        monitor.onTrafficSample(500L, 1_000L)

        monitor.reset()

        assertEquals(0L, monitor.consumeRecentDownBytes())
        assertFalse(monitor.onTrafficSample(0L, 100_000L))
    }
}
