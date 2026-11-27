@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.compose.read.source

import com.compose.read.nativeNetwork.*
import com.compose.read.network.configureSourceHttpClient
import com.compose.read.network.sourceTransportUrl
import com.compose.read.network.sourceWireUrl
import platform.Foundation.NSURL
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.timeout
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlin.coroutines.coroutineContext

internal actual suspend fun routedSourceRequest(url: String, method: String, headers: Map<String, String>, body: ByteArray,
    route: SourceRoute, timeoutMillis: Long): SourceHttpResponse {
    if (route.proxy.isNotBlank()) {
        val proxy = sourceProxy(route.proxy)
        val client = HttpClient(Darwin) {
            configureSourceHttpClient()
            engine {
                configureRequest {
                    val value = URL?.absoluteString ?: return@configureRequest
                    val wire = sourceWireUrl(value)
                    if (wire != value) setURL(NSURL(string = wire))
                }
                configureSession {
                connectionProxyDictionary = if (proxy.protocol.name == "http") mapOf<Any?, Any>(
                    "HTTPEnable" to 1, "HTTPProxy" to proxy.host, "HTTPPort" to proxy.port,
                    "HTTPSEnable" to 1, "HTTPSProxy" to proxy.host, "HTTPSPort" to proxy.port)
                else mapOf<Any?, Any>("SOCKSEnable" to 1, "SOCKSProxy" to proxy.host, "SOCKSPort" to proxy.port)
            } }
        }
        return try {
            val response = client.request(sourceTransportUrl(url)) {
                expectSuccess = false
                this.method = HttpMethod.parse(method)
                timeout { requestTimeoutMillis = timeoutMillis }
                headers.forEach { (name, value) -> header(name, value) }
                if (method in setOf("POST", "PUT", "PATCH", "DELETE")) setBody(body)
            }
            SourceHttpResponse(url, method, headers, response.status, response.headers, response.body())
        } finally { client.close() }
    }
    val address = Url(sourceTransportUrl(url))
    val request = buildString {
        val authorityAndPath = url.substringAfter("://")
        val pathStart = authorityAndPath.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val suffix = if (pathStart < 0) "" else authorityAndPath.substring(pathStart).substringBefore('#')
        val path = if (suffix.startsWith('/')) suffix else "/$suffix"
        append("$method $path HTTP/1.1\r\n")
        val host = address.host.let { if (':' in it) "[$it]" else it }
        append("Host: $host:${address.port}\r\nConnection: close\r\nAccept-Encoding: identity\r\n")
        headers.filterKeys { it.lowercase() !in setOf("host", "connection", "accept-encoding", "content-length") }.forEach { (name, value) ->
            require('\r' !in value && '\n' !in value && '\r' !in name && '\n' !in name) { "请求头包含无效字符" }
            append("$name: $value\r\n")
        }
        if (body.isNotEmpty() || method in setOf("POST", "PUT", "PATCH")) append("Content-Length: ${body.size}\r\n")
        append("\r\n")
    }.encodeToByteArray() + body
    val job = coroutineContext[Job]
    val cancelled = StableRef.create<() -> Boolean> { job?.isActive == false }
    val started = kotlin.time.TimeSource.Monotonic.markNow()
    return try {
        var lastError: Exception? = null
        for (ip in route.addresses) {
            coroutineContext.ensureActive()
            val remaining = timeoutMillis - started.elapsedNow().inWholeMilliseconds
            check(remaining > 0) { "网络请求超时" }
            try {
                val bytes = withContext(Dispatchers.Default) { memScoped {
                    val output = alloc<CPointerVar<UByteVar>>()
                    val length = alloc<ULongVar>()
                    val error = alloc<CPointerVar<ByteVar>>()
                    val result = request.usePinned { pinned -> reader_network_request(ip, address.host, address.port,
                        if (address.protocol == URLProtocol.HTTPS) 1 else 0, pinned.addressOf(0).reinterpret(), request.size.toULong(), remaining.toInt(),
                        staticCFunction { opaque -> if (opaque!!.asStableRef<() -> Boolean>().get().invoke()) 1 else 0 },
                        cancelled.asCPointer(), output.ptr, length.ptr, error.ptr) }
                    try {
                        check(result == 0) { error.value?.toKString() ?: "指定 IP 请求失败" }
                        output.value!!.reinterpret<ByteVar>().readBytes(length.value.toInt())
                    } finally { reader_network_free(output.value); reader_network_free(error.value) }
                } }
                return parseSourceHttpResponse(url, method, headers, bytes)
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { coroutineContext.ensureActive(); lastError = error }
        }
        throw lastError ?: IllegalStateException("dnsIp 未指定地址")
    } finally { cancelled.dispose() }
}
