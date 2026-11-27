package com.compose.read.source

import io.ktor.http.*
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal actual suspend fun routedSourceRequest(url: String, method: String, headers: Map<String, String>, body: ByteArray,
    route: SourceRoute, timeoutMillis: Long): SourceHttpResponse {
    val builder = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
    if (route.addresses.isNotEmpty()) {
        val host = Url(url).host
        builder.dns(object : Dns { override fun lookup(name: String): List<InetAddress> = if (name.equals(host, true)) route.addresses.map(InetAddress::getByName) else Dns.SYSTEM.lookup(name) })
    }
    if (route.proxy.isNotBlank()) {
        val proxy = sourceProxy(route.proxy)
        builder.proxy(Proxy(if (proxy.protocol.name == "http") Proxy.Type.HTTP else Proxy.Type.SOCKS, InetSocketAddress(proxy.host, proxy.port)))
    }
    val client = builder.build()
    return try {
        suspendCancellableCoroutine { continuation ->
            val request = Request.Builder().url(url).apply {
                headers.forEach { (key, value) -> header(key, value) }
                method(method, if (method in setOf("POST", "PUT", "PATCH", "DELETE")) body.toRequestBody() else null)
            }.build()
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) { if (continuation.isActive) continuation.resumeWithException(error) }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use {
                            val result = SourceHttpResponse(url, method, headers, HttpStatusCode(response.code, response.message),
                                io.ktor.http.Headers.build { response.headers.forEach { (key, value) -> append(key, value) } }, response.body?.bytes() ?: ByteArray(0))
                            if (continuation.isActive) continuation.resume(result)
                        }
                    } catch (error: Exception) { if (continuation.isActive) continuation.resumeWithException(error) }
                }
            })
        }
    } finally { client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown() }
}
