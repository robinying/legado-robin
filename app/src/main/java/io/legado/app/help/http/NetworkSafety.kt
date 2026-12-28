package io.legado.app.help.http

import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.Locale

/**
 * Shared network safety guards:
 * - SSRF validation for script-initiated URLs (`Jsoup.connect`, remote `jsLib`, `OnLineImportActivity`)
 * - Bounded response body reading to prevent OOM on malformed/hostile streams
 */
object NetworkSafety {

    const val MAX_JS_LIB_BYTES = 2L * 1024L * 1024L
    const val MAX_TEXT_RESPONSE_BYTES = 20L * 1024L * 1024L
    const val MAX_BINARY_RESPONSE_BYTES = 50L * 1024L * 1024L

    /**
     * Validates that [url] is an `http` or `https` URL not targeting loopback, link-local,
     * metadata, or private RFC1918/ULA network ranges.
     */
    @Throws(SecurityException::class)
    fun requirePublicHttpUrl(url: String, requireHttps: Boolean = false) {
        val uri = try {
            URI(url.trim())
        } catch (e: Exception) {
            throw SecurityException("非法 URL: $url", e)
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val allowed = if (requireHttps) scheme == "https" else (scheme == "http" || scheme == "https")
        if (!allowed) {
            throw SecurityException("不允许的 URL 协议: ${uri.scheme}")
        }
        val host = uri.host?.trim()?.lowercase(Locale.ROOT)
            ?.removePrefix("[")?.removeSuffix("]")
        if (host.isNullOrBlank()) {
            throw SecurityException("URL 缺少主机名")
        }
        if (isBlockedHost(host)) {
            throw SecurityException("禁止访问本地或内网地址: $host")
        }
    }

    /**
     * Checks whether [host] is a loopback/private/link-local hostname or literal IP address.
     * Does not perform blocking DNS resolution for arbitrary domain names so offline/unit-test
     * environments and public hostnames stay fast and deterministic.
     */
    fun isBlockedHost(host: String): Boolean {
        val normalized = host.trim().lowercase(Locale.ROOT)
            .removePrefix("[").removeSuffix("]")
            .trimEnd('.')
        if (normalized.isEmpty()) return true
        if (normalized == "localhost" ||
            normalized.endsWith(".localhost") ||
            normalized == "0.0.0.0" ||
            normalized == "::" ||
            normalized == "::1" ||
            normalized == "metadata.google.internal"
        ) {
            return true
        }
        val ipLiteral = parseIpLiteralOrNull(normalized) ?: return false
        return isPrivateOrSpecialAddress(ipLiteral)
    }

    private fun parseIpLiteralOrNull(host: String): InetAddress? {
        val isIpv4 = host.all { it.isDigit() || it == '.' } && host.count { it == '.' } == 3
        val isIpv6 = host.contains(':')
        if (!isIpv4 && !isIpv6) return null
        return runCatching { InetAddress.getByName(host) }.getOrNull()
    }

    fun isPrivateOrSpecialAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        return when (address) {
            is Inet4Address -> {
                val b = address.address
                val b0 = b[0].toInt() and 0xFF
                val b1 = b[1].toInt() and 0xFF
                // 0.0.0.0/8, 10.0.0.0/8, 100.64.0.0/10 (CGNAT), 127.0.0.0/8,
                // 169.254.0.0/16 (link-local/cloud metadata), 172.16.0.0/12, 192.168.0.0/16
                b0 == 0 ||
                    b0 == 10 ||
                    (b0 == 100 && b1 in 64..127) ||
                    b0 == 127 ||
                    (b0 == 169 && b1 == 254) ||
                    (b0 == 172 && b1 in 16..31) ||
                    (b0 == 192 && b1 == 168)
            }

            is Inet6Address -> {
                val b = address.address
                val b0 = b[0].toInt() and 0xFF
                // Unique local fc00::/7
                (b0 and 0xFE) == 0xFC
            }

            else -> false
        }
    }

    /**
     * Reads [body] into a [ByteArray], aborting if the payload exceeds [maxBytes].
     */
    @Throws(IOException::class)
    fun readBytesLimited(body: ResponseBody, maxBytes: Long): ByteArray {
        val declared = body.contentLength()
        if (declared > maxBytes) {
            throw IOException("响应体过大 (${declared}B > ${maxBytes}B)")
        }
        body.byteStream().use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                total += read
                if (total > maxBytes) {
                    throw IOException("响应体超过上限 (${maxBytes}B)")
                }
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }
    }
}
