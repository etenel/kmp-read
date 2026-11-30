package com.compose.read.android

import com.compose.read.source.ContentRule
import com.compose.read.source.BookListRule
import com.compose.read.source.LegadoBookSource
import com.compose.read.source.LegadoSourceClient
import com.compose.read.source.SourceBook
import com.compose.read.source.TocRule
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import androidx.test.platform.app.InstrumentationRegistry
import com.compose.read.db.initDatabase
import java.net.ServerSocket
import kotlin.concurrent.thread

class BookSourceRequestTest {
    @Test
    fun givenSecureHttpOnlyCookie_whenRenderingWebView_thenPreservesAttributesAndSourceIsolation() = runBlocking {
        initDatabase(InstrumentationRegistry.getInstrumentation().targetContext)
        val received = mutableListOf<Pair<String, String?>>()
        val http = HttpClient(MockEngine { request ->
            received += request.url.toString() to request.headers["Cookie"]
            if (request.method.value == "POST") respond("<p>已登录</p>", headers = headersOf("Set-Cookie", listOf(
                "session=secret; Path=/private; Secure; HttpOnly; Expires=Wed, 01 Jan 2042 00:00:00 GMT",
                "visible=public; Path=/private; Secure",
                "sharedSession=shared; Domain=cookie-fixture.test; Path=/private; Secure"
            ))) else respond("ok")
        })
        try {
            val client = LegadoSourceClient(http)
            // Profiles persist across test runs, so each run owns a fresh source identity.
            val owner = LegadoBookSource("https://cookie-owner-${System.nanoTime()}.test", "Cookie 测试",
                ruleContent = ContentRule(content = "p@text"))
            assertEquals("已登录", client.content(owner,
                """https://cookie-fixture.test/private/login,{"method":"POST","body":"x","webView":true}"""))
            val readCookies = """@js:
                var scriptValue=cookie.getCookie('https://cookie-fixture.test/private');
                java.ajax('https://cookie-fixture.test/private');
                java.ajax('http://cookie-fixture.test/private');
                java.ajax('https://cookie-fixture.test/public');
                java.ajax('https://sub.cookie-fixture.test/private');
                [{title:scriptValue,url:'/book'}];
            """.trimIndent()
            val scriptCookies = client.loadExploreCategories(owner.copy(exploreUrl = readCookies)).single().title
            assertTrue(scriptCookies.contains("visible=public"))
            assertTrue(scriptCookies.contains("sharedSession=shared"), "Browser round-trip cookies: $scriptCookies")
            assertTrue(!scriptCookies.contains("session="))
            assertTrue(received[1].second.orEmpty().contains("session=secret"))
            assertEquals(null, received[2].second)
            assertEquals(null, received[3].second)
            assertEquals("sharedSession=shared", received[4].second)
            val foreign = owner.copy(bookSourceUrl = owner.bookSourceUrl + "/unrelated", exploreUrl = """@js:
                var value=java.webView('<p>test</p>','https://cookie-fixture.test/private','document.cookie');
                [{title:'cookies:'+value,url:'/book'}];
            """.trimIndent())
            assertEquals("cookies:", client.loadExploreCategories(foreign).single().title)
        } finally { http.close() }
    }

    @Test
    fun givenJavaScriptRenderedPage_whenSourceRequestsWebView_thenParsesRenderedBooks() = runBlocking {
        initDatabase(InstrumentationRegistry.getInstrumentation().targetContext)
        val server = ServerSocket(0)
        val worker = thread(name = "source-webview-fixture", isDaemon = true) {
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val reader = socket.getInputStream().bufferedReader()
                        while (!reader.readLine().isNullOrBlank()) { /* consume HTTP request headers */ }
                        val html = """<html><body><div id="books"></div><script>
                            setTimeout(function(){document.getElementById('books').innerHTML='<a href="/book/1">动态小说</a>';},25);
                        </script></body></html>""".encodeToByteArray()
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${html.size}\r\nConnection: close\r\n\r\n".encodeToByteArray())
                            write(html); flush()
                        }
                    }
                } catch (error: Exception) { if (!server.isClosed && error !is java.net.SocketException) throw error }
            }
        }
        try {
            val source = LegadoBookSource(
                bookSourceUrl = "http://127.0.0.1:${server.localPort}", bookSourceName = "动态网页样本",
                searchUrl = "/list,{\"webView\":true,\"webViewDelayTime\":200}",
                ruleSearch = BookListRule(bookList = "#books a", name = "text", bookUrl = "href"),
            )
            val book = LegadoSourceClient().search(source, "动态").single()
            assertEquals("动态小说", book.name)
            assertEquals("${source.bookSourceUrl}/book/1", book.bookUrl)
        } finally { server.close(); worker.join(5_000) }
    }

    @Test
    fun givenWebResourceRule_whenPageFetchesResource_thenReturnsMatchingUrl() = runBlocking {
        withPage("<script>setTimeout(function(){fetch('/captured.json')},50)</script>") { origin ->
            val source = LegadoBookSource(origin, "资源嗅探", exploreUrl = """@js:
                var url=java.webViewGetSource(null,baseUrl,'','.*/captured.json');
                [{title:'资源',url:url}];
            """)
            assertEquals("$origin/captured.json", LegadoSourceClient().loadExploreCategories(source).single().url)
        }
    }

    @Test
    fun givenWebNavigationRule_whenPageRedirects_thenReturnsMatchingUrl() = runBlocking {
        withPage("<script>setTimeout(function(){location.href='/book/7'},50)</script>") { origin ->
            val source = LegadoBookSource(origin, "跳转嗅探", exploreUrl = """@js:
                [{title:'跳转',url:java.webViewGetOverrideUrl(null,baseUrl,'','.*/book/7')}];
            """)
            assertEquals("$origin/book/7", LegadoSourceClient().loadExploreCategories(source).single().url)
        }
    }

    @Test
    fun givenWebCookie_whenReturningToScript_thenReusesBrowserCookie() = runBlocking {
        withPage("<script>document.cookie='web=ok; path=/';</script><p>完成</p>") { origin ->
            val source = LegadoBookSource(origin, "浏览器 Cookie", exploreUrl = """@js:
                java.webView(null,baseUrl,'document.body.innerHTML');
                [{title:cookie.getKey(baseUrl,'web'),url:'/book'}];
            """)
            assertEquals("ok", LegadoSourceClient().loadExploreCategories(source).single().title)
        }
    }

    @Test
    fun givenDnsOverride_whenSearching_thenUsesOriginalHost() = runBlocking {
        withPage("<a href='/book/7'>指定地址小说</a>") { origin ->
            val source = LegadoBookSource(origin.replace("127.0.0.1", "unresolved.test"), "指定 IP",
                searchUrl = "/list,{\"dnsIp\":\"127.0.0.1\"}",
                ruleSearch = BookListRule(bookList="a", name="text", bookUrl="href"))
            assertEquals("指定地址小说", LegadoSourceClient().search(source, "书").single().name)
        }
    }

    private suspend fun withPage(html: String, action: suspend (String) -> Unit) {
        initDatabase(InstrumentationRegistry.getInstrumentation().targetContext)
        val server = ServerSocket(0)
        val worker = thread(isDaemon = true) {
            while (!server.isClosed) try {
                server.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val reader = socket.getInputStream().bufferedReader()
                    while (!reader.readLine().isNullOrBlank()) { }
                    val body = "<html><body>$html</body></html>".encodeToByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".encodeToByteArray())
                        write(body); flush()
                    }
                }
            } catch (error: Exception) { if (!server.isClosed && error !is java.net.SocketException) throw error }
        }
        try { action("http://127.0.0.1:${server.localPort}") } finally { server.close(); worker.join(5_000) }
    }

    @Test
    fun givenOrdinaryBookSource_whenRefreshingDirectory_thenLoadsChapterLinks() = runBlocking {
        val source = LegadoBookSource(
            bookSourceUrl = "https://books.test",
            bookSourceName = "网页书源",
            ruleToc = TocRule(chapterList = "#catalog a", chapterName = "text", chapterUrl = "href"),
        )
        val http = HttpClient(MockEngine { request ->
            assertEquals("/catalog", request.url.encodedPath)
            respond(
                """<div id="catalog"><a href="/chapter/1">第一章</a></div>""",
                headers = headersOf("Content-Type", "text/html; charset=utf-8"),
            )
        })
        try {
            val book = SourceBook(source.bookSourceUrl, "https://books.test/catalog", "小说")
            val chapter = LegadoSourceClient(http).chapters(source, book).single()
            assertEquals("第一章", chapter.title)
            assertEquals("https://books.test/chapter/1", chapter.url)
        } finally {
            http.close()
        }
    }

    @Test
    fun givenWrappedUserAgent_whenSearching_thenSendsTheHeaderAndParsesJsonLinks() = runBlocking {
        val source = LegadoBookSource(
            bookSourceUrl = "https://books.test",
            bookSourceName = "JSON 书源",
            header = """<js>(()=>{ const ua = "Reader Test"; const headers = {"User-Agent": ua}; return JSON.stringify(headers); })()</js>""",
            searchUrl = "/search?keyword={{key}}",
            ruleSearch = BookListRule(bookList = "$.books[*]", name = "$.name", bookUrl = "/book/{\$.id}"),
        )
        val http = HttpClient(MockEngine { request ->
            assertEquals("Reader Test", request.headers["User-Agent"])
            assertEquals("小说", request.url.parameters["keyword"])
            respond(
                """{"books":[{"name":"小说","id":7}]}""",
                headers = headersOf("Content-Type", "application/json; charset=utf-8"),
            )
        })
        try {
            val book = LegadoSourceClient(http).search(source, "小说").single()
            assertEquals("小说", book.name)
            assertEquals("https://books.test/book/7", book.bookUrl)
        } finally {
            http.close()
        }
    }
}
