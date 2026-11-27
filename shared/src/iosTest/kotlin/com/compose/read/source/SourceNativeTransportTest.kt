@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.compose.read.source

import kotlinx.cinterop.*
import kotlinx.coroutines.*
import platform.posix.*
import kotlin.test.*

class SourceNativeTransportTest {
    @Test fun givenDnsOverride_whenFetching_thenKeepsOriginalHostAndParsesChunks() = runBlocking {
        withServer({ request ->
            assertTrue(request.contains("Host: unresolved.test:"), request)
            assertTrue(request.startsWith("GET /books?q=%C4%E3%BA%C3 HTTP/1.1"), request)
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n4\r\nbook\r\n0\r\n\r\n"
        }) { port ->
            val response = routedSourceRequest("http://unresolved.test:$port/books?q=%C4%E3%BA%C3", "GET", emptyMap(), ByteArray(0),
                sourceRoute("", "127.0.0.1"), 4_000)
            assertEquals("book", response.bytes.decodeToString())
        }
    }
    @Test fun givenHttpProxy_whenFetching_thenSendsProxyRequestAndKeepsResponse() = runBlocking {
        withServer({ request ->
            assertTrue(request.startsWith("GET http://unresolved.test/books"), request)
            "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK"
        }) { port ->
            val response = routedSourceRequest("http://unresolved.test/books", "GET", emptyMap(), ByteArray(0),
                sourceRoute("http://127.0.0.1:$port", ""), 4_000)
            assertEquals("OK", response.bytes.decodeToString())
        }
    }
    @Test fun givenPendingConnection_whenCancelled_thenReturnsWithoutWaitingForNetworkTimeout() = runBlocking {
        withServer({ delay(2_000); "" }) { port ->
            val started = kotlin.time.TimeSource.Monotonic.markNow()
            val call = async { routedSourceRequest("http://unresolved.test:$port/books", "GET", emptyMap(), ByteArray(0), sourceRoute("", "127.0.0.1"), 10_000) }
            delay(100); call.cancelAndJoin()
            assertTrue(started.elapsedNow().inWholeMilliseconds < 1_500)
        }
    }

    private suspend fun withServer(reply: suspend (String) -> String, action: suspend (Int) -> Unit) = coroutineScope {
        val server = socket(AF_INET, SOCK_STREAM, 0)
        check(server >= 0)
        val port = memScoped {
            val address = alloc<sockaddr_in>(); memset(address.ptr, 0, sizeOf<sockaddr_in>().toULong())
            address.sin_len = sizeOf<sockaddr_in>().toUByte(); address.sin_family = AF_INET.toUByte()
            address.sin_addr.s_addr = 0x0100007fu; address.sin_port = 0u
            check(bind(server, address.ptr.reinterpret(), sizeOf<sockaddr_in>().toUInt()) == 0)
            check(listen(server, 4) == 0)
            val size = alloc<socklen_tVar>(); size.value = sizeOf<sockaddr_in>().toUInt()
            check(getsockname(server, address.ptr.reinterpret(), size.ptr) == 0)
            ((address.sin_port.toInt() and 255) shl 8) or (address.sin_port.toInt() shr 8)
        }
        val worker = async(Dispatchers.Default) {
            val peer = accept(server, null, null)
            if (peer >= 0) try {
                val request = StringBuilder(); val buffer = ByteArray(4096)
                while (!request.endsWith("\r\n\r\n")) {
                    val count = buffer.usePinned { recv(peer, it.addressOf(0), buffer.size.toULong(), 0) }.toInt()
                    if (count <= 0) break
                    request.append(buffer.copyOf(count).decodeToString())
                }
                val data = reply(request.toString()).encodeToByteArray()
                if (data.isNotEmpty()) data.usePinned { send(peer, it.addressOf(0), data.size.toULong(), 0) }
            } finally { close(peer) }
        }
        try { action(port) } finally { shutdown(server, SHUT_RDWR); close(server); worker.cancelAndJoin() }
    }
}
