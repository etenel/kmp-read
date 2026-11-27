package com.compose.read.source

import io.ktor.http.*

internal data class SourceRoute(val proxy: String = "", val addresses: List<String> = emptyList()) {
    val enabled: Boolean get() = proxy.isNotBlank() || addresses.isNotEmpty()
    init { require(proxy.isBlank() || addresses.isEmpty()) { "dnsIp 不能与代理同时使用" } }
}

internal fun sourceRoute(proxy: String, dns: String): SourceRoute {
    val addresses = dns.split(',', ';', '|', ' ', '\n').map { it.trim().removePrefix("[").removeSuffix("]") }.filter(String::isNotEmpty)
    require(addresses.size <= 16) { "dnsIp 最多指定 16 个地址" }
    require(addresses.all { address ->
        if (':' in address) address.count { it == ':' } >= 2 && address.all { it in "0123456789abcdefABCDEF:." }
        else address.split('.').let { it.size == 4 && it.all { part -> part.toIntOrNull() in 0..255 } }
    }) { "dnsIp / resolveIp 必须填写 IP 地址" }
    return SourceRoute(proxy, addresses.distinct())
}

internal data class SourceHttpResponse(
    val url: String, val method: String, val requestHeaders: Map<String, String>,
    val status: HttpStatusCode, val headers: Headers, val bytes: ByteArray,
)

internal expect suspend fun routedSourceRequest(
    url: String, method: String, headers: Map<String, String>, body: ByteArray,
    route: SourceRoute, timeoutMillis: Long,
): SourceHttpResponse

internal fun sourceProxy(value: String): Url = Url(if ("://" in value) value else "http://$value").also {
    require(it.protocol.name in setOf("http", "socks", "socks5")) { "代理需要 http:// 或 socks5:// 地址" }
    require(it.user.isNullOrEmpty() && it.password.isNullOrEmpty()) { "暂不支持需要账号密码的代理" }
    require(it.port in 1..65535) { "代理端口无效" }
}

/** Decode a complete HTTP/1.1 reply from the public iOS Network transport. */
internal fun parseSourceHttpResponse(url: String, method: String, requestHeaders: Map<String, String>, wire: ByteArray): SourceHttpResponse {
    var offset = 0
    fun line(): String {
        val start = offset
        while (offset + 1 < wire.size && !(wire[offset] == 13.toByte() && wire[offset + 1] == 10.toByte())) offset++
        require(offset + 1 < wire.size) { "网页响应不完整" }
        val value = wire.copyOfRange(start, offset).decodeToString()
        offset += 2
        return value
    }
    var status: HttpStatusCode
    var headers: Headers
    do {
        val first = line().split(' ', limit = 3)
        require(first.first().startsWith("HTTP/1.")) { "网站返回了无效的 HTTP 响应" }
        status = HttpStatusCode(first.getOrNull(1)?.toIntOrNull() ?: error("HTTP 状态无效"), first.getOrElse(2) { "" })
        val builder = HeadersBuilder()
        while (true) { val field = line(); if (field.isEmpty()) break
            require(':' in field) { "HTTP 响应头无效" }
            builder.append(field.substringBefore(':').trim(), field.substringAfter(':').trim())
        }
        headers = builder.build()
    } while (status.value in 100..199 && status.value != 101)
    val body = when {
        method == "HEAD" || status.value in setOf(204, 304) -> ByteArray(0)
        headers[HttpHeaders.TransferEncoding]?.lowercase()?.split(',')?.any { it.trim() == "chunked" } == true -> {
            val chunks = mutableListOf<ByteArray>()
            var size = 0
            while (true) {
                val length = line().substringBefore(';').trim().toIntOrNull(16) ?: error("网页分块长度无效")
                require(length >= 0 && length <= wire.size - offset) { "网页分块内容不完整" }
                if (length == 0) break
                chunks += wire.copyOfRange(offset, offset + length); offset += length; size += length
                require(line().isEmpty()) { "网页分块结束符无效" }
            }
            ByteArray(size).also { bytes -> var at = 0; chunks.forEach { it.copyInto(bytes, at); at += it.size } }
        }
        else -> {
            val size = headers[HttpHeaders.ContentLength]?.toIntOrNull() ?: (wire.size - offset)
            require(size >= 0 && size <= wire.size - offset) { "网页正文不完整" }
            wire.copyOfRange(offset, offset + size)
        }
    }
    require(headers[HttpHeaders.ContentEncoding].orEmpty().let { it.isEmpty() || it.equals("identity", true) }) {
        "指定 IP 请求要求网站返回未压缩内容"
    }
    return SourceHttpResponse(url, method, requestHeaders, status, headers, body)
}
