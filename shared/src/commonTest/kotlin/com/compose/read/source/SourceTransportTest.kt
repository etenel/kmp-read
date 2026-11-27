package com.compose.read.source

import io.ktor.http.HttpHeaders
import kotlin.test.*

class SourceTransportTest {
    @Test fun givenChunkedResponse_whenDecoding_thenPreservesDuplicateHeadersAndBody() {
        val wire = "HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nSet-Cookie: one=1\r\nSet-Cookie: two=2\r\n\r\n3\r\none\r\n3;x=y\r\ntwo\r\n0\r\n\r\n"
        val response = parseSourceHttpResponse("https://books.test/a", "GET", emptyMap(), wire.encodeToByteArray())
        assertEquals("onetwo", response.bytes.decodeToString())
        assertEquals(listOf("one=1", "two=2"), response.headers.getAll(HttpHeaders.SetCookie))
    }
    @Test fun givenTruncatedBody_whenDecoding_thenRejectsInsteadOfCachingPartialChapter() {
        assertFailsWith<IllegalArgumentException> {
            parseSourceHttpResponse("https://books.test", "GET", emptyMap(), "HTTP/1.1 200 OK\r\nContent-Length: 9\r\n\r\nshort".encodeToByteArray())
        }
    }
    @Test fun givenDnsOptions_whenValidating_thenAcceptsIpListsAndRejectsProxyCombination() {
        assertEquals(listOf("127.0.0.1", "::1"), sourceRoute("", "127.0.0.1,[::1]").addresses)
        assertFailsWith<IllegalArgumentException> { sourceRoute("", "example.org") }
        assertFailsWith<IllegalArgumentException> { sourceRoute("http://127.0.0.1:8888", "127.0.0.1") }
    }
}
