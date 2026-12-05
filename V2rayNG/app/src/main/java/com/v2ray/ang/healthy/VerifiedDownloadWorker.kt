package com.v2ray.ang.healthy

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.CoreConfigManager
import com.v2ray.ang.core.CoreNativeManager
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.extension.isComplexType
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import libv2ray.CoreCallbackHandler
import java.io.IOException

internal data class VerifiedDownloadResult(
    val speedMbps: Double,
    val stability: Double,
    val averageTtfbMillis: Long,
    val testedAt: Long,
)

internal class VerifiedDownloadWorker(context: Context) {
    private val appContext = context.applicationContext

    suspend fun test(guid: String): VerifiedDownloadResult? =
        withContext(Dispatchers.IO) {
            testOnIo(guid)
        }

    private suspend fun testOnIo(guid: String): VerifiedDownloadResult? {
        val profile = MmkvManager.decodeServerConfig(guid) ?: return null
        if (profile.configType == EConfigType.CUSTOM || profile.configType.isComplexType()) return null

        val configResult = CoreConfigManager.getV2rayConfig4Speedtest(appContext, guid)
        if (!configResult.status) {
            throw IOException(configResult.errorMessage.ifBlank { "Unable to build candidate config" })
        }

        val socksPort = Utils.findRandomFreePort()
        if (socksPort !in 1..65535) throw IOException("Unable to allocate local SOCKS port")
        val configJson = JsonUtil.parseString(configResult.content)
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?: throw IOException("Candidate config is not a JSON object")
        configureSocksInbound(configJson, socksPort)

        CoreNativeManager.initCoreEnv(appContext)
        val controller = CoreNativeManager.newCoreController(DownloadTestCoreCallback())
        var primaryFailure: Throwable? = null
        try {
            controller.startLoop(configJson.toString(), 0)
            if (!controller.isRunning) throw IOException("Temporary core failed to start")

            val first = HttpUtil.downloadThroughSocks(
                DOWNLOAD_URL, socksPort, MAX_BYTES_PER_SAMPLE, SAMPLE_TIMEOUT_MS
            )
            val second = HttpUtil.downloadThroughSocks(
                DOWNLOAD_URL, socksPort, MAX_BYTES_PER_SAMPLE, SAMPLE_TIMEOUT_MS
            )
            val firstMbps = toMbps(first.bytesReceived, first.durationMillis)
            val secondMbps = toMbps(second.bytesReceived, second.durationMillis)
            if (firstMbps <= 0.0 || secondMbps <= 0.0) {
                throw IOException("Download throughput was not measurable")
            }

            val qualification = VerifiedDownloadQualification.evaluate(firstMbps, secondMbps)
                ?: return null
            return VerifiedDownloadResult(
                speedMbps = qualification.averageSpeedMbps,
                stability = qualification.stability,
                averageTtfbMillis = (first.ttfbMillis + second.ttfbMillis) / 2L,
                testedAt = System.currentTimeMillis(),
            )
        } catch (e: Throwable) {
            primaryFailure = e
            throw e
        } finally {
            try {
                controller.stopLoop()
            } catch (cleanupFailure: Exception) {
                LogUtil.e(
                    AppConfig.TAG,
                    "VerifiedDownloadWorker: failed to stop temporary core for $guid",
                    cleanupFailure,
                )
                val operationFailure = primaryFailure
                if (operationFailure is CancellationException || operationFailure is Error) {
                    operationFailure.addSuppressed(cleanupFailure)
                } else {
                    val failure = IllegalStateException(
                        "Failed to stop temporary core for $guid",
                        operationFailure ?: cleanupFailure,
                    )
                    if (operationFailure != null && operationFailure !== cleanupFailure) {
                        failure.addSuppressed(cleanupFailure)
                    }
                    throw failure
                }
            }
        }
    }

    private fun configureSocksInbound(config: JsonObject, port: Int) {
        val outbounds = config.getAsJsonArray("outbounds")
            ?: throw IOException("Candidate config has no outbounds")
        val hasProxy = outbounds.any { element ->
            element.takeIf { it.isJsonObject }?.asJsonObject
                ?.get("tag")?.takeIf { it.isJsonPrimitive }?.asString == AppConfig.TAG_PROXY
        }
        if (!hasProxy) throw IOException("Candidate config has no proxy outbound")

        val inbounds = config.getAsJsonArray("inbounds") ?: JsonArray().also {
            config.add("inbounds", it)
        }
        inbounds.add(JsonObject().apply {
            addProperty("tag", SOCKS_INBOUND_TAG)
            addProperty("listen", AppConfig.LOOPBACK)
            addProperty("port", port)
            addProperty("protocol", "socks")
            add("settings", JsonObject().apply {
                addProperty("auth", "noauth")
                addProperty("udp", false)
                addProperty("userLevel", 0)
            })
        })

        val routing = config.getAsJsonObject("routing") ?: JsonObject().also {
            config.add("routing", it)
        }
        val rules = routing.getAsJsonArray("rules") ?: JsonArray().also {
            routing.add("rules", it)
        }
        rules.add(JsonObject().apply {
            addProperty("type", "field")
            add("inboundTag", JsonArray().apply { add(SOCKS_INBOUND_TAG) })
            addProperty("outboundTag", AppConfig.TAG_PROXY)
        })
    }

    private fun toMbps(bytes: Int, durationMillis: Long): Double =
        bytes.toDouble() * 8.0 / (durationMillis.coerceAtLeast(1L).toDouble() * 1000.0)

    private class DownloadTestCoreCallback : CoreCallbackHandler {
        override fun startup(): Long = 0L
        override fun shutdown(): Long = 0L
        override fun onEmitStatus(l: Long, s: String?): Long = 0L
    }

    private companion object {
        const val SOCKS_INBOUND_TAG = "verified-download-socks"
        const val MAX_BYTES_PER_SAMPLE = 512 * 1024
        const val SAMPLE_TIMEOUT_MS = 20_000
        const val DOWNLOAD_URL = "https://speed.cloudflare.com/__down?bytes=524288"
    }
}
