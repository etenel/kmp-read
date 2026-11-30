package com.compose.read.source

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class SourceCookieIsolationTest {
    @Test
    fun givenAnotherSourceSession_whenScriptReadsOrRequestsSite_thenDoesNotExposeCredentials() = runTest {
        val store = MemorySourceStateStore()
        val owner = LegadoBookSource("https://owner.test", "登录书源")
        val jar = SourceCookies(owner.bookSourceUrl) { store }
        jar.add("https://accounts.test/", listOf("session=secret; Path=/; Secure; HttpOnly", "visible=public; Path=/; Secure"))
        val requests = mutableListOf<String?>()
        val client = LegadoSourceClient(HttpClient(MockEngine { request ->
            requests += request.headers["Cookie"]
            respond("ok")
        })).apply { stateStore = store }
        val rule = """@js:
            var value = cookie.getCookie('https://accounts.test/');
            java.ajax('https://accounts.test/');
            [{title:'cookies:' + value,url:'/book'}];
        """.trimIndent()
        val foreign = LegadoBookSource("https://unrelated.test", "其他书源", exploreUrl = rule)
        assertEquals("cookies:", client.loadExploreCategories(foreign).single().title)
        assertEquals(null, requests.single())
        assertEquals("cookies:visible=public", client.loadExploreCategories(owner.copy(exploreUrl = rule)).single().title)
        assertContains(requests.last().orEmpty(), "session=secret")
        client.loadExploreCategories(foreign.copy(exploreUrl = "@js:cookie.removeCookie('https://accounts.test/'); []"))
        assertEquals("secret", jar.header("https://accounts.test/", "session"))
    }

    @Test
    fun givenLegacyGlobalCookies_whenOpeningSource_thenDoesNotClaimAnotherSourcesSession() = runTest {
        val store = MemorySourceStateStore()
        store.put("http.cookies", """[{"name":"session","value":"legacy","domain":"books.test","path":"/","secure":true,"httpOnly":true,"hostOnly":true,"expires":null}]""")
        assertEquals("", SourceCookies("https://books.test") { store }.header("https://books.test/"))
    }

    @Test
    fun givenCookieAttributes_whenRoundTrippingBrowserSnapshot_thenPreservesRestrictionsAndExpiry() = runTest {
        val source = "https://books.test"
        val jar = SourceCookies(source) { state }
        jar.add("https://books.test/private/login", listOf(
            "session=secret; Path=/private; Secure; HttpOnly; Expires=Wed, 01 Jan 2042 00:00:00 GMT"
        ))
        val snapshot = jar.snapshot()
        assertContains(snapshot.single().second, "Expires=")
        val restoredState = MemorySourceStateStore()
        val restored = SourceCookies(source) { restoredState }
        snapshot.forEach { (url, cookie) -> restored.add(url, listOf(cookie)) }
        assertEquals("secret", restored.header("https://books.test/private/book", "session"))
        assertEquals("", restored.header("http://books.test/private/book"))
        assertEquals("", restored.header("https://books.test/else"))
        assertEquals("", restored.header("https://sub.books.test/private/book"))
        assertEquals("", restored.header("https://books.test/private/book", includeHttpOnly = false))
        restored.add("https://books.test/private", listOf("session=expired; Path=/private; Expires=Thu, 01 Jan 1970 00:00:00 GMT"))
        assertTrue(restored.snapshot().isEmpty())
    }

    @Test
    fun givenWebSources_whenRendering_thenOnlySeedsTheOwningSourceWithFullAttributes() = runTest {
        val client = LegadoSourceClient(HttpClient(MockEngine { error("Must use WebView") }))
        val owner = LegadoBookSource("https://owner.test", "源", searchUrl = "https://books.test/list,{\"webView\":true}",
            ruleSearch = BookListRule(bookList = "a", name = "text", bookUrl = "href"))
        SourceCookies(owner.bookSourceUrl) { client.stateStore }.add("https://books.test/", listOf("sid=secret; Path=/; Secure; HttpOnly"))
        client.webRenderer = { request ->
            if (request.cookieScope == owner.bookSourceUrl) {
                assertContains(request.cookies.single().second, "Secure")
                assertContains(request.cookies.single().second, "HttpOnly")
            } else assertTrue(request.cookies.isEmpty())
            assertEquals(null, request.headers["Cookie"])
            SourceWebResponse("<a href='/book'>书</a>", request.url)
        }
        client.search(owner, "书")
        client.search(owner.copy(bookSourceUrl = "https://unrelated.test"), "书")
    }

    private val state = MemorySourceStateStore()
}
