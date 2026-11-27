package com.compose.read.source

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DiscoveryCompatibilityTest {
    @Test
    fun givenLegacyDiscoveryRules_whenReadingCategories_thenParsesRelaxedJsonAndPageOffsets() {
        val source = LegadoBookSource(
            bookSourceUrl = "https://example.com",
            bookSourceName = "旧书源",
            exploreUrl = """[{'title':'总榜','url':'','style':{layout_flexGrow:1}},
                {'title':'O\'Reilly','url':'/tags-9-{{page - 1}}.html?x=a:b&&c'},]""",
        )
        val categories = parseExploreCategories(source)
        assertEquals(listOf("总榜", "O'Reilly"), categories.map { it.title })
        assertEquals("/tags-9-0.html?x=a:b&&c", expandSourceTemplate(categories.last().url, "", 1))
        assertEquals("/tags-9-1.html?x=a:b&&c", expandSourceTemplate(categories.last().url, "", 2))
        assertFailsWith<IllegalArgumentException> { expandSourceTemplate("/{{page + 2147483647}}", "", 1) }
    }

    @Test
    fun givenLegacyHtmlFields_whenParsing_thenReadsAllClassesAndLiteralOnlyScript() {
        val html = """<div class="fl bookbox"><h1>正规书名</h1></div><div class="bookbox float">干扰项</div>"""
        val engine = LegadoRuleEngine()
        assertEquals("正规书名", engine.text(html, "class.bookbox fl@h1@text"))
        val links = engine.input("<a href='/book'>书名</a><a href='/author'>作者</a>", "https://example.com")
        assertEquals("/book", engine.text(links, "a@href", forUrl = true))
        assertEquals(listOf("/book", "/author"), engine.texts(links, "a@href", forUrl = true))
        assertEquals("https://example.com/cover.png", engine.text(html, "@js:'https://example.com/cover.png'"))
        assertEquals("简介：\n正规书名", engine.text(html, """简介：{{'\n'}}{{@@h1@text}}"""))
        assertFailsWith<IllegalArgumentException> { engine.text(html, "@js:'a' + 'b'") }
    }

    @Test
    fun givenRedirectWithoutMatchingBooks_whenOpeningCategory_thenReportsEmptyWithoutGuessingAnotherWebsite() = runTest {
        val requested = mutableListOf<String>()
        val source = LegadoBookSource("https://origin.test", "任意书源",
            ruleExplore = BookListRule(bookList = ".books", name = "a@text", bookUrl = "a@href"))
        val client = LegadoSourceClient(HttpClient(MockEngine { request ->
            requested += request.url.host
            if (request.url.host == "origin.test") respond("", HttpStatusCode.Found, headersOf("Location", "https://landing.test/"))
            else respond("<h1>Welcome</h1>")
        }))
        assertTrue(client.explore(source, "/category").isEmpty())
        assertEquals(listOf("origin.test", "landing.test"), requested)
        assertContains(client.diagnostic(source.bookSourceUrl)!!.message, "0 项")
    }

    @Test
    fun givenSourceRegexWithoutWebView_whenReadingHtml_thenUsesTheContentSelector() = runTest {
        val source = LegadoBookSource(bookSourceName = "示例", bookSourceUrl = "https://example.com",
            ruleContent = ContentRule(content = "class.read-content@html", sourceRegex = "/files.*"))
        val client = LegadoSourceClient(HttpClient(MockEngine { respond("<div class='read-content'><p>原章正文</p></div>") }))
        assertEquals("原章正文", client.content(source, "/chapter/1"))
    }

    @Test
    fun givenRecommendedBookAfterChapter_whenContentRuleTargetsCurrentBook_thenNeverConsumesRecommendation() = runTest {
        val source = LegadoBookSource("https://anything.test", "普通网页",
            ruleContent = ContentRule(content = ".chapter-detail-wrap:eq(0) .chapter-detail-wrap-content > div:eq(0)@html"))
        val client = LegadoSourceClient(HttpClient(MockEngine { request ->
            respond(if (request.url.encodedPath == "/first")
                "<div class='chapter-detail-wrap'><div class='chapter-detail-wrap-content'><div><p>当前正文</p></div></div></div>"
            else "<div class='chapter-detail-wrap'><div class='chapter-detail-wrap-content'><div></div><div>已经读完</div></div></div><div class='chapter-detail-wrap'><div class='chapter-detail-wrap-content'><div>推荐书正文</div></div></div>")
        }))
        assertEquals("当前正文", client.content(source, "/first"))
        assertFailsWith<IllegalArgumentException> { client.content(source, "/last") }
    }
}
