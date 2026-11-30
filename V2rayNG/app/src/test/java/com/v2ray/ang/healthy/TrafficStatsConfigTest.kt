package com.v2ray.ang.healthy

import com.v2ray.ang.util.JsonUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrafficStatsConfigTest {

    @Test
    fun addsStatsAndSystemPolicyWhenMissing() {
        val out = JsonUtil.parseString(TrafficStatsConfig.ensure("""{"outbounds":[]}"""))!!

        assertTrue(out.has("stats"))
        val system = out.getAsJsonObject("policy").getAsJsonObject("system")
        assertTrue(system.get("statsOutboundUplink").asBoolean)
        assertTrue(system.get("statsOutboundDownlink").asBoolean)
    }

    @Test
    fun keepsExistingPolicyLevels() {
        val input = """{"policy":{"levels":{"0":{"connIdle":300}}}}"""
        val out = JsonUtil.parseString(TrafficStatsConfig.ensure(input))!!

        val policy = out.getAsJsonObject("policy")
        assertEquals(300, policy.getAsJsonObject("levels").getAsJsonObject("0").get("connIdle").asInt)
        assertTrue(policy.getAsJsonObject("system").get("statsOutboundUplink").asBoolean)
    }

    @Test
    fun returnsUnparsableContentUnchanged() {
        assertEquals("not json", TrafficStatsConfig.ensure("not json"))
    }
}
