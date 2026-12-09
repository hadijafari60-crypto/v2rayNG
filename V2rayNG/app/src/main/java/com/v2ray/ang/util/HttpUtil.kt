package com.v2ray.ang.util

import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.LOOPBACK
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.dto.UrlContentRequest
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Headers
import okhttp3.Protocol
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.net.IDN
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MalformedURLException
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.util.concurrent.TimeUnit

data class BoundedDownloadResult(
    val bytesReceived: Int,
    val durationMillis: Long,
    val ttfbMillis: Long,
)

/**
 * Captures OkHttp's observable request stages. With SOCKS, remote DNS and parts of proxy
 * negotiation may happen inside the proxy socket operation and are not separately observable.
 */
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
            events += "$phase@${elapsed}ms"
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

/** Failure details for bounded proxy downloads, without logging response bodies or credentials. */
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

object HttpUtil {

    /**
     * Converts the domain part of a URL string to its IDN (Punycode, ASCII Compatible Encoding) format.
     *
     * For example, a URL like "https://例子.中国/path" will be converted to "https://xn--fsqu00a.xn--fiqs8s/path".
     *
     * @param str The URL string to convert (can contain non-ASCII characters in the domain).
     * @return The URL string with the domain part converted to ASCII-compatible (Punycode) format.
     */
    fun toIdnUrl(str: String): String {
        val url = URL(str)
        val host = url.host
        val asciiHost = IDN.toASCII(url.host, IDN.ALLOW_UNASSIGNED)
        if (host != asciiHost) {
            return str.replace(host, asciiHost)
        } else {
            return str
        }
    }

    /**
     * Converts a Unicode domain name to its IDN (Punycode, ASCII Compatible Encoding) format.
     * If the input is an IP address or already an ASCII domain, returns the original string.
     *
     * @param domain The domain string to convert (can include non-ASCII internationalized characters).
     * @return The domain in ASCII-compatible (Punycode) format, or the original string if input is an IP or already ASCII.
     */
    fun toIdnDomain(domain: String): String {
        // Return as is if it's a pure IP address (IPv4 or IPv6)
        if (Utils.isPureIpAddress(domain)) {
            return domain
        }

        // Return as is if already ASCII (English domain or already punycode)
        if (domain.all { it.code < 128 }) {
            return domain
        }

        // Otherwise, convert to ASCII using IDN
        return IDN.toASCII(domain, IDN.ALLOW_UNASSIGNED)
    }

    /**
     * Resolves a hostname to an IP address, returns original input if it's already an IP
     *
     * @param host The hostname or IP address to resolve
     * @param ipv6Preferred Whether to prefer IPv6 addresses, defaults to false
     * @return The resolved IP address or the original input (if it's already an IP or resolution fails)
     */
    fun resolveHostToIP(host: String, ipv6Preferred: Boolean = false): List<String>? {
        try {
            // If it's already an IP address, return it as a list
            if (Utils.isPureIpAddress(host)) {
                return null
            }

            // Get all IP addresses
            val addresses = InetAddress.getAllByName(host)
            if (addresses.isEmpty()) {
                return null
            }

            // Sort addresses based on preference
            val sortedAddresses = if (ipv6Preferred) {
                addresses.sortedWith(compareByDescending { it is Inet6Address })
            } else {
                addresses.sortedWith(compareBy { it is Inet6Address })
            }

            val ipList = sortedAddresses.mapNotNull { it.hostAddress }

            LogUtil.i(AppConfig.TAG, "Resolved IPs for $host: ${ipList.joinToString()}")

            return ipList
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to resolve host to IP", e)
            return null
        }
    }


    /**
     * Retrieves the content of a URL as a string.
     *
     * @param url The URL to fetch content from.
     * @param timeout The timeout value in milliseconds.
     * @param httpPort The HTTP port to use.
     * @return The content of the URL as a string.
     */
    fun getUrlContent(request: UrlContentRequest): String? {
        val url = request.url ?: return null
        val client = buildOkHttpClient(request.timeout, request.httpPort, request.proxyUsername, request.proxyPassword, followRedirects = true)
        val requestBuilder = Request.Builder()
            .url(url)
            .get()
            .header("Connection", "close")
        if (request.httpPort != 0 && !request.proxyUsername.isNullOrBlank() && !request.proxyPassword.isNullOrBlank()) {
            requestBuilder.header("Proxy-Authorization", Credentials.basic(request.proxyUsername, request.proxyPassword))
        }
        try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    LogUtil.w(AppConfig.TAG, "Failed to get URL content, code=${response.code}")
                    return null
                }
                return response.body?.string()
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to get URL content", e)
        }
        return null
    }

    /**
     * Retrieves the content of a URL as a string with a custom User-Agent header.
     *
     * @param url The URL to fetch content from.
     * @param timeout The timeout value in milliseconds.
     * @param httpPort The HTTP port to use.
     * @param onResponseHeaders Receives the headers of the successful response that produced the returned content.
     * @return The content of the URL as a string.
     * @throws IOException If an I/O error occurs.
     */
    @Throws(IOException::class)
    fun getUrlContentWithUserAgent(
        request: UrlContentRequest,
        onResponseHeaders: ((Headers) -> Unit)? = null
    ): String {
        var currentUrl = request.url
        var redirects = 0
        val maxRedirects = 3

        // Store origin
        val originalUrl = requireNotNull(request.url).toHttpUrl()
        val headersMap = JsonUtil.parseHeadersToMap(request.requestHeaders)

        while (redirects++ < maxRedirects) {
            if (currentUrl == null) continue
            val client = buildOkHttpClient(request.timeout, request.httpPort, request.proxyUsername, request.proxyPassword, followRedirects = false)
            val finalUserAgent = if (request.userAgent.isNullOrBlank()) {
                "v2rayNG/${BuildConfig.VERSION_NAME}"
            } else {
                request.userAgent
            }
            val requestBuilder = Request.Builder()
                .url(currentUrl)
                .get()
                .header("User-agent", finalUserAgent)
                .header("Connection", "close")

            val targetUrl = currentUrl.toHttpUrl()
            val sameOrigin =
                targetUrl.scheme == originalUrl.scheme &&
                        targetUrl.host == originalUrl.host &&
                        targetUrl.port == originalUrl.port

            if (sameOrigin) {
                applyEmbeddedBasicAuthHeader(currentUrl, requestBuilder)

                for ((key, value) in headersMap) {
                    LogUtil.d(AppConfig.TAG, "Adding custom header: $key")
                    try {
                        requestBuilder.header(key, value)
                    } catch (_: IllegalArgumentException) {
                    }
                }
            }
            client.newCall(requestBuilder.build()).execute().use { response ->
                when {
                    response.isRedirect -> {
                        val location = response.header("Location")
                        if (location.isNullOrEmpty()) {
                            throw IOException("Redirect location not found")
                        }
                        val nextUrl = resolveLocation(currentUrl, location)
                            ?.toHttpUrlOrNull()
                            ?: throw IOException("Failed to resolve redirect location")

                        if (targetUrl.isHttps && !nextUrl.isHttps) {
                            throw IOException("HTTPS to HTTP redirect is not allowed")
                        }

                        currentUrl = nextUrl.toString()
                        continue
                    }

                    response.isSuccessful -> {
                        onResponseHeaders?.invoke(response.headers)
                        return response.body?.string() ?: ""
                    }

                    else -> {
                        throw IOException("Request failed with status code ${response.code}")
                    }
                }
            }
        }
        throw IOException("Too many redirects")
    }

    private fun applyEmbeddedBasicAuthHeader(rawUrl: String, requestBuilder: Request.Builder) {
        val parsed = runCatching { URL(rawUrl) }.getOrNull() ?: return
        parsed.userInfo?.let { userInfo ->
            val colon = userInfo.indexOf(':')
            val user = runCatching {
                Utils.decodeURIComponent(if (colon >= 0) userInfo.substring(0, colon) else userInfo)
            }.getOrDefault(if (colon >= 0) userInfo.substring(0, colon) else userInfo)
            val pass = runCatching {
                Utils.decodeURIComponent(if (colon >= 0) userInfo.substring(colon + 1) else "")
            }.getOrDefault(if (colon >= 0) userInfo.substring(colon + 1) else "")
            requestBuilder.header("Authorization", Credentials.basic(user, pass))
        }
    }

    private fun buildOkHttpClient(
        timeout: Int,
        httpPort: Int,
        proxyUsername: String?,
        proxyPassword: String?,
        followRedirects: Boolean
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(timeout.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(timeout.toLong(), TimeUnit.MILLISECONDS)
            .followRedirects(followRedirects)
            .followSslRedirects(followRedirects)

        if (httpPort != 0) {
            builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(LOOPBACK, httpPort)))
            if (!proxyUsername.isNullOrBlank() && !proxyPassword.isNullOrBlank()) {
                builder.proxyAuthenticator { _, response ->
                    if (response.request.header("Proxy-Authorization") != null) {
                        null
                    } else {
                        response.request.newBuilder()
                            .header("Proxy-Authorization", Credentials.basic(proxyUsername, proxyPassword))
                            .build()
                    }
                }
            }
        }

        return builder.build()
    }

    private fun resolveLocation(baseUrl: String, raw: String): String? {
        return try {
            val locUri = URI(raw)
            val baseUri = URI(baseUrl)
            val resolved = if (locUri.isAbsolute) locUri else baseUri.resolve(locUri)
            resolved.toURL().toString()
        } catch (_: Exception) {
            try {
                URL(raw).toString()
            } catch (_: MalformedURLException) {
                try {
                    URL(URL(baseUrl), raw).toString()
                } catch (_: MalformedURLException) {
                    null
                }
            }
        }
    }


    /**
     * Downloads at most [maxBytes] through a local SOCKS5 proxy.
     * The response and stream are always closed; OkHttp enforces a hard call timeout.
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
        val client = OkHttpClient.Builder()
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
                continuation.resumeWith(result)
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

    fun downloadToFile(
        request: UrlContentRequest,
        targetFile: File
    ): Boolean {
        val url = request.url ?: return false
        val client = buildOkHttpClient(request.timeout, request.httpPort, request.proxyUsername, request.proxyPassword, followRedirects = true)
        val requestBuilder = Request.Builder()
            .url(url)
            .get()
            .header("Connection", "close")
        if (request.httpPort != 0 && !request.proxyUsername.isNullOrBlank() && !request.proxyPassword.isNullOrBlank()) {
            requestBuilder.header("Proxy-Authorization", Credentials.basic(request.proxyUsername, request.proxyPassword))
        }

        return try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    LogUtil.w(AppConfig.TAG, "Failed to download file, code=${response.code}, url=$url")
                    return false
                }
                val body = response.body ?: return false
                body.byteStream().use { input ->
                    targetFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                true
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to download file: $url", e)
            false
        }
    }
}
