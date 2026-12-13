package com.v2ray.ang.util

import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.LOOPBACK
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

data class BoundedDownloadResult(
    val bytesReceived: Int,
    val durationMillis: Long,
    val ttfbMillis: Long,
)

/** Captures observable OkHttp request stages without recording URLs, headers, or credentials. */
private class BoundedDownloadEventListener : EventListener() {
    private val startedAt = android.os.SystemClock.elapsedRealtime()
    private val events = ArrayList<String>()

    @Volatile
    private var currentPhase = "call_start"

    @Synchronized
    private fun mark(phase: String) {
        currentPhase = phase
        if (events.size < 20) {
            val elapsed = (android.os.SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
            events += "${phase}@${elapsed}ms"
        }
    }

    @Synchronized
    fun failurePhase(): String = when (currentPhase) {
        "dns" -> "dns"
        "connect_via_socks" -> "connect_or_socks"
        "connect" -> "connect"
        "tls" -> "tls"
        "request_headers" -> "request"
        "response_headers" -> "response_headers"
        "response_body" -> "body"
        "connect_complete" -> "tls_or_request"
        "tls_complete" -> "request"
        "request_headers_sent" -> "response_headers"
        "response_headers_received" -> "body"
        else -> "proxy_or_dns"
    }

    @Synchronized
    fun summary(): String = events.joinToString(">")

    override fun callStart(call: Call) = mark("call_start")
    override fun dnsStart(call: Call, domainName: String) = mark("dns")
    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) =
        mark("dns_complete")
    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) =
        mark(if (proxy.type() == Proxy.Type.SOCKS) "connect_via_socks" else "connect")
    override fun connectEnd(
        call: Call,
        inetSocketAddress: InetSocketAddress,
        proxy: Proxy,
        protocol: Protocol?,
    ) = mark("connect_complete")
    override fun secureConnectStart(call: Call) = mark("tls")
    override fun secureConnectEnd(call: Call, handshake: Handshake?) = mark("tls_complete")
    override fun requestHeadersStart(call: Call) = mark("request_headers")
    override fun requestHeadersEnd(call: Call, request: Request) = mark("request_headers_sent")
    override fun responseHeadersStart(call: Call) = mark("response_headers")
    override fun responseHeadersEnd(call: Call, response: Response) = mark("response_headers_received")
    override fun responseBodyStart(call: Call) = mark("response_body")
    override fun responseBodyEnd(call: Call, byteCount: Long) = mark("response_body_complete")

    override fun callFailed(call: Call, ioe: IOException) {
        synchronized(this) {
            if (events.size < 20) {
                val elapsed = (android.os.SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
                events += "call_failed@${elapsed}ms"
            }
        }
    }
}

/** Failure details for bounded proxy downloads; response bodies and credentials are never retained. */
internal class BoundedDownloadException(
    val bytesReceived: Int,
    val elapsedMillis: Long,
    val phase: String,
    val httpStatus: Int? = null,
    val ttfbMillis: Long? = null,
    val diagnostics: String? = null,
    cause: Throwable? = null,
) : IOException(
    buildString {
        append("Bounded download failed during ")
        append(phase)
        append("; bytes=")
        append(bytesReceived)
        httpStatus?.let {
            append("; httpStatus=")
            append(it)
        }
    },
    cause,
)

object BoundedDownloadUtil {
    /**
     * Downloads at most [maxBytes] through a local SOCKS5 proxy.
     * The call has a hard timeout; cancellation cancels the underlying OkHttp call.
     */
    @Throws(IOException::class)
    suspend fun downloadThroughSocks(
        url: String,
        socksPort: Int,
        maxBytes: Int,
        timeoutMs: Int,
    ): BoundedDownloadResult {
        require(socksPort in 1..65535) { "Invalid SOCKS port" }
        require(maxBytes > 0) { "maxBytes must be positive" }
        require(timeoutMs > 0) { "timeoutMs must be positive" }

        val eventTrace = BoundedDownloadEventListener()
        val client = okhttp3.OkHttpClient.Builder()
            .eventListener(eventTrace)
            .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress(LOOPBACK, socksPort)))
            .connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept-Encoding", "identity")
            .header("Connection", "close")
            .build()
        val startedAt = android.os.SystemClock.elapsedRealtime()

        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }

            fun elapsedMillis(): Long =
                (android.os.SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)

            fun complete(result: Result<BoundedDownloadResult>) {
                client.connectionPool.evictAll()
                client.dispatcher.executorService.shutdown()
                if (continuation.isActive) continuation.resumeWith(result)
            }

            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    complete(
                        Result.failure(
                            BoundedDownloadException(
                                bytesReceived = 0,
                                elapsedMillis = elapsedMillis(),
                                phase = eventTrace.failurePhase(),
                                diagnostics = eventTrace.summary(),
                                cause = e,
                            ),
                        ),
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    var received = 0
                    var responseStatus: Int? = null
                    var ttfbMillis: Long? = null
                    val result = try {
                        Result.success(response.use {
                            ttfbMillis =
                                (android.os.SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
                            responseStatus = it.code
                            if (it.code != 200) {
                                throw BoundedDownloadException(
                                    bytesReceived = 0,
                                    elapsedMillis = elapsedMillis(),
                                    phase = "http",
                                    httpStatus = it.code,
                                    ttfbMillis = ttfbMillis,
                                    diagnostics = eventTrace.summary(),
                                )
                            }
                            val body = it.body ?: throw BoundedDownloadException(
                                bytesReceived = 0,
                                elapsedMillis = elapsedMillis(),
                                phase = "headers",
                                httpStatus = it.code,
                                ttfbMillis = ttfbMillis,
                                diagnostics = eventTrace.summary(),
                            )
                            val bodyStartedAt = android.os.SystemClock.elapsedRealtime()
                            body.byteStream().use { input ->
                                val buffer = ByteArray(8 * 1024)
                                while (received < maxBytes) {
                                    val count = input.read(buffer, 0, minOf(buffer.size, maxBytes - received))
                                    if (count < 0) break
                                    if (count == 0) continue
                                    received += count
                                }
                            }
                            val durationMillis =
                                (android.os.SystemClock.elapsedRealtime() - bodyStartedAt).coerceAtLeast(1L)
                            if (received < maxBytes) {
                                throw BoundedDownloadException(
                                    bytesReceived = received,
                                    elapsedMillis = elapsedMillis(),
                                    phase = "body",
                                    httpStatus = it.code,
                                    ttfbMillis = ttfbMillis,
                                    diagnostics = eventTrace.summary(),
                                )
                            }
                            BoundedDownloadResult(received, durationMillis, ttfbMillis ?: 0L)
                        })
                    } catch (e: BoundedDownloadException) {
                        Result.failure(e)
                    } catch (e: Exception) {
                        Result.failure(
                            BoundedDownloadException(
                                bytesReceived = received,
                                elapsedMillis = elapsedMillis(),
                                phase = "body",
                                httpStatus = responseStatus,
                                ttfbMillis = ttfbMillis,
                                diagnostics = eventTrace.summary(),
                                cause = e,
                            ),
                        )
                    }
                    complete(result)
                }
            })
        }
    }
}
