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
import com.v2ray.ang.util.BoundedDownloadException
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

/**
 * Allows one alternate-endpoint attempt for the first sample only. Bytes already received from
 * the primary endpoint consume the same 512 KiB payload budget; the alternate sample must still
 * receive at least [minimumAlternateBytes] so its throughput measurement remains meaningful.
 */
internal object VerifiedDownloadEndpointPolicy {
    fun alternateEndpointByteBudget(
        sampleIndex: Int,
        failure: BoundedDownloadException,
        maximumSampleBytes: Int,
        minimumAlternateBytes: Int,
    ): Int? {
        if (sampleIndex != 1 || maximumSampleBytes <= 0 ||
            minimumAlternateBytes <= 0 || minimumAlternateBytes > maximumSampleBytes
        ) return null
        if (failure.bytesReceived < 0 || failure.bytesReceived >= maximumSampleBytes) return null

        val fallbackAllowed = when (failure.phase) {
            "connection", "headers" -> failure.bytesReceived == 0
            "http" -> failure.bytesReceived == 0 && failure.httpStatus != null
            "body" -> true
            else -> false
        }
        if (!fallbackAllowed) return null

        val remainingBytes = maximumSampleBytes - failure.bytesReceived
        return remainingBytes.takeIf { it >= minimumAlternateBytes }
    }
}

internal class VerifiedDownloadWorker(context: Context) {
    private val appContext = context.applicationContext

    suspend fun test(guid: String): VerifiedDownloadResult? =
        withContext(Dispatchers.IO) {
            testOnIo(guid)
        }

    private suspend fun testOnIo(guid: String): VerifiedDownloadResult? {
        var phase = "profile"
        var endpoint = "cloudflare"
        var primaryFailure: Throwable? = null
        var stopController: (() -> Unit)? = null
        try {
            val profile = MmkvManager.decodeServerConfig(guid) ?: return null
            if (profile.configType == EConfigType.CUSTOM || profile.configType.isComplexType()) return null

            phase = "config"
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

            phase = "core_environment"
            CoreNativeManager.initCoreEnv(appContext)
            val controller = CoreNativeManager.newCoreController(DownloadTestCoreCallback())
            stopController = { controller.stopLoop() }

            phase = "core_start"
            controller.startLoop(configJson.toString(), 0)
            if (!controller.isRunning) throw IOException("Temporary core failed to start")

            phase = "sample1_cloudflare"
            val first = try {
                HttpUtil.downloadThroughSocks(
                    DOWNLOAD_URL, socksPort, MAX_BYTES_PER_SAMPLE, SAMPLE_TIMEOUT_MS
                )
            } catch (failure: BoundedDownloadException) {
                val fallbackBudget = VerifiedDownloadEndpointPolicy.alternateEndpointByteBudget(
                    sampleIndex = 1,
                    failure = failure,
                    maximumSampleBytes = MAX_BYTES_PER_SAMPLE,
                    minimumAlternateBytes = MIN_FALLBACK_SAMPLE_BYTES,
                ) ?: throw failure
                endpoint = "hetzner_fsn1"
                LogUtil.w(
                    AppConfig.TAG,
                    "VerifiedDownloadWorker: candidate=${guid} phase=sample1 endpoint=cloudflare " +
                        "bytes=${failure.bytesReceived} fallbackBudget=$fallbackBudget " +
                        "elapsedMs=${failure.elapsedMillis} http=${failure.httpStatus ?: "none"} " +
                        "error=${failure.cause?.javaClass?.simpleName ?: failure.javaClass.simpleName}; " +
                        "retrying on alternate endpoint within remaining payload budget",
                )
                phase = "sample1_hetzner_fsn1"
                HttpUtil.downloadThroughSocks(
                    FALLBACK_DOWNLOAD_URL, socksPort, fallbackBudget, SAMPLE_TIMEOUT_MS
                )
            }

            phase = "sample2_${endpoint}"
            val second = HttpUtil.downloadThroughSocks(
                if (endpoint == "cloudflare") DOWNLOAD_URL else FALLBACK_DOWNLOAD_URL,
                socksPort,
                MAX_BYTES_PER_SAMPLE,
                SAMPLE_TIMEOUT_MS,
            )
            phase = "qualification"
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
            if (e is CancellationException || e is Error) throw e
            val downloadFailure = e as? BoundedDownloadException
            LogUtil.w(
                AppConfig.TAG,
                "VerifiedDownloadWorker: candidate=${guid} phase=${phase} endpoint=${endpoint} " +
                    "bytes=${downloadFailure?.bytesReceived ?: "unknown"} " +
                    "elapsedMs=${downloadFailure?.elapsedMillis ?: "unknown"} " +
                    "http=${downloadFailure?.httpStatus ?: "unknown"} " +
                    "error=${e.javaClass.simpleName}: ${e.message}",
            )
            throw IOException("Candidate $guid failed during $phase", e)
        } finally {
            try {
                stopController?.invoke()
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
        const val MIN_FALLBACK_SAMPLE_BYTES = 256 * 1024
        const val SAMPLE_TIMEOUT_MS = 20_000
        const val DOWNLOAD_URL = "https://speed.cloudflare.com/__down?bytes=524288"
        const val FALLBACK_DOWNLOAD_URL = "https://fsn1-speed.hetzner.com/100MB.bin"
    }
}
