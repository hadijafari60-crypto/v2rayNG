package com.v2ray.ang.ui.main

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import com.v2ray.ang.dto.OutboundTrafficStat

class TrafficActivityMonitorTest {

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

    @Test
    fun sumsOnlyProxyUplinkTraffic() {
        val stats = listOf(
            OutboundTrafficStat("proxy", "uplink", 120L),
            OutboundTrafficStat("direct", "uplink", 900L),
            OutboundTrafficStat("proxy", "downlink", 80L),
            OutboundTrafficStat("proxy", "uplink", -10L),
        )

        assertEquals(120L, sumProxyUplinkBytes(stats))
    }

    @Test
    fun sumsPolicyGroupMemberTrafficWithoutDoubleCountingBalancer() {
        val stats = listOf(
            OutboundTrafficStat("proxy-Healthy-1", "downlink", 500L),
            OutboundTrafficStat("proxy-Healthy-1", "uplink", 200L),
            OutboundTrafficStat("balancer", "downlink", 500L),
            OutboundTrafficStat("direct", "downlink", 900L),
        )

        assertEquals(500L, sumProxyDownlinkBytes(stats))
        assertEquals(200L, sumProxyUplinkBytes(stats))
    }

    @Test
    fun fallsBackToCustomOutboundTagsWhenNoProxyTagExists() {
        val stats = listOf(
            OutboundTrafficStat("my-custom-outbound", "downlink", 700L),
            OutboundTrafficStat("my-custom-outbound", "uplink", 300L),
            OutboundTrafficStat("direct", "downlink", 1_000L),
            OutboundTrafficStat("block", "uplink", 50L),
        )

        assertEquals(700L, sumProxyDownlinkBytes(stats))
        assertEquals(300L, sumProxyUplinkBytes(stats))
    }

    @Test
    fun sumsPolicyGroupMemberTrafficWithoutDoubleCountingBalancer() {
        val stats = listOf(
            OutboundTrafficStat("proxy-Healthy-1", "downlink", 500L),
            OutboundTrafficStat("proxy-Healthy-1", "uplink", 200L),
            OutboundTrafficStat("balancer", "downlink", 500L),
            OutboundTrafficStat("direct", "downlink", 900L),
        )

        assertEquals(500L, sumProxyDownlinkBytes(stats))
        assertEquals(200L, sumProxyUplinkBytes(stats))
    }

    @Test
    fun fallsBackToCustomOutboundTagsWhenNoProxyTagExists() {
        val stats = listOf(
            OutboundTrafficStat("my-custom-outbound", "downlink", 700L),
            OutboundTrafficStat("my-custom-outbound", "uplink", 300L),
            OutboundTrafficStat("direct", "downlink", 1_000L),
            OutboundTrafficStat("block", "uplink", 50L),
        )

        assertEquals(700L, sumProxyDownlinkBytes(stats))
        assertEquals(300L, sumProxyUplinkBytes(stats))
    }
}
