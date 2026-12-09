package com.v2ray.ang.healthy

import com.google.gson.JsonObject
import com.v2ray.ang.util.JsonUtil

/**
 * Upstream removes the core's traffic counters from the config unless the "speed in notification"
 * setting is on. The home screen needs them regardless, so they are put back right before the core
 * starts. Existing user policy levels are preserved.
 */
internal object TrafficStatsConfig {

    fun ensure(content: String): String {
        val json = JsonUtil.parseString(content) ?: return content

        if (!json.has("stats") || !json.get("stats").isJsonObject) {
            json.add("stats", JsonObject())
        }
        val policy = json.get("policy")?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
        val system = policy.get("system")?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
        system.addProperty("statsOutboundUplink", true)
        system.addProperty("statsOutboundDownlink", true)
        policy.add("system", system)
        json.add("policy", policy)

        return JsonUtil.toJsonPretty(json) ?: content
    }
}
